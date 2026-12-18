package com.RobinNotBad.BiliClient.source.play;

import com.RobinNotBad.BiliClient.source.net.UrlGuard;
import com.RobinNotBad.BiliClient.util.Logu;
import com.RobinNotBad.BiliClient.util.NetWorkUtil;

import java.io.BufferedInputStream;
import java.io.BufferedReader;
import java.io.IOException;
import java.io.InputStreamReader;
import java.io.OutputStream;
import java.net.InetAddress;
import java.net.ServerSocket;
import java.net.Socket;
import java.util.LinkedHashMap;
import java.util.Locale;
import java.util.Map;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.ThreadFactory;
import java.util.concurrent.TimeUnit;

import okhttp3.CookieJar;
import okhttp3.OkHttpClient;
import okhttp3.Request;
import okhttp3.Response;
import okhttp3.ResponseBody;

/**
 * 第三方加密 HLS 的 loopback 代理。
 *
 * <p><b>解决什么问题</b>：ijk（k0.8.8 / FFmpeg 3.4）打不开
 * {@code crypto+https://cdn:9999/...ts} 这种「AES-128 加密 + 非 443 端口」的分片——
 * 真机日志里 {@code Opening 'crypto+https://…'} 与 {@code Failed to open segment}
 * 出现在同一毫秒，连 DNS 都没发起；而同一 URL 用 curl 是 200 / 1.88MB / TLS1.2 正常。
 * 这是播放器内核的协议层能力边界，不是地址失效也不是防盗链。
 *
 * <p><b>怎么做</b>：把 m3u8 里的 key URI 与所有分片 URL 改写成
 * {@code http://127.0.0.1:<port>/f/<token>}，ijk 改播本地 m3u8；
 * 代理收到 {@code /f/<token>} 时用 OkHttp 带原始 UA/Referer/Cookie 转发真实资源。
 * 这样分片变成 {@code crypto+http://127.0.0.1}，绕开内核不支持的组合。
 * 多级 m3u8（{@code #EXT-X-STREAM-INF}）在转发时递归改写，同样能走。
 *
 * <p><b>安全边界</b>：只绑 127.0.0.1；客户端只能按 token 取「本次注册过的 URL」，
 * 不接受任意地址（防 SSRF / 内网探测）；转发前仍过 {@link UrlGuard}；
 * 日志只记录阶段、状态和内容分类，不输出地址、请求头或异常原文。
 *
 * <p>只在第三方 HLS 播放时启用；B 站链路与普通 mp4 直链零改动。启动失败一律回退原地址。
 */
public final class LocalHlsProxy {

    private static final String TAG = "third-hls";
    private static final long MAX_FORWARD_BYTES = 16L * 1024 * 1024;

    private static final LocalHlsProxy INSTANCE = new LocalHlsProxy();

    public static LocalHlsProxy get() {
        return INSTANCE;
    }

    private final OkHttpClient client = NetWorkUtil.setOkHttpSsl(new OkHttpClient.Builder())
            .cookieJar(CookieJar.NO_COOKIES)
            .followRedirects(true)
            .followSslRedirects(true)
            .retryOnConnectionFailure(true)
            .connectTimeout(8, TimeUnit.SECONDS)
            .readTimeout(20, TimeUnit.SECONDS)
            .dns(new NetWorkUtil.Inet4Selector())
            .build();

    private static final long PLAYLIST_CACHE_TTL_MS = 5 * 60 * 1000L;
    private static final int PLAYLIST_CACHE_MAX = 16;

    /** 会话/token 路由表（纯逻辑，见 HlsRouteTable；上限与淘汰规则在那里） */
    private final HlsRouteTable table = new HlsRouteTable();
    /** 同一集重看：省掉一次 m3u8 网络往返；改写仍每次重做，保证 token 绑定当前会话 */
    private final LinkedHashMap<String, CachedPlaylist> playlistCache = new LinkedHashMap<>();

