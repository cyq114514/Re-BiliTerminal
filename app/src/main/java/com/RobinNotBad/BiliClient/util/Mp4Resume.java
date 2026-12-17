package com.RobinNotBad.BiliClient.util;

import java.io.DataInputStream;
import java.io.DataOutputStream;
import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.ArrayList;

import okhttp3.HttpUrl;
import okhttp3.Response;

import static com.RobinNotBad.BiliClient.util.CompletedDownload.Result;

/** 每个队列 ID 一份私有暂存。只对首选 HTTPS 单文件启用，不在候选间搬运字节。 */
public final class Mp4Resume implements CompletedDownload.Active {
    public interface Fetch {
        Response get(ArrayList<String> headers) throws IOException;
    }

    private static ArrayList<String> headers(long offset, String tag) {
        ArrayList<String> result = new ArrayList<>();
        result.add("Accept-Encoding");
        result.add("identity");
        if (offset > 0) {
            result.add("Range");
            result.add("bytes=" + offset + "-");
            result.add("If-Range");
            result.add(tag);
        }
        return result;
    }

    private final long id;
    private final File part;
    private final CompletedDownload.Active running;
    private final NetworkCallScope calls = new NetworkCallScope();
    private volatile boolean deleted;
    private volatile boolean published;

    public NetworkCallScope.Binding bind() {
        return calls.bind();
    }

    /** 停服务只终止本轮请求。再次运行该队列行必须新建作用域。 */
    public synchronized void stop() {
        calls.cancel();
    }

    public boolean isDeleted() {
        return deleted;
    }

    @Override public void onPublished() {
        published = true;
    }

    public Mp4Resume(File cache, long id, CompletedDownload.Active running) {
        this.id = id;
        this.part = file(cache, id);
        this.running = running;
    }

    private static File file(File cache, long id) {
        return new File(cache, "ugc-mp4-" + id + ".part");
    }

    public static void discard(File cache, long id) {
        file(cache, id).delete();
    }

    public synchronized void cancel(long taskId) {
        if (id != taskId) return;
        deleted = true;
        stop();
        part.delete();
    }

    @Override public boolean get() {
        return !published && !calls.isCancelled() && running.get();
    }

    private static final long SPACE_MARGIN = 16L * 1024 * 1024;
    // SHA-256、writeUTF 的两字节长度及最多 130 个 ASCII 字符。
    private static final int KEY_LENGTH = 32;
    private static final int HEADER_LIMIT = KEY_LENGTH + 2 + 130;
    private static final int MAX_CHECKPOINTS = 16;
    private static final int MAX_RANGES = 48;
    private static final long RANGE_HEADER_BUDGET_NS = java.util.concurrent.TimeUnit.SECONDS.toNanos(60);

    /** 大文件由可用空间决定，失败的重试不能为自己腾空间而清掉别的任务。 */
    static boolean fitsCheckpointSpace(long total, long existing, long freeCache, long freeTarget) {
        return total > 0 && existing >= 0 && existing <= total
                && freeCache >= SPACE_MARGIN + HEADER_LIMIT && freeTarget >= SPACE_MARGIN
                && total - existing <= freeCache - SPACE_MARGIN - HEADER_LIMIT
                && total <= freeTarget - SPACE_MARGIN;
    }

    private boolean canCheckpoint(File target, long total, long existing) {
        File cache = part.getParentFile();
        File destination = target.getAbsoluteFile().getParentFile();
        if (cache == null || destination == null || !fitsCheckpointSpace(total, existing,
                cache.getUsableSpace(), destination.getUsableSpace())) return false;
        // An already-started task keeps its slot. No unrelated prefix is evicted.
        if (existing > 0) return true;
        String[] count = cache.list((dir, name) -> name.matches("ugc-mp4-[0-9]+[.]part"));
        return count != null && count.length < MAX_CHECKPOINTS;
    }

    private static byte[] fingerprint(HttpUrl url, long aid, long cid, int quality, long total) {
        // 签名查询参数按次刷新。磁盘只保留内容身份及 HTTPS 主机、端口、路径的摘要。
        String key = "v1:" + aid + ":" + cid + ":" + quality + ":" + total + ":"
                + url.host() + ":" + url.port() + ":" + url.encodedPath();
        try {
            return MessageDigest.getInstance("SHA-256").digest(key.getBytes(StandardCharsets.UTF_8));
        } catch (NoSuchAlgorithmException impossible) {
            throw new AssertionError(impossible);
        }
    }

