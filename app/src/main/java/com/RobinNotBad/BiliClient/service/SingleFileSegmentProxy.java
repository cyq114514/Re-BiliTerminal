package com.RobinNotBad.BiliClient.service;

import com.RobinNotBad.BiliClient.api.PlayerApi;
import com.RobinNotBad.BiliClient.util.Logu;

import java.io.BufferedInputStream;
import java.io.BufferedOutputStream;
import java.io.Closeable;
import java.io.File;
import java.io.FileInputStream;
import java.io.FileNotFoundException;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.InetAddress;
import java.net.ServerSocket;
import java.net.Socket;
import java.nio.charset.StandardCharsets;
import java.util.Collections;
import java.util.HashMap;
import java.util.Iterator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.RejectedExecutionException;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;

import okhttp3.Call;
import okhttp3.HttpUrl;
import okhttp3.Request;
import okhttp3.Response;

/**
 * 非 DASH 单文件长视频的分段加载本地代理。
 *
 * <p>背景：旧的 durl 直链是整段 MP4/FLV，播放器只发一个持续的长连接，遇到慢 CDN 或
 * 需要先读文件尾（moov 在末尾）的 MP4 时起播要等很久。本代理把远端文件按固定字节
 * 大小切成段，本地只暴露一个标准的 HTTP Range 端点：</p>
 * <ul>
 *   <li>播放器只等第一段下载完就开始起播，不必等整段缓冲；</li>
 *   <li>两个下载线程提前预取播放位置之后的分段，吞吐不再受播放器单连接读取节奏限制；</li>
 *   <li>元数据就绪后优先预取文件尾分段，moov 在末尾的 MP4 可更快起播；</li>
 *   <li>已下载分段落在会话临时目录并做 LRU 限制（默认最多 32MB），拖动回看不再重复请求；</li>
 *   <li>上游不支持 Range 或响应异常时，自动回退为透明透传，行为与旧单文件代理一致。</li>
 * </ul>
 *
 * <p>只使用本地回环地址，不把上游签名地址暴露给播放器，也不接受客户端提供的 URL。
 * 关闭时取消未完成请求并删除本次会话的临时文件。</p>
 */
public final class SingleFileSegmentProxy implements Closeable {
    /** 每段字节数：首段下载完即可起播，太小会增加请求数，太大拖慢起播。 */
    static final int DEFAULT_SEGMENT_BYTES = 256 * 1024;
    /** 本次会话最多保留的已下载分段字节数。 */
    static final long DEFAULT_CACHE_BYTES = 32L * 1024 * 1024;
    /** 播放位置之后提前预取的分段数（两个下载线程并行消费）。 */
    private static final int PREFETCH_AHEAD = 4;
    private static final int DOWNLOAD_THREADS = 2;
    private static final int MAX_PEERS = 8;
    private static final int MAX_REDIRECTS = 3;
    private static final long METADATA_TIMEOUT_MS = 30_000L;
    private static final long CHUNK_TIMEOUT_MS = 45_000L;
    private static final long STALE_SESSION_MS = 24L * 60 * 60 * 1000;

    private final ServerSocket server;
    private final String path = "/" + UUID.randomUUID() + "/";
    private final String base;
    private final List<HttpUrl> urls;
    private final File cacheRoot;
    private final File sessionDir;
    private final int segmentBytes;
    private final int maxCachedChunks;
    private final ExecutorService peers = Executors.newFixedThreadPool(4);
    private final Set<Socket> peerSockets = Collections.newSetFromMap(new ConcurrentHashMap<>());
    private final Set<Call> activeCalls = Collections.newSetFromMap(new ConcurrentHashMap<>());
    private final AtomicBoolean closing = new AtomicBoolean();