    private ServerSocket server;
    private int port = -1;
    private ExecutorService workers;

    private LocalHlsProxy() {
    }

    private static final class CachedPlaylist {
        final String body;
        final String base;
        final long at;

        CachedPlaylist(String body, String base, long at) {
            this.body = body;
            this.base = base;
            this.at = at;
        }
    }

    /**
     * 把第三方 m3u8 变成本地可播地址。
     *
     * @return 本地 URL；非 HLS / 任何一步失败时原样返回 {@code mediaUrl}（调用方无需分支处理）
     */
    public String rewrite(String mediaUrl, Map<String, String> headers) {
        if (mediaUrl == null || !mediaUrl.toLowerCase(Locale.ROOT).contains(".m3u8")) {
            Logu.w(TAG, "stage=bypass reason=non_hls");
            return mediaUrl;
        }
        String stage = "bind";
        try {
            ensureServer();
            stage = "manifest";
            CachedPlaylist playlist;
            synchronized (playlistCache) {
                playlist = playlistCache.get(mediaUrl);
                if (playlist != null && System.currentTimeMillis() - playlist.at >= PLAYLIST_CACHE_TTL_MS) {
                    playlistCache.remove(mediaUrl);
                    playlist = null;
                }
            }
            if (playlist == null) {
                playlist = fetchPlaylist(mediaUrl, headers);
                if (playlist == null) return mediaUrl;
                synchronized (playlistCache) {
                    playlistCache.put(mediaUrl, playlist);
                    while (playlistCache.size() > PLAYLIST_CACHE_MAX) {
                        playlistCache.remove(playlistCache.keySet().iterator().next());
                    }
                }
            } else {
                Logu.w(TAG, "stage=manifest result=cache_hit");
            }

            stage = "rewrite";
            HlsRouteTable.Session session = table.newSession(playlist.base, headers);
            String rewritten = HlsPlaylist.rewrite(playlist.body, playlist.base,
                    absolute -> localForwardUrl(table.routeFor(absolute, session)));
            session.playlist = rewritten.getBytes("UTF-8");

            table.register(session);
            String local = "http://127.0.0.1:" + port + "/p/" + session.id + "/index.m3u8";
            Logu.w(TAG, "stage=rewrite result=ready routes=" + session.tokens.size()
                    + " seq=" + session.diagSequence
                    + HlsPlaylist.diagnostics(rewritten, localForwardUrl("")));
            return local;
        } catch (Throwable t) {
            Logu.w(TAG, "stage=" + stage + " fallback=" + HlsPayload.failure(t));
            return mediaUrl;
        }
    }

    // ---------------------------------------------------------------- 路由登记
    // 播放列表改写本身在 HlsPlaylist、会话/token 表在 HlsRouteTable（两者都是纯 Java，可单测），
    // 这里只负责把它们接到本地端口上。

    /** token → 本机转发地址 */
    private String localForwardUrl(String token) {
        return "http://127.0.0.1:" + port + "/f/" + token;
    }

    // ---------------------------------------------------------------- HTTP 服务

    private synchronized void ensureServer() throws IOException {
        if (server != null && !server.isClosed()) return;
        server = new ServerSocket(0, 16, InetAddress.getByName("127.0.0.1"));
        port = server.getLocalPort();
        workers = Executors.newFixedThreadPool(4, new ThreadFactory() {
            @Override
            public Thread newThread(Runnable r) {
                Thread thread = new Thread(r, "hls-proxy-worker");
                thread.setDaemon(true);
                return thread;
            }
        });
        Thread accept = new Thread(() -> {
            while (server != null && !server.isClosed()) {
                try {
                    final Socket socket = server.accept();
                    socket.setSoTimeout(30_000);
                    workers.execute(() -> handle(socket));
                } catch (IOException e) {
                    if (server == null || server.isClosed()) return;
                }
            }
        }, "hls-proxy-accept");
        accept.setDaemon(true);
        accept.start();
    }