    private static boolean mp4(Response r) {
        String type = r.header("Content-Type", "").split(";", 2)[0].trim();
        return DownloadRange.identity(r)
                && ("video/mp4".equalsIgnoreCase(type) || "application/octet-stream".equalsIgnoreCase(type))
                && r.headers("Content-Type").size() == 1;
    }

    private static final class Prefix {
        final String tag;
        final long offset;
        Prefix(String tag, long offset) {
            this.tag = tag;
            this.offset = offset;
        }
    }

    private Prefix readPrefix(byte[] key, long total) {
        if (!part.isFile()) return null;
        try (DataInputStream in = new DataInputStream(new FileInputStream(part))) {
            byte[] stored = new byte[KEY_LENGTH];
            in.readFully(stored);
            String tag = in.readUTF();
            if ((key != null && !MessageDigest.isEqual(stored, key)) || !DownloadRange.strong(tag)) return null;
            long bytes = part.length() - KEY_LENGTH - 2 - tag.length();
            return bytes > 0 && bytes <= total ? new Prefix(tag, bytes) : null;
        } catch (IOException invalid) {
            return null;
        }
    }

    public Result download(HttpUrl url, long aid, long cid, int quality, long total,
                           boolean primary, Fetch fetch, File target, CompletedDownload.Progress progress) {
        return download(url, aid, cid, quality, total, primary, fetch, target, progress, true);
    }

    Result download(HttpUrl url, long aid, long cid, int quality, long total, boolean primary,
                    Fetch fetch, File target, CompletedDownload.Progress progress, boolean reconnect) {
        try {
            if (!get()) return Result.CANCELED;
            boolean identified = primary && DownloadRange.origin(url) && aid > 0 && cid > 0 && quality > 0 && total > 0;
            byte[] key = identified ? fingerprint(url, aid, cid, quality, total) : null;
            Prefix prefix = identified ? readPrefix(key, total) : null;
            if (prefix != null) {
                if (prefix.offset == total) return publish(target, key, prefix.tag, total);
                if (canCheckpoint(target, total, prefix.offset)) {
                    Result resumed = resume(url, fetch, target, key, prefix, total, progress, reconnect);
                    if (resumed != null) return resumed;
                }
                // The CDN rejected the range or the remaining space doesn't allow
                // another checkpoint. Try one intact GET without clearing old bytes.
            }
            if (!get()) return Result.CANCELED;
            String seed;
            Result received;
            try (Response r = fetch.get(headers(0, null))) {
                if (total <= 0) return CompletedDownload.save(r, target, true, this, progress);
                if (!mp4(r)) return Result.RESPONSE_ERROR;
                if (r.code() == 200 && r.header("Content-Range") == null) {
                    if (r.header("Content-Length") == null && r.body().contentLength() < 0)
                        return CompletedDownload.publish(r.body().byteStream(), target, total, this, progress);
                    if (!DownloadRange.exactLength(r, total)) return Result.RESPONSE_ERROR;
                } else {
                    // Some CDNs wrap a complete response in 206 even when no Range
                    // was sent. Partial or ambiguous zero-offset bodies must not publish.
                    if (r.code() != 206 || r.headers("Content-Range").size() != 1
                            || !("bytes 0-" + (total - 1) + "/" + total).equals(r.header("Content-Range"))
                            || !DownloadRange.exactLength(r, total)) return Result.RESPONSE_ERROR;
                }
                seed = DownloadRange.tag(r);
                if (!identified || !url.equals(r.request().url()) || seed == null
                        || "none".equalsIgnoreCase(r.header("Accept-Ranges"))
                        || readPrefix(null, Long.MAX_VALUE) != null
                        || !canCheckpoint(target, total, 0)) {
                    return CompletedDownload.save(r, target, true, this, progress);
                }
                received = receive(r, key, seed, 0, total, progress);
            }
            if (received == Result.OK) return publish(target, key, seed, total);
            if (received != Result.RESPONSE_ERROR || !reconnect) return received;
            Prefix latest = readPrefix(key, total);
            if (latest == null || latest.offset >= total) return received;
            Result resumed = resume(url, fetch, target, key, latest, total, progress, false);
            return resumed != null ? resumed : received;
        } catch (IOException error) {
            return get() ? Result.RESPONSE_ERROR : Result.CANCELED;
        } catch (SecurityException storage) {
            return get() ? Result.FILE_ERROR : Result.CANCELED;
        } finally {
            if (deleted || published) part.delete();
        }
    }