    private final Object lock = new Object();
    /** 远端文件总字节数，-1 表示尚未探测到。 */
    private long totalLength = -1;
    private boolean metadataReady;
    private boolean metadataFailed;
    private boolean rangeUnsupported;
    private String contentType = "video/mp4";
    /** 当前活跃 Range 请求的播放位置（token -> chunk index），多个并发请求可同时驱动预取。 */
    private final Map<Integer, Integer> focuses = new HashMap<>();
    private int nextFocusToken = 1;
    private int tailChunk = -1;
    private boolean tailPriorityPending = true;
    /** 最近一次成功取流用的候选下标：首选地址失效后，后续分段直接从可用地址开始，避免每段都重试坏节点。 */
    private volatile int preferredCandidate;
    private final Map<Integer, Chunk> chunks = new HashMap<>();
    /** 已下载分段（chunk index -> 文件），按访问顺序做 LRU；文件被淘汰时打开中的流仍可读完。 */
    private final LinkedHashMap<Integer, File> cached =
            new LinkedHashMap<>(16, 0.75f, true);

    private static final int STATE_FETCHING = 0;
    private static final int STATE_READY = 1;
    private static final int STATE_FAILED = 2;

    private static final class Chunk {
        int state = STATE_FETCHING;
        volatile Call call;
        File file;
    }

    private enum FetchResult { SUCCESS, FAILED, CANCELLED, RANGE_UNSUPPORTED }

    /** 供播放页调用：主地址 + 候选备用地址，临时文件放在应用缓存目录下。 */
    public static SingleFileSegmentProxy open(String video, List<String> backups, File cacheRoot)
            throws IOException {
        return new SingleFileSegmentProxy(video, backups, cacheRoot,
                DEFAULT_SEGMENT_BYTES, DEFAULT_CACHE_BYTES);
    }

    SingleFileSegmentProxy(String video, List<String> backups, File cacheRoot,
                           int segmentBytes, long maxCacheBytes) throws IOException {
        if (segmentBytes <= 0) throw new IllegalArgumentException("segmentBytes <= 0");
        this.segmentBytes = segmentBytes;
        this.maxCachedChunks = (int) Math.max(1L, maxCacheBytes / segmentBytes);
        this.urls = DashPlaybackProxy.candidates(video, backups);
        if (this.urls.isEmpty()) throw new IOException("没有可用的媒体地址");
        this.cacheRoot = cacheRoot;
        if (cacheRoot != null) {
            if (!cacheRoot.exists() && !cacheRoot.mkdirs() && !cacheRoot.exists()) {
                throw new IOException("无法创建分段缓存目录");
            }
            pruneStaleSessions(cacheRoot);
            sessionDir = new File(cacheRoot, "sfs-" + UUID.randomUUID());
            if (!sessionDir.mkdirs() && !sessionDir.exists()) {
                throw new IOException("无法创建分段会话目录");
            }
        } else {
            sessionDir = null;
        }
        server = new ServerSocket(0, 4, InetAddress.getByName("127.0.0.1"));
        base = "http://127.0.0.1:" + server.getLocalPort() + path;
        try {
            Thread listener = new Thread(this::accept, "ijk-segment");
            listener.start();
            for (int i = 0; i < DOWNLOAD_THREADS; i++) {
                Thread downloader = new Thread(this::downloadLoop, "ijk-segment-dl-" + i);
                downloader.setDaemon(true);
                downloader.start();
            }
        } catch (Throwable threadFailure) {
            close();
            throw threadFailure;
        }
    }

    public String url() {
        return base + "video.mp4";
    }

    private int segmentCount() {
        if (totalLength <= 0) return 0;
        return (int) ((totalLength + segmentBytes - 1) / segmentBytes);
    }

    private void accept() {
        try {
            while (!closing.get()) {
                Socket socket = server.accept();
                if (closing.get() || peerSockets.size() >= MAX_PEERS) {
                    socket.close();
                    continue;
                }
                peerSockets.add(socket);
                try {
                    peers.execute(() -> serve(socket));
                } catch (RejectedExecutionException stopped) {
                    peerSockets.remove(socket);
                    socket.close();
                }
            }
        } catch (IOException stopped) {
            // close() wakes accept() with a SocketException.
        } finally {
            releaseOnListenerExit();
        }
    }

    private void releaseOnListenerExit() {
        synchronized (lock) {
            for (Chunk chunk : chunks.values()) {
                Call call = chunk.call;
                if (call != null) call.cancel();
            }
            lock.notifyAll();
        }
        for (Call call : activeCalls) call.cancel();
        for (Socket socket : peerSockets) {
            try {
                socket.close();
            } catch (IOException ignored) {
            }
        }
        peerSockets.clear();
        peers.shutdownNow();
    }

