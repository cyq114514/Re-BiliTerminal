package com.RobinNotBad.BiliClient.service;

import com.RobinNotBad.BiliClient.api.PlayerApi;
import com.RobinNotBad.BiliClient.util.HttpTrace;
import com.RobinNotBad.BiliClient.util.HttpTraceInterceptor;
import com.RobinNotBad.BiliClient.util.NetWorkUtil;

import java.io.BufferedInputStream;
import java.io.Closeable;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.InetAddress;
import java.net.ServerSocket;
import java.net.Socket;
import java.nio.charset.StandardCharsets;
import java.util.Collections;
import java.util.ArrayList;
import java.util.List;
import okhttp3.HttpUrl;
import com.RobinNotBad.BiliClient.util.Logu;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.atomic.AtomicBoolean;

import okhttp3.Call;
import okhttp3.OkHttpClient;
import okhttp3.Request;
import okhttp3.Response;

/**
 * One IJK instance owns one loopback endpoint. Like BiliClassic LocalStreamProxy,
 * expose the two fMP4 files as single-segment representations. Never put the
 * upstream signed URLs or cookies in the manifest or accept a client-supplied URL.
 */
public final class DashPlaybackProxy implements Closeable {
    private final ServerSocket server;
    private final AtomicBoolean videoConnected = new AtomicBoolean();
    private final AtomicBoolean audioConnected = new AtomicBoolean();
    private final String path = "/" + UUID.randomUUID() + "/";
    private final String base;
    private final List<HttpUrl> video, audio;
    private final long duration;
    private final boolean anonymous;
    private final boolean kuwo;
    private final ExecutorService workers = Executors.newFixedThreadPool(4);
    private final AtomicBoolean closing = new AtomicBoolean();
    private final Set<Peer> peers = Collections.newSetFromMap(new ConcurrentHashMap<>());
    private final OkHttpClient client = NetWorkUtil.setOkHttpSsl(new OkHttpClient.Builder())
            .followRedirects(false).followSslRedirects(false)
            .dns(new NetWorkUtil.Inet4Selector())
            .addInterceptor(new HttpTraceInterceptor(HttpTrace.TYPE_DASH))
            .build();

    public DashPlaybackProxy(String video, String audio, long duration) throws IOException {
        this(video, audio, duration, null, null);
    }

    public DashPlaybackProxy(String video, String audio, long duration,
                             List<String> videos, List<String> audios) throws IOException {
        this(video, audio, duration, videos, audios, false);
    }

    /** Retry only the already-selected single file, without carrying an account session. */
    public static DashPlaybackProxy singleFileStartupRetry(String url) throws IOException {
        return new DashPlaybackProxy(url, null, 0, null, null, true);
    }

    /** Signed short-video URLs are already authorized. Never forward the account's session. */
    public static DashPlaybackProxy shortMedia(String selected, List<String> alternatives) throws IOException {
        return new DashPlaybackProxy(selected, null, 0, alternatives, null, true);
    }

    /** Kuwo single-file stream: OkHttp handles TLS, sends kuwo Referer (never B-site Cookie/Referer). */
    public static DashPlaybackProxy kuwoSingleFile(String url) throws IOException {
        HttpUrl parsed = url == null ? null : HttpUrl.parse(url);
        if (parsed == null) throw new IOException("酷我流地址无效");
        if (!parsed.isHttps()) parsed = parsed.newBuilder().scheme("https").build();
        return new DashPlaybackProxy(parsed.toString(), null, 0, null, null, true, true);
    }

    // Keep redirect destinations inside the same trusted HTTPS media policy as other playback.
    // An explicit alternative selected from playurl is not permission for that host to pick new destinations.
    static HttpUrl trustedRedirect(HttpUrl origin, String location) {
        HttpUrl target = origin.resolve(location);
        return target != null && target.isHttps() && NetWorkUtil.isBilibiliHost(target.host())
                ? target : null;
    }