    private void handle(Socket socket) {
        try {
            BufferedReader reader = new BufferedReader(
                    new InputStreamReader(socket.getInputStream(), "ISO-8859-1"));
            String requestLine = reader.readLine();
            if (requestLine == null) return;
            String[] parts = requestLine.split(" ");
            if (parts.length < 2) return;
            String path = parts[1];

            if (path.startsWith("/p/")) {
                String id = path.substring(3);
                int slash = id.indexOf('/');
                if (slash >= 0) id = id.substring(0, slash);
                HlsRouteTable.Session session = table.session(id);
                if (session == null) {
                    writeError(socket.getOutputStream(), 404, "session gone");
                    Logu.w(TAG, "stage=local_manifest code=404 result=sent");
                } else {
                    boolean first = session.firstManifest.compareAndSet(false, true);
                    if (first) Logu.w(TAG, "stage=local_manifest code=200 result=write_start"
                            + " seq=" + session.diagSequence + " bytes=" + session.playlist.length);
                    writeOk(socket.getOutputStream(), "application/vnd.apple.mpegurl",
                            session.playlist);
                    if (first) Logu.w(TAG, "stage=local_manifest code=200 result=sent seq=" + session.diagSequence);
                }
            } else if (path.startsWith("/f/")) {
                forward(path.substring(3), socket.getOutputStream());
            } else {
                writeError(socket.getOutputStream(), 404, "not found");
            }
        } catch (Throwable t) {
            Logu.w(TAG, "stage=local error=" + HlsPayload.failure(t));
        } finally {
            try {
                socket.close();
            } catch (IOException ignored) {
            }
        }
    }

    /** 转发真实资源；若返回的是另一级 m3u8，继续改写，支持多级播放列表 */
    private void forward(String token, OutputStream out) throws IOException {
        HlsRouteTable.Route route = table.route(token);
        if (route != null && route.firstIngress.compareAndSet(false, true)) {
            Logu.w(TAG, "stage=resource_ingress result=matched seq=" + route.diagSequence);
        }
        if (route == null || UrlGuard.check(route.url) != null) {
            writeError(out, 403, "unknown route");
            Logu.w(TAG, "stage=resource_ingress result=refused code=403");
            return;
        }
        Request.Builder builder = new Request.Builder().url(route.url);
        for (Map.Entry<String, String> entry : route.headers.entrySet()) {
            if (entry.getValue() != null) builder.header(entry.getKey(), entry.getValue());
        }
        Response response = null;
        try {
            response = client.newCall(builder.build()).execute();
            if (!response.isSuccessful()) {
                Logu.w(TAG, "stage=resource error=http code=" + response.code());
                writeError(out, response.code(), "upstream " + response.code());
                return;
            }
            ResponseBody body = response.body();
            if (body == null) {
                Logu.w(TAG, "stage=resource error=empty");
                writeError(out, 502, "empty body");
                return;
            }
            if (body.contentLength() > MAX_FORWARD_BYTES) {
                Logu.w(TAG, "stage=resource error=size_limit");
                writeError(out, 502, "segment too large");
                return;
            }
            String contentType = response.header("Content-Type", "application/octet-stream");
            BufferedInputStream input = new BufferedInputStream(HlsPayload.bounded(body, MAX_FORWARD_BYTES));
            // 只探测播放列表签名所需的前 16B，不把媒体分片读成完整数组。
            input.mark(16);
            byte[] prefix = new byte[16];
            int size = 0;
            while (size < prefix.length) {
                int n = input.read(prefix, size, prefix.length - size);
                if (n < 0) break;
                size += n;
            }
            input.reset();
            if (HlsPlaylist.isPlaylist(contentType, prefix)) {
                byte[] playlist;
                try {
                    playlist = HlsPayload.readSmall(HlsPayload.bounded(
                            input, body.contentLength(), HlsPayload.MAX_PLAYLIST));
                } catch (IOException e) {
                    Logu.w(TAG, "stage=child error=" + HlsPayload.failure(e));
                    writeError(out, 502, "playlist unavailable");
                    return;
                }
                String base = HlsPlaylist.responseBase(route.url, response.request().url().toString());
                HlsRouteTable.Session session = table.newSessionWithId(
                        "sub" + token, base, route.headers);
                String rewritten = HlsPlaylist.rewrite(new String(playlist, "UTF-8"), base,
                        absolute -> localForwardUrl(table.routeFor(absolute, session)));
                table.register(session);
                writeOk(out, "application/vnd.apple.mpegurl", rewritten.getBytes("UTF-8"));
                Logu.w(TAG, "stage=child result=sent code=200 seq=" + session.diagSequence
                        + HlsPlaylist.diagnostics(rewritten, localForwardUrl("")));
            } else {
                if (route.firstResource.compareAndSet(false, true) || size <= 0 || prefix[0] == '<') {
                    Logu.w(TAG, "stage=resource code=" + response.code()
                            + " prefix=" + HlsPayload.prefixKind(prefix, size));
                }
                long length = body.contentLength();
                writeOkHeaders(out, contentType, length);
                HlsPayload.copy(input, out, null, length < 0);
                out.flush();
            }
        } finally {
            if (response != null) response.close();
        }
    }