    /** 仅唤醒/取消在途请求，可在主线程调用；临时文件清理在后台完成。 */
    @Override
    public void close() {
        if (!closing.compareAndSet(false, true)) return;
        try {
            server.close();
        } catch (IOException ignored) {
        }
        for (Call call : activeCalls) call.cancel();
        for (Socket socket : peerSockets) {
            try {
                socket.close();
            } catch (IOException ignored) {
            }
        }
        synchronized (lock) {
            lock.notifyAll();
        }
        peers.shutdown();
        final File dir = sessionDir;
        if (dir != null) {
            Thread cleanup = new Thread(() -> deleteRecursively(dir), "ijk-segment-clean");
            cleanup.setDaemon(true);
            cleanup.start();
        }
    }

    // ------------------------------------------------------------------ 下载与分段缓存

    private void downloadLoop() {
        while (!closing.get()) {
            int index;
            Chunk chunk;
            synchronized (lock) {
                while (true) {
                    if (closing.get()) return;
                    index = nextChunkToFetchLocked();
                    if (index >= 0) {
                        if (chunks.containsKey(index)) {
                            // 理论上不会发生：候选块在锁内检查并占用
                            continue;
                        }
                        chunk = new Chunk();
                        chunks.put(index, chunk);
                        break;
                    }
                    try {
                        lock.wait(500);
                    } catch (InterruptedException e) {
                        return;
                    }
                }
            }
            FetchResult result = fetchChunk(index, chunk);
            synchronized (lock) {
                if (result == FetchResult.SUCCESS && chunk.file != null && !closing.get()) {
                    chunk.state = STATE_READY;
                    cached.put(index, chunk.file);
                    trimCacheLocked();
                } else if (result == FetchResult.RANGE_UNSUPPORTED) {
                    chunks.remove(index);
                    rangeUnsupported = true;
                    metadataReady = true;
                } else if (closing.get() || result == FetchResult.CANCELLED) {
                    chunks.remove(index);
                    if (closing.get()) return;
                } else {
                    chunk.state = STATE_FAILED;
                    if (totalLength < 0 && index == 0) metadataFailed = true;
                }
                lock.notifyAll();
            }
        }
    }

    /** 返回下一个待下载分段；-1 表示当前没有可预取的分段。调用方需持有 lock。 */
    private int nextChunkToFetchLocked() {
        if (rangeUnsupported || metadataFailed || closing.get()) return -1;
        if (totalLength < 0) {
            return chunks.containsKey(0) ? -1 : 0;
        }
        int count = segmentCount();
        if (count <= 0) return -1;
        // moov 在文件尾的 MP4 很常见：元数据已知后先把尾段取回来，避免播放器再等一次往返。
        // 只做一次，尾段被 LRU 淘汰后不应再抢占正常预取窗口。
        if (tailPriorityPending && tailChunk >= 0 && tailChunk < count) {
            if (!chunks.containsKey(tailChunk)) {
                tailPriorityPending = false;
                return tailChunk;
            }
            tailPriorityPending = false;
        }
        if (focuses.isEmpty()) {
            // 没有活跃 Range 请求时不继续抢带宽预取；等下一次请求登记焦点再继续。
            return -1;
        }
        // 多个并发 Range 请求（如 seek 时旧连接未断、新连接已到）各自有焦点：
        // 按离各焦点由近到远轮流补块，避免两边互相取消导致饿死。
        int[] active = new int[focuses.size()];
        int n = 0;
        for (int value : focuses.values()) active[n++] = value;
        for (int offset = 0; offset <= PREFETCH_AHEAD; offset++) {
            for (int i = 0; i < n; i++) {
                int candidate = active[i] + offset;
                if (candidate >= 0 && candidate < count && !chunks.containsKey(candidate)) {
                    return candidate;
                }
            }
        }
        return -1;
    }

    private void learnMetadata(long total, String type) {
        synchronized (lock) {
            if (totalLength < 0 && total > 0) {
                totalLength = total;
                if (type != null && !type.isEmpty()) contentType = type;
                tailChunk = segmentCount() - 1;
                metadataReady = true;
                lock.notifyAll();
            }
        }
    }