    /**
     * Kuwo redirects: HTTPS only, same parent domain (or kuwo.cn) as the resolved CDN URL,
     * no http downgrade, no cross-domain open redirect and no loopback/private targets.
     */
    static HttpUrl kuwoTrustedRedirect(HttpUrl origin, String location) {
        if (origin == null || location == null) return null;
        HttpUrl target = origin.resolve(location);
        if (target == null || !target.isHttps()) return null;
        if (target.port() != 443 && target.port() != origin.port()) return null;
        String host = target.host().toLowerCase(java.util.Locale.US);
        if (isLocalOrPrivateHost(host)) return null;
        if (host.equals("kuwo.cn") || host.endsWith(".kuwo.cn")) return target;
        String parent = parentDomainOf(origin.host());
        if (parent != null && (host.equals(parent) || host.endsWith("." + parent))) return target;
        return null;
    }

    private static String parentDomainOf(String rawHost) {
        if (rawHost == null || rawHost.indexOf(':') >= 0) return null;
        String h = rawHost.toLowerCase(java.util.Locale.US);
        String[] parts = h.split("\\.");
        if (parts.length < 2) return h;
        int n = parts.length;
        String lastTwo = parts[n - 2] + "." + parts[n - 1];
        if ((("com").equals(parts[n - 2]) || "net".equals(parts[n - 2]) || "org".equals(parts[n - 2]))
                && "cn".equals(parts[n - 1]) && n >= 3) {
            return parts[n - 3] + "." + lastTwo;
        }
        return lastTwo;
    }

    private static boolean isLocalOrPrivateHost(String host) {
        if (host == null || host.isEmpty() || "localhost".equals(host)) return true;
        if (host.indexOf(':') >= 0 || host.startsWith("127.") || host.startsWith("10.")
                || host.startsWith("192.168.") || host.startsWith("169.254.")
                || host.equals("0.0.0.0")) return true;
        if (host.startsWith("172.")) {
            int dot = host.indexOf('.', 3);
            if (dot > 3) {
                try {
                    int second = Integer.parseInt(host.substring(3, dot));
                    if (second >= 16 && second <= 31) return true;
                } catch (NumberFormatException ignored) {
                }
            }
        }
        return false;
    }

    java.util.Map<String, String> upstreamHeaders(HttpUrl origin) {
        if (kuwo) {
            java.util.Map<String, String> headers = new java.util.HashMap<>();
            headers.put("User-Agent", NetWorkUtil.USER_AGENT_WEB);
            headers.put("Referer", "https://www.kuwo.cn/");
            return headers;
        }
        return anonymous ? PlayerApi.anonymousMediaHeaders() : PlayerApi.mediaHeadersFor(origin.toString());
    }

    private DashPlaybackProxy(String video, String audio, long duration,
                              List<String> videos, List<String> audios, boolean anonymous) throws IOException {
        this(video, audio, duration, videos, audios, anonymous, false);
    }

    private DashPlaybackProxy(String video, String audio, long duration,
                              List<String> videos, List<String> audios, boolean anonymous,
                              boolean kuwo) throws IOException {
        this.video = candidates(video, videos);
        this.kuwo = kuwo;
        this.anonymous = anonymous;
        this.audio = audio == null ? null : candidates(audio, audios);
        this.duration = duration;
        server = new ServerSocket(0, 4, InetAddress.getByName("127.0.0.1"));
        base = "http://127.0.0.1:" + server.getLocalPort() + path;
        try {
            new Thread(this::accept, "ijk-dash").start();
        } catch (Throwable threadFailure) {
            //线程创建失败（如 pthread_create OOM）：构造抛出前关掉已绑定的监听端口，避免 FD 泄漏
            close();
            workers.shutdown(); // The accept thread never started; there are no peers or upstream calls.
            throw threadFailure;
        }
    }

