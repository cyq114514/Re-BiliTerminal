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
import java.util.Arrays;
import java.util.regex.Pattern;

import okhttp3.HttpUrl;
import okhttp3.Response;

import static com.RobinNotBad.BiliClient.util.CompletedDownload.Result;

/** 每个队列 ID 一份私有暂存。只对首选 HTTPS 单文件启用，不在候选间搬运字节。 */
public final class Mp4Resume implements CompletedDownload.Active {
    // 仅接受常见的强校验符子集。不能把任意服务端字符串写入文件或回放为请求头。
    private static final Pattern TAG = Pattern.compile("\"[a-zA-Z0-9_.:-]{1,128}\"");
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

    static final long CACHE_BUDGET = 256L * 1024 * 1024;
    // SHA-256、writeUTF 的两字节长度及最多 130 个 ASCII 字符。
    static final int HEADER_LIMIT = 32 + 2 + 130;

    /** 下载服务只有一个 worker。在写入前为当前文件预留完整空间，优先保留最近的其他前缀。 */
    boolean reserve(long total, long budget) {
        File[] others = part.getParentFile().listFiles(f -> f.isFile() && !f.equals(part)
                && f.getName().matches("ugc-mp4-[0-9]+[.]part"));
        if (others == null) return false;
        boolean fits = total > 0 && total <= budget - HEADER_LIMIT;
        long remaining = fits ? budget - HEADER_LIMIT - total : budget;
        Arrays.sort(others, (a, b) -> Long.compare(b.lastModified(), a.lastModified()));
        int count = 0;
        for (File file : others) {
            long size = file.length();
            if (size > 0 && size <= remaining && count < 15) {
                remaining -= size;
                count++;
            } else if (!file.delete() && file.exists()) {
                return false;
            }
        }
        return fits;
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

    private static boolean identityMedia(Response r) {
        String type = r.header("Content-Type", "").split(";", 2)[0].trim();
        return r.body() != null
                && ("video/mp4".equalsIgnoreCase(type) || "application/octet-stream".equalsIgnoreCase(type))
                && r.headers("Content-Type").size() == 1
                && r.headers("Content-Encoding").size() <= 1
                && "identity".equalsIgnoreCase(r.header("Content-Encoding", "identity"));
    }

    private static boolean exactLength(Response r, long length) {
        return r.header("Transfer-Encoding") == null
                && r.headers("Content-Length").size() == 1
                && Long.toString(length).equals(r.header("Content-Length"))
                && r.body().contentLength() == length;
    }

    public Result download(HttpUrl url, long aid, long cid, int quality, long total,
                           boolean primary, Fetch fetch, File target, CompletedDownload.Progress progress) {
        try {
            if (!get()) return Result.CANCELED;
            boolean eligible = primary && url.isHttps() && url.username().isEmpty() && url.password().isEmpty()
                    && aid > 0 && cid > 0 && quality > 0 && reserve(total, CACHE_BUDGET);
            byte[] key = fingerprint(url, aid, cid, quality, total);
            if (eligible && part.isFile()) {
                String tag = "";
                long offset = 0;
                try (DataInputStream in = new DataInputStream(new FileInputStream(part))) {
                    byte[] stored = new byte[key.length];
                    in.readFully(stored);
                    tag = in.readUTF();
                    if (MessageDigest.isEqual(stored, key) && TAG.matcher(tag).matches()) {
                        offset = part.length() - key.length - 2 - tag.length();
                    }
                } catch (IOException invalid) {
                    // 残缺的头部没有可信的起点，重新下载。
                }
                if (offset > 0 && offset < total && get()) {
                    try (Response r = fetch.get(headers(offset, tag))) {
                        String range = "bytes " + offset + "-" + (total - 1) + "/" + total;
                        if (r.code() == 206 && url.equals(r.request().url())
                                && identityMedia(r) && exactLength(r, total - offset)
                                && r.headers("ETag").size() == 1 && tag.equals(r.header("ETag"))
                                && r.headers("Content-Range").size() == 1 && range.equals(r.header("Content-Range"))) {
                            return receive(r, target, key, tag, offset, total, progress);
                        }
                        // 200/416、换源或校验不符：关闭响应，再发一次无条件 GET。
                    } catch (IOException failedRange) {
                        // 未拿到响应，最多回退一次。
                    }
                }
            }
            if (!get()) return Result.CANCELED;
            if (primary) part.delete();
            try (Response r = fetch.get(headers(0, null))) {
                if (total <= 0) return CompletedDownload.save(r, target, true, this, progress);
                if (r.code() != 200 || r.header("Content-Range") != null || !identityMedia(r)) {
                    return Result.RESPONSE_ERROR;
                }
                // 分块传输不能建立续传点，但可用取流时的大小校验完整 GET。
                if (r.header("Content-Length") == null && r.body().contentLength() < 0) {
                    return CompletedDownload.publish(r.body().byteStream(), target, total, this, progress);
                }
                if (!exactLength(r, total)) return Result.RESPONSE_ERROR;
                String tag = r.header("ETag", "");
                if (!eligible || !url.equals(r.request().url())
                        || r.headers("ETag").size() != 1 || !TAG.matcher(tag).matches()
                        || "none".equalsIgnoreCase(r.header("Accept-Ranges"))) {
                    return CompletedDownload.save(r, target, true, this, progress);
                }
                return receive(r, target, key, tag, 0, total, progress);
            }
        } catch (IOException error) {
            return get() ? Result.RESPONSE_ERROR : Result.CANCELED;
        } finally {
            if (deleted || published) part.delete();
        }
    }

    private Result receive(Response response, File target, byte[] key, String tag, long done,
                           long total, CompletedDownload.Progress progress) {
        if (!get()) return Result.CANCELED;
        try {
            // 头部和正文放在同一文件，重启时用实际长度计算偏移，无跨文件提交窗口。
            try (DataOutputStream out = new DataOutputStream(new FileOutputStream(part, done > 0))) {
                if (done == 0) {
                    out.write(key);
                    out.writeUTF(tag);
                }
                InputStream input = response.body().byteStream();
                byte[] buffer = new byte[32768];
                while (get()) {
                    int n;
                    try {
                        n = input.read(buffer);
                    } catch (IOException disconnected) {
                        return get() ? Result.RESPONSE_ERROR : Result.CANCELED;
                    }
                    if (n == -1) break;
                    if (!get()) return Result.CANCELED;
                    if (n > total - done) {
                        part.delete();
                        return Result.RESPONSE_ERROR;
                    }
                    out.write(buffer, 0, n);
                    done += n;
                    if (progress != null) progress.update(done, total);
                }
            }
            if (!get()) return Result.CANCELED;
            if (done != total) return Result.RESPONSE_ERROR;
            // 私有缓存和用户选择的目录可能跨卷，最终仍在目标目录内原子发布。
            try (DataInputStream in = new DataInputStream(new FileInputStream(part))) {
                byte[] stored = new byte[key.length];
                in.readFully(stored);
                if (!MessageDigest.isEqual(stored, key) || !tag.equals(in.readUTF())) return Result.FILE_ERROR;
                return CompletedDownload.publish(in, target, total, this, null);
            }
        } catch (IOException | SecurityException local) {
            if (get()) part.delete();
            return get() ? Result.FILE_ERROR : Result.CANCELED;
        }
    }
}