    private void trimCacheLocked() {
        while (cached.size() > maxCachedChunks) {
            Iterator<Map.Entry<Integer, File>> it = cached.entrySet().iterator();
            Map.Entry<Integer, File> eldest = it.next();
            it.remove();
            Chunk chunk = chunks.get(eldest.getKey());
            if (chunk != null && chunk.state == STATE_READY) chunks.remove(eldest.getKey());
            File file = eldest.getValue();
            if (file != null && !file.delete() && file.exists()) {
                file.deleteOnExit();
            }
        }
    }

    private FetchResult fetchChunk(int index, Chunk chunk) {
        long start = (long) index * segmentBytes;
        long knownTotal;
        synchronized (lock) {
            knownTotal = totalLength;
        }
        long end = knownTotal > 0
                ? Math.min(start + segmentBytes - 1, knownTotal - 1)
                : start + segmentBytes - 1;
        if (knownTotal > 0 && start >= knownTotal) return FetchResult.FAILED;

        int preferred = preferredCandidate;
        for (int candidateOffset = 0; candidateOffset < urls.size(); candidateOffset++) {
            int candidateIndex = (preferred + candidateOffset) % urls.size();
            HttpUrl url = urls.get(candidateIndex);
            for (int hop = 0; hop <= MAX_REDIRECTS; hop++) {
                if (closing.get()) return FetchResult.CANCELLED;
                Request request = buildRequest(url, "bytes=" + start + "-" + end);
                Call call = DashPlaybackProxy.SHARED_CLIENT.newCall(request);
                chunk.call = call;
                activeCalls.add(call);
                Response response = null;
                try {
                    if (closing.get()) {
                        call.cancel();
                        return FetchResult.CANCELLED;
                    }
                    response = call.execute();
                    int code = response.code();
                    if (response.isRedirect()) {
                        String location = response.header("Location");
                        response.close();
                        response = null;
                        HttpUrl next = location == null ? null : redirectTarget(url, location);
                        if (next == null) break;
                        url = next;
                        continue;
                    }
                    if (code == 200 && index == 0 && start == 0) {
                        // 上游忽略 Range 直接返回 200：退回透明透传，保证还能播。
                        return FetchResult.RANGE_UNSUPPORTED;
                    }
                    if (code != 206) {
                        Logu.w("segment-proxy", "chunk " + index + " HTTP " + code);
                        break;
                    }
                    long[] span = parseContentRange(response.header("Content-Range"));
                    if (span == null || span[0] != start || span[1] < span[0]) break;
                    long total = span[2];
                    if (total > 0) {
                        end = Math.min(start + segmentBytes - 1, total - 1);
                        learnMetadata(total, response.header("Content-Type"));
                    }
                    long expected = end - start + 1;
                    if (span[1] - span[0] + 1 != expected) break;
                    File part = new File(sessionDir, index + ".part");
                    boolean copied = copyExpected(response.body().byteStream(), part, expected);
                    response.close();
                    response = null;
                    if (!copied) {
                        part.delete();
                        if (closing.get()) return FetchResult.CANCELLED;
                        break;
                    }
                    File ready = new File(sessionDir, index + ".chunk");
                    if (ready.exists() && !ready.delete()) {
                        part.delete();
                        break;
                    }
                    if (!part.renameTo(ready)) {
                        part.delete();
                        break;
                    }
                    chunk.file = ready;
                    preferredCandidate = candidateIndex;
                    return FetchResult.SUCCESS;
                } catch (IOException failure) {
                    if (closing.get()) return FetchResult.CANCELLED;
                } catch (RuntimeException failure) {
                    if (closing.get()) return FetchResult.CANCELLED;
                } finally {
                    chunk.call = null;
                    activeCalls.remove(call);
                    if (response != null) response.close();
                }
            }
        }
        return FetchResult.FAILED;
    }

    private Request buildRequest(HttpUrl url, String range) {
        Request.Builder builder = new Request.Builder().url(url)
                .header("Accept-Encoding", "identity");
        for (Map.Entry<String, String> header
                : PlayerApi.mediaHeadersFor(url.toString()).entrySet()) {
            if (header.getValue() != null) builder.header(header.getKey(), header.getValue());
        }
        if (range != null) builder.header("Range", range);
        return builder.build();
    }

