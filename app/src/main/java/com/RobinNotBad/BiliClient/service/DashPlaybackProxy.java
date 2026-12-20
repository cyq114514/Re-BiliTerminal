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
    private final ExecutorService workers = Executors.newFixedThreadPool(4);
    private final Set<Socket> sockets = Collections.newSetFromMap(new ConcurrentHashMap<>());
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
        this.video = candidates(video, videos);
        this.audio = audio == null ? null : candidates(audio, audios);
        this.duration = duration;
        server = new ServerSocket(0, 4, InetAddress.getByName("127.0.0.1"));
        base = "http://127.0.0.1:" + server.getLocalPort() + path;
        try {
            new Thread(this::accept, "ijk-dash").start();
        } catch (Throwable threadFailure) {
            //线程创建失败（如 pthread_create OOM）：构造抛出前关掉已绑定的监听端口，避免 FD 泄漏
            close();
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

    private void accept() {
        try {
            while (!server.isClosed()) {
                Socket socket = server.accept();
                if (sockets.size() >= 8) {
                    socket.close();
                    continue;
                }
                sockets.add(socket);
                if (server.isClosed()) {
                    socket.close();
                    break;
                }
                workers.execute(() -> serve(socket));
            }
        } catch (IOException | java.util.concurrent.RejectedExecutionException stopped) {
            close();
        }
    }

    private void serve(Socket socket) {
        try (Socket peer = socket) {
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
                forward(video, range, out);
            } else if ("audio.m4a".equals(resource) && audio != null) {
                forward(audio, range, out);
            }
        } catch (IOException ignored) {
            // IJK closes the old range request on seek or release.
        } finally {
            sockets.remove(socket);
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

    private Response open(List<HttpUrl> urls, String range) {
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
                for (java.util.Map.Entry<String, String> h : PlayerApi.mediaHeadersFor(url.toString()).entrySet())
                    request.header(h.getKey(), h.getValue());
                if (range != null && range.matches("bytes=[0-9]+-[0-9]*")) request.header("Range", range);
                Response response;
                try {
                    response = client.newCall(request.build()).execute();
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
                    HttpUrl next = url.resolve(location);
                    if (next == null || !next.isHttps() || !NetWorkUtil.isBilibiliHost(next.host())) break;
                    url = next;
                } finally {
                    response.close();
                }
            }
        }
        return null;
    }

    private void forward(List<HttpUrl> urls, String range, OutputStream out) throws IOException {
        try (Response response = open(urls, range)) {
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

    @Override public void close() {
        //本地回环监听端口与已接入 socket 必须同步关闭：防止退出后端口/FD 滞留，也防止
        //accept 线程继续接受新连接。它们是 127.0.0.1 的普通 socket，close 不写数据，
        //不触发 StrictMode 的主线程网络检测（崩溃栈指向的是上游 HTTPS 的 ConscryptEngineSocket）。
        try { server.close(); } catch (IOException ignored) {}
        for (Socket socket : sockets) {
            try { socket.close(); } catch (IOException ignored) {}
        }
        workers.shutdownNow();
        //上游 OkHttp 的 cancelAll/evictAll 会同步关闭 keep-alive 的 HTTPS 连接，
        //Conscrypt 在 close 时写 TLS close_notify 属于网络 I/O；若在主线程执行会触发
        //NetworkOnMainThreadException（播放器退出 retirePlayer 时实测崩溃）。
        //因此把网络清理放到独立后台线程；用 latch 有限等待其完成，保证 close() 返回时
        //连接池已释放（会话级 FD/连接不滞留）。等待本身不是网络 I/O，主线程执行安全。
        final java.util.concurrent.CountDownLatch cleaned =
                new java.util.concurrent.CountDownLatch(1);
        Thread cleaner = new Thread(() -> {
            try {
                try { client.dispatcher().cancelAll(); } catch (Throwable ignored) {}
                //本会话独占的 OkHttpClient：不驱逐连接池的话，空闲的上游连接（默认最多 5 条、
                //keep-alive 5 分钟）会随连接池一起滞留到超时；连续切源/切清晰度会短时累积 socket/FD。
                //注意不要触碰 dispatcher.executorService()：同步 execute 不建线程池，惰性 getter 反而会新建。
                try { client.connectionPool().evictAll(); } catch (Throwable ignored) {}
            } finally {
                cleaned.countDown();
            }
        }, "ijk-dash-close");
        cleaner.setDaemon(true);
        cleaner.start();
        try {
            //正常毫秒级完成；1s 超时兜底，避免网络栈异常卡住退出流程。
            cleaned.await(1, java.util.concurrent.TimeUnit.SECONDS);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }
    }
}