    // ---------------------------------------------------------------- 工具

    private CachedPlaylist fetchPlaylist(String url, Map<String, String> headers) throws IOException {
        Request.Builder builder = new Request.Builder().url(url);
        for (Map.Entry<String, String> entry : headers.entrySet()) {
            if (entry.getValue() != null) builder.header(entry.getKey(), entry.getValue());
        }
        Response response = client.newCall(builder.build()).execute();
        try {
            ResponseBody body = response.body();
            if (!response.isSuccessful() || body == null) {
                Logu.w(TAG, "stage=manifest fallback=" + (response.isSuccessful() ? "empty" : "http")
                        + " code=" + response.code());
                return null;
            }
            byte[] bytes = HlsPayload.readSmall(HlsPayload.bounded(body, HlsPayload.MAX_PLAYLIST));
            String text = new String(bytes, "UTF-8");
            if (!text.contains("#EXTM3U")) {
                Logu.w(TAG, "stage=manifest fallback=no_marker code=" + response.code()
                        + " prefix=" + HlsPayload.prefixKind(bytes, bytes.length));
                return null;
            }
            String base = HlsPlaylist.responseBase(url, response.request().url().toString());
            Logu.w(TAG, "stage=manifest result=ok code=" + response.code()
                    + " redirected=" + (response.priorResponse() != null));
            return new CachedPlaylist(text, base, System.currentTimeMillis());
        } finally {
            response.close();
        }
    }

    private static void writeOk(OutputStream out, String contentType, byte[] bytes)
            throws IOException {
        writeOkHeaders(out, contentType, bytes.length);
        out.write(bytes);
        out.flush();
    }

    private static void writeOkHeaders(OutputStream out, String contentType, long size) throws IOException {
        StringBuilder head = new StringBuilder(128);
        head.append("HTTP/1.1 200 OK\r\n")
                .append("Content-Type: ").append(contentType).append("\r\n");
        if (size >= 0) head.append("Content-Length: ").append(size).append("\r\n");
        else head.append("Transfer-Encoding: chunked\r\n");
        head.append("Connection: close\r\n\r\n");
        out.write(head.toString().getBytes("US-ASCII"));
    }

    private static void writeError(OutputStream out, int code, String message) throws IOException {
        byte[] bytes = message.getBytes("US-ASCII");
        out.write(("HTTP/1.1 " + code + " proxy\r\nContent-Length: " + bytes.length
                + "\r\nConnection: close\r\n\r\n").getBytes("US-ASCII"));
        out.write(bytes);
        out.flush();
    }
}