    private static boolean copyExpected(InputStream in, File file, long expected)
            throws IOException {
        byte[] buffer = new byte[16384];
        long left = expected;
        try (OutputStream out = new BufferedOutputStream(new FileOutputStream(file))) {
            while (left > 0) {
                int want = (int) Math.min(buffer.length, left);
                int read = in.read(buffer, 0, want);
                if (read == -1) return false;
                out.write(buffer, 0, read);
                left -= read;
            }
            out.flush();
        }
        return true;
    }

    /** 打开一个已就绪的分段；未下载时唤醒下载线程并等待。 */
    private FileInputStream openReadyChunk(int index, int focusToken) throws IOException {
        synchronized (lock) {
            focuses.put(focusToken, index);
            lock.notifyAll();
        }
        long deadline = System.nanoTime() + TimeUnit.MILLISECONDS.toNanos(CHUNK_TIMEOUT_MS);
        synchronized (lock) {
            while (true) {
                if (closing.get()) throw new IOException("proxy closed");
                Chunk chunk = chunks.get(index);
                if (chunk != null) {
                    if (chunk.state == STATE_READY && chunk.file != null) {
                        // 触摸 LRU，再在锁内打开，避免刚取到文件就被淘汰删除。
                        cached.get(index);
                        try {
                            return new FileInputStream(chunk.file);
                        } catch (FileNotFoundException vanished) {
                            chunks.remove(index);
                            continue;
                        }
                    }
                    if (chunk.state == STATE_FAILED) {
                        throw new IOException("segment " + index + " failed");
                    }
                } else {
                    lock.notifyAll();
                }
                long remainingMs = (deadline - System.nanoTime()) / 1_000_000L;
                if (remainingMs <= 0) throw new IOException("segment " + index + " timeout");
                try {
                    lock.wait(Math.min(remainingMs, 500L));
                } catch (InterruptedException interrupted) {
                    Thread.currentThread().interrupt();
                    throw new IOException("segment wait interrupted");
                }
            }
        }
    }

    private int registerFocus(int chunk) {
        synchronized (lock) {
            int token = nextFocusToken++;
            focuses.put(token, Math.max(0, chunk));
            lock.notifyAll();
            return token;
        }
    }

    private void releaseFocus(int token) {
        if (token <= 0) return;
        synchronized (lock) {
            focuses.remove(token);
            lock.notifyAll();
        }
    }

    // ------------------------------------------------------------------ 本地 HTTP 端点