    private static List<HttpUrl> candidates(String primary, List<String> backups) {
        List<HttpUrl> result = new ArrayList<>();
        List<String> urls = new ArrayList<>();
        urls.add(primary);
        if (backups != null) urls.addAll(backups);
        for (String raw : urls) {
            HttpUrl url = raw == null ? null : HttpUrl.parse(raw);
            if (url == null) continue;
            if (!url.isHttps() && NetWorkUtil.isBilibiliHost(url.host()))
                url = url.newBuilder().scheme("https").build();
            if (!result.contains(url)) result.add(url);
        }
        return result;
    }

    public String url() {
        return base + (audio == null ? "video.mp4" : "manifest.mpd");
    }

    // The listener is the only producer. Retain the synchronous OkHttp call until the
    // response body is closed: Dispatcher no longer tracks it after execute() returns.
    private final class Peer implements Runnable {
        final Socket socket;
        volatile Call upstream;

        Peer(Socket socket) { this.socket = socket; }

        @Override public void run() { serve(this); }
    }

    private void accept() {
        try {
            while (!closing.get()) {
                Socket socket = server.accept();
                if (closing.get() || peers.size() >= 8) {
                    socket.close();
                    continue;
                }
                Peer peer = new Peer(socket);
                peers.add(peer);
                workers.execute(peer);
            }
        } catch (IOException | java.util.concurrent.RejectedExecutionException stopped) {
            // close() normally wakes accept() with a SocketException.
        } finally {
            close();
            releaseOnListenerExit();
        }
    }