    /** null means an actually rejected range may fall back to exactly one whole GET. */
    private Result resume(HttpUrl url, Fetch fetch, File target, byte[] key, Prefix prefix, long total,
                          CompletedDownload.Progress progress, boolean reconnect) throws IOException {
        long offset = prefix.offset;
        long headersWaited = 0;
        for (int attempt = 0; attempt < MAX_RANGES && headersWaited < RANGE_HEADER_BUDGET_NS && get(); attempt++) {
            long next;
            Result copied;
            long started = System.nanoTime();
            try (Response r = fetch.get(headers(offset, prefix.tag))) {
                // Limit repeated header stalls, not time spent transferring useful bytes
                // of a long stream. Socket inactivity is independently bounded.
                headersWaited += System.nanoTime() - started;
                int code = r.code();
                // A failed server is not evidence that the object or offset changed.
                if (code == 408 || code == 425 || code == 429 || code >= 500) return Result.RESPONSE_ERROR;
                long end = mp4(r) ? DownloadRange.end(r, url, prefix.tag, offset, total) : -1;
                if (end < 0) return null;
                next = end + 1;
                copied = receive(r, key, prefix.tag, offset, next, progress == null ? null :
                        (done, ignored) -> progress.update(done, total));
            }
            if (copied == Result.OK) {
                offset = next;
                if (offset == total) return publish(target, key, prefix.tag, total);
            } else {
                if (copied != Result.RESPONSE_ERROR || !reconnect) return copied;
                Prefix latest = readPrefix(key, total);
                if (latest == null || latest.offset <= offset || latest.offset >= next) return copied;
                reconnect = false; // one additional interruption retry, and only after progress
                offset = latest.offset;
            }
        }
        return get() ? Result.RESPONSE_ERROR : Result.CANCELED;
    }

    private Result receive(Response response, byte[] key, String tag, long done, long end,
                           CompletedDownload.Progress progress) {
        if (!get()) return Result.CANCELED;
        try (DataOutputStream out = new DataOutputStream(new FileOutputStream(part, done > 0))) {
            if (done == 0) {
                out.write(key);
                out.writeUTF(tag);
            }
            InputStream input = response.body().byteStream();
            byte[] buffer = new byte[32768];
            while (get() && done < end) {
                int n;
                try {
                    n = input.read(buffer, 0, (int) Math.min(buffer.length, end - done));
                } catch (IOException disconnected) {
                    return get() ? Result.RESPONSE_ERROR : Result.CANCELED;
                }
                if (n == -1) break;
                if (!get()) return Result.CANCELED;
                out.write(buffer, 0, n);
                done += n;
                if (progress != null) progress.update(done, end);
            }
            return !get() ? Result.CANCELED : done == end ? Result.OK : Result.RESPONSE_ERROR;
        } catch (IOException | SecurityException local) {
            // A failed write cannot change bytes before its append offset.
            return get() ? Result.FILE_ERROR : Result.CANCELED;
        }
    }

    private Result publish(File target, byte[] key, String tag, long total) {
        if (!get()) return Result.CANCELED;
        try (DataInputStream in = new DataInputStream(new FileInputStream(part))) {
            byte[] stored = new byte[KEY_LENGTH];
            in.readFully(stored);
            if (!MessageDigest.isEqual(stored, key) || !tag.equals(in.readUTF())) return Result.FILE_ERROR;
            return CompletedDownload.publish(in, target, total, this, null);
        } catch (IOException | SecurityException local) {
            return get() ? Result.FILE_ERROR : Result.CANCELED;
        }
    }
}