    private void serve(Socket socket) {
        int focusToken = -1;
        try (Socket peer = socket) {
            peer.setSoTimeout(5000);
            InputStream in = new BufferedInputStream(peer.getInputStream());
            OutputStream out = new BufferedOutputStream(peer.getOutputStream());
            String line = readLine(in);
            boolean head = line.startsWith("HEAD " + path);
            if (!head && !line.startsWith("GET " + path)) return;
            String range = null;
            for (int i = 0; i < 64; i++) {
                line = readLine(in);
                if (line.isEmpty()) break;
                if (line.regionMatches(true, 0, "Range:", 0, 6)) range = line.substring(6).trim();
            }
            if (!awaitMetadata()) {
                boolean passthrough;
                synchronized (lock) {
                    passthrough = rangeUnsupported;
                }
                if (passthrough) {
                    passthrough(out, range);
                } else {
                    write(out, "HTTP/1.1 502 Bad Gateway\r\nConnection: close\r\n"
                            + "Content-Length: 0\r\n\r\n");
                    out.flush();
                }
                return;
            }
            long total;
            String type;
            synchronized (lock) {
                total = totalLength;
                type = contentType;
            }
            boolean hasRange = range != null && range.trim().regionMatches(true, 0, "bytes=", 0, 6);
            long[] bounds;
            if (hasRange) {
                bounds = parseRange(range, total);
                if (bounds == null) {
                    write(out, "HTTP/1.1 416 Range Not Satisfiable\r\nConnection: close\r\n"
                            + "Content-Range: bytes */" + total + "\r\nContent-Length: 0\r\n\r\n");
                    out.flush();
                    return;
                }
            } else {
                bounds = new long[]{0, total - 1};
            }
            long start = bounds[0];
            long end = bounds[1];
            StringBuilder header = new StringBuilder(256);
            header.append(hasRange ? "HTTP/1.1 206 Partial Content\r\n" : "HTTP/1.1 200 OK\r\n");
            header.append("Content-Type: ").append(type).append("\r\n");
            header.append("Content-Length: ").append(end - start + 1).append("\r\n");
            if (hasRange) header.append("Content-Range: bytes ").append(start).append('-')
                    .append(end).append('/').append(total).append("\r\n");
            header.append("Accept-Ranges: bytes\r\nConnection: close\r\n\r\n");
            write(out, header.toString());
            out.flush();
            if (head) return;

            focusToken = registerFocus((int) (start / segmentBytes));
            byte[] buffer = new byte[32768];
            long pos = start;
            while (pos <= end) {
                if (closing.get()) return;
                int index = (int) (pos / segmentBytes);
                long chunkStart = (long) index * segmentBytes;
                long upTo = Math.min(end, chunkStart + segmentBytes - 1);
                try (InputStream chunkIn = openReadyChunk(index, focusToken)) {
                    skipFully(chunkIn, pos - chunkStart);
                    long remain = upTo - pos + 1;
                    while (remain > 0) {
                        int want = (int) Math.min(buffer.length, remain);
                        int read = chunkIn.read(buffer, 0, want);
                        if (read == -1) throw new IOException("segment truncated");
                        out.write(buffer, 0, read);
                        remain -= read;
                        pos += read;
                    }
                    out.flush();
                }
            }
        } catch (IOException ignored) {
            // 播放器在 seek 或 release 时会关闭旧 Range 连接。
        } finally {
            releaseFocus(focusToken);
            peerSockets.remove(socket);
        }
    }

    private boolean awaitMetadata() {
        long deadline = System.nanoTime() + TimeUnit.MILLISECONDS.toNanos(METADATA_TIMEOUT_MS);
        synchronized (lock) {
            while (!metadataReady && !metadataFailed && !closing.get()) {
                long remainingMs = (deadline - System.nanoTime()) / 1_000_000L;
                if (remainingMs <= 0) return false;
                try {
                    lock.wait(Math.min(remainingMs, 500L));
                } catch (InterruptedException interrupted) {
                    Thread.currentThread().interrupt();
                    return false;
                }
            }
            return metadataReady && !rangeUnsupported && !closing.get();
        }
    }

    /** 上游不支持 Range 时按原来的单文件方式透传，仍然只让播放器访问本地回环。 */
    private void passthrough(OutputStream out, String range) throws IOException {
        for (HttpUrl candidate : urls) {
            HttpUrl url = candidate;
            for (int hop = 0; hop <= MAX_REDIRECTS; hop++) {
                if (closing.get()) return;
                Request request = buildRequest(url, range);
                Call call = DashPlaybackProxy.SHARED_CLIENT.newCall(request);
                activeCalls.add(call);
                Response response = null;
                try {
                    response = call.execute();
                    int code = response.code();
                    if (response.isRedirect()) {
                        String location = response.header("Location");
                        response.close();
                        response = null;
                        HttpUrl next = location == null ? null : redirectTarget(url, location);
                        if (next == null) break;
                        url = next;
                        continue;
                    }
                    if ((code == 200 || code == 206) && response.body() != null) {
                        StringBuilder header = new StringBuilder(256);
                        header.append("HTTP/1.1 ").append(code)
                                .append(code == 206 ? " Partial Content\r\n" : " OK\r\n");
                        for (String name : new String[]{"Content-Type", "Content-Length",
                                "Content-Range", "Accept-Ranges"}) {
                            String value = response.header(name);
                            if (value != null) header.append(name).append(": ").append(value)
                                    .append("\r\n");
                        }
                        header.append("Connection: close\r\n\r\n");
                        write(out, header.toString());
                        byte[] buffer = new byte[32768];
                        InputStream body = response.body().byteStream();
                        int read;
                        while ((read = body.read(buffer)) != -1) {
                            out.write(buffer, 0, read);
                        }
                        out.flush();
                        return;
                    }
                    break;
                } catch (IOException failure) {
                    if (closing.get()) return;
                } finally {
                    activeCalls.remove(call);
                    if (response != null) response.close();
                }
            }
        }
        write(out, "HTTP/1.1 502 Bad Gateway\r\nConnection: close\r\nContent-Length: 0\r\n\r\n");
        out.flush();
    }