    private void serve(Peer request) {
        try (Socket peer = request.socket) {
            peer.setSoTimeout(5000);
            InputStream in = new BufferedInputStream(peer.getInputStream());
            OutputStream out = peer.getOutputStream();
            String line = readLine(in);
            if (!line.startsWith("GET " + path)) return;
            String resource = line.split(" ", 3)[1].substring(path.length());
            String range = null;
            for (int i = 0; i < 64; i++) {
                line = readLine(in);
                if (line.isEmpty()) break;
                if (line.regionMatches(true, 0, "Range:", 0, 6)) range = line.substring(6).trim();
            }
            if ("manifest.mpd".equals(resource) && audio != null) {
                byte[] bytes = manifest(base, duration).getBytes(StandardCharsets.UTF_8);
                write(out, "HTTP/1.1 200 OK\r\nContent-Type: application/dash+xml\r\nContent-Length: "
                        + bytes.length + "\r\nConnection: close\r\n\r\n");
                out.write(bytes);
            } else if ("video.mp4".equals(resource)) {
                forward(request, video, range, out);
            } else if ("audio.m4a".equals(resource) && audio != null) {
                forward(request, audio, range, out);
            }
        } catch (IOException ignored) {
            // IJK closes the old range request on seek or release.
        } finally {
            request.upstream = null;
            peers.remove(request);
            // A response racing shutdown may return its connection after the listener's eviction.
            if (closing.get()) client.connectionPool().evictAll();
        }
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

    // Retry only before emitting headers. A partially written range must never
    // be concatenated with a new response from another CDN.
    // 先确认首字节已进入 Okio 缓冲区，再向 IJK 提交响应头。空响应或首字节前断流仍可换 CDN。
    private static boolean hasMediaBytes(Response response) {
        if (response.body() == null) return false;
        try {
            return response.body().source().request(1);
        } catch (IOException unavailable) {
            return false;
        }
    }

    private Response open(Peer peer, List<HttpUrl> urls, String range) {
        long start = System.nanoTime();
        AtomicBoolean connected = urls == video ? videoConnected : audioConnected;
        String track = urls == video ? "video" : "audio";
        HttpTrace.Chain traceChain = HttpTrace.newChainIfEnabled();
        for (int i = 0; i < urls.size(); i++) {
            HttpUrl url = urls.get(i);
            for (int hop = 0; hop <= 3; hop++) {
                if (server.isClosed()) return null;
                Request.Builder request = new Request.Builder().url(url).header("Accept-Encoding", "identity");
                HttpTrace.tagRequest(request, traceChain, HttpTrace.TYPE_DASH);
                java.util.Map<String, String> headers = upstreamHeaders(url);
                for (java.util.Map.Entry<String, String> h : headers.entrySet())
                    request.header(h.getKey(), h.getValue());
                if (range != null && range.matches("bytes=[0-9]+-[0-9]*")) request.header("Range", range);
                Response response;
                try {
                    Call call = client.newCall(request.build());
                    // Publish before checking closing: shutdown will either see the call or
                    // this worker will see the close and never enter execute().
                    peer.upstream = call;
                    if (closing.get()) return null;
                    response = call.execute();
                } catch (IOException e) {
                    if (!server.isClosed()) Logu.w("ijk-proxy", track + " #" + i + " " + e.getClass().getSimpleName());
                    break;
                }
                if ((response.code() == 200 || response.code() == 206) && hasMediaBytes(response)) {
                    // 首次连接和备用地址命中，不记录签名 URL、请求头或每次 seek。
                    if (connected.compareAndSet(false, true) || i > 0) {
                        Logu.i("ijk-proxy", track + " #" + i + " HTTP " + response.code()
                                + " ms=" + (System.nanoTime() - start) / 1_000_000);
                    }
                    return response;
                }
                try {
                    Logu.w("ijk-proxy", track + " #" + i + " HTTP " + response.code());
                    String location = response.header("Location");
                    if (!response.isRedirect() || location == null) break;
                    HttpUrl next = kuwo ? kuwoTrustedRedirect(url, location)
                            : trustedRedirect(url, location);
                    if (next == null) break;
                    url = next;
                } finally {
                    response.close();
                }
            }
        }
        return null;
    }

    private void forward(Peer peer, List<HttpUrl> urls, String range, OutputStream out) throws IOException {
        try (Response response = open(peer, urls, range)) {
            if (response == null) {
                write(out, "HTTP/1.1 502 Bad Gateway\r\nConnection: close\r\n\r\n");
                return;
            }
            write(out, "HTTP/1.1 " + response.code() + " OK\r\nConnection: close\r\n");
            for (String name : new String[]{"Content-Type", "Content-Length", "Content-Range", "Accept-Ranges"}) {
                if (response.header(name) != null) write(out, name + ": " + response.header(name) + "\r\n");
            }
            write(out, "\r\n");
            InputStream body = response.body().byteStream();
            byte[] buffer = new byte[32768];
            int n;
            while ((n = body.read(buffer)) != -1) out.write(buffer, 0, n);
        }
    }

    private static void write(OutputStream out, String value) throws IOException {
        out.write(value.getBytes(StandardCharsets.US_ASCII));
    }

    static String manifest(String base, long duration) {
        return "<?xml version='1.0' encoding='UTF-8'?>"
                + "<MPD xmlns='urn:mpeg:dash:schema:mpd:2011' type='static' minBufferTime='PT1S'"
                + " profiles='urn:mpeg:dash:profile:isoff-on-demand:2011'"
                + (duration > 0 ? " mediaPresentationDuration='PT" + duration / 1000.0 + "S'" : "")
                + "><Period id='0'>" + track("video", base + "video.mp4")
                + track("audio", base + "audio.m4a") + "</Period></MPD>";
    }

    private static String track(String type, String url) {
        return "<AdaptationSet contentType='" + type + "' mimeType='" + type + "/mp4'>"
                + "<Representation id='" + type + "' bandwidth='1000000'><BaseURL>"
                + url + "</BaseURL></Representation></AdaptationSet>";
    }

    /** May run on the UI thread. Only wake the existing listener; never close TLS here. */
    @Override public void close() {
        if (!closing.compareAndSet(false, true)) return;
        try { server.close(); } catch (IOException ignored) {}
    }

    private void releaseOnListenerExit() {
        try {
            for (Peer peer : peers) {
                try { peer.socket.close(); } catch (IOException ignored) {}
                Call call = peer.upstream;
                if (call != null) call.cancel();
            }
        } finally {
            peers.clear(); // queued peers have no worker finally block
            try {
                client.connectionPool().evictAll();
            } finally {
                workers.shutdownNow();
            }
        }
    }
}