    private static String readLine(InputStream in) throws IOException {
        StringBuilder line = new StringBuilder();
        while (line.length() < 4096) {
            int c = in.read();
            if (c == -1) throw new IOException("Incomplete HTTP header");
            if (c == '\n') return line.toString();
            if (c != '\r') line.append((char) c);
        }
        throw new IOException("HTTP header too long");
    }

    private static void write(OutputStream out, String value) throws IOException {
        out.write(value.getBytes(StandardCharsets.US_ASCII));
    }

    private static void skipFully(InputStream in, long count) throws IOException {
        long left = count;
        while (left > 0) {
            long skipped = in.skip(left);
            if (skipped > 0) {
                left -= skipped;
            } else if (in.read() == -1) {
                throw new IOException("unexpected end of segment");
            } else {
                left--;
            }
        }
    }

    /** 解析单段 Range 请求（bytes=start-end / bytes=start- / bytes=-suffix）。 */
    static long[] parseRange(String header, long total) {
        if (header == null || total <= 0) return null;
        String value = header.trim();
        if (!value.regionMatches(true, 0, "bytes=", 0, 6)) return null;
        String spec = value.substring(6).trim();
        if (spec.isEmpty() || spec.indexOf(',') >= 0) return null;
        int dash = spec.indexOf('-');
        if (dash < 0) return null;
        String from = spec.substring(0, dash).trim();
        String to = spec.substring(dash + 1).trim();
        long start;
        long end;
        try {
            if (from.isEmpty()) {
                long suffix = Long.parseLong(to);
                if (suffix <= 0) return null;
                start = Math.max(0, total - suffix);
                end = total - 1;
            } else {
                start = Long.parseLong(from);
                end = to.isEmpty() ? total - 1 : Long.parseLong(to);
                if (end >= total) end = total - 1;
            }
        } catch (NumberFormatException bad) {
            return null;
        }
        if (start < 0 || start >= total || end < start) return null;
        return new long[]{start, end};
    }

    /** 解析 Content-Range: bytes start-end/total；total 为 * 时记为 -1。 */
    static long[] parseContentRange(String header) {
        if (header == null) return null;
        String value = header.trim();
        if (!value.regionMatches(true, 0, "bytes ", 0, 6)) return null;
        String spec = value.substring(6).trim();
        int slash = spec.indexOf('/');
        if (slash <= 0) return null;
        String span = spec.substring(0, slash).trim();
        String totalText = spec.substring(slash + 1).trim();
        int dash = span.indexOf('-');
        if (dash <= 0) return null;
        try {
            long start = Long.parseLong(span.substring(0, dash).trim());
            long end = Long.parseLong(span.substring(dash + 1).trim());
            long total = "*".equals(totalText) ? -1 : Long.parseLong(totalText);
            if (start < 0 || end < start) return null;
            return new long[]{start, end, total};
        } catch (NumberFormatException bad) {
            return null;
        }
    }

    /** 上游跳转只允许 HTTPS；请求头按跳转后的主机重新计算，Cookie 不会离开 B 站域名。 */
    static HttpUrl redirectTarget(HttpUrl origin, String location) {
        HttpUrl target = origin.resolve(location);
        if (target == null || !target.isHttps()) return null;
        return target;
    }

    private static void pruneStaleSessions(File root) {
        File[] children = root.listFiles();
        if (children == null) return;
        long cutoff = System.currentTimeMillis() - STALE_SESSION_MS;
        for (File child : children) {
            if (child.isDirectory() && child.getName().startsWith("sfs-")
                    && child.lastModified() < cutoff) {
                deleteRecursively(child);
            }
        }
    }

    private static void deleteRecursively(File target) {
        if (target == null) return;
        File[] children = target.listFiles();
        if (children != null) {
            for (File child : children) deleteRecursively(child);
        }
        //noinspection ResultOfMethodCallIgnored
        target.delete();
    }
}
