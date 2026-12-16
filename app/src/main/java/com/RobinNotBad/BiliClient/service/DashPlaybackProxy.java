package com.RobinNotBad.BiliClient.service;

import com.RobinNotBad.BiliClient.api.PlayerApi;
import com.RobinNotBad.BiliClient.util.NetWorkUtil;
import com.RobinNotBad.BiliClient.util.PlaybackStartupDiagnostics;
import com.RobinNotBad.BiliClient.util.PlaybackStartupDiagnostics.Track;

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
    private final PlaybackStartupDiagnostics diagnostic;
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
            .dns(new NetWorkUtil.Inet4Selector()).build();

    public DashPlaybackProxy(String video, String audio, long duration) throws IOException {
        this(video, audio, duration, null, null);
    }

    public DashPlaybackProxy(String video, String audio, long duration,
                             List<String> videos, List<String> audios) throws IOException {
        this(video, audio, duration, videos, audios, null);
    }

    public DashPlaybackProxy(String video, String audio, long duration, List<String> videos,
                             List<String> audios, PlaybackStartupDiagnostics diagnostic) throws IOException {
        this.diagnostic = diagnostic;
        this.video = candidates(video, videos);
        this.audio = audio == null ? null : candidates(audio, audios);
        this.duration = duration;
        server = new ServerSocket(0, 4, InetAddress.getByName("127.0.0.1"));
        base = "http://127.0.0.1:" + server.getLocalPort() + path;
        new Thread(this::accept, "ijk-dash").start();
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
                forward(video, range, out, audio == null ? Track.FILE : Track.VIDEO);
            } else if ("audio.m4a".equals(resource) && audio != null) {
                forward(audio, range, out, Track.AUDIO);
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

    private Response open(List<HttpUrl> urls, String range, int req) {
        long start = System.nanoTime();
        AtomicBoolean connected = urls == video ? videoConnected : audioConnected;
        String track = urls == video ? "video" : "audio";
        for (int i = 0; i < urls.size(); i++) {
            HttpUrl url = urls.get(i);
            for (int hop = 0; hop <= 3; hop++) {
                if (server.isClosed()) return null;
                Request.Builder request = new Request.Builder().url(url).header("Accept-Encoding", "identity");
                for (java.util.Map.Entry<String, String> h : PlayerApi.mediaHeadersFor(url.toString()).entrySet())
                    request.header(h.getKey(), h.getValue());
                if (range != null && range.matches("bytes=[0-9]+-[0-9]*")) request.header("Range", range);
                Response response;
                long attempt = req != 0 ? diagnostic.elapsed() : 0;
                long headers;
                try {
                    response = client.newCall(request.build()).execute();
                    headers = req != 0 ? diagnostic.elapsed() - attempt : -1;
                } catch (IOException e) {
                    if (req != 0) diagnostic.response(req, i, hop, url.host(), -1, -1,
                            diagnostic.elapsed() - attempt, -1);
                    if (!server.isClosed()) Logu.w("ijk-proxy", track + " #" + i + " " + e.getClass().getSimpleName());
                    break;
                }
                boolean hasBytes = (response.code() == 200 || response.code() == 206) && hasMediaBytes(response);
                if (req != 0) diagnostic.response(req, i, hop, url.host(), response.code(), response.protocol().ordinal(),
                        headers, hasBytes ? diagnostic.elapsed() - attempt : -1);
                if (hasBytes) {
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

    private void forward(List<HttpUrl> urls, String range, OutputStream out, Track track) throws IOException {
        int req = diagnostic == null ? 0 : diagnostic.request(track, range, sockets.size());
        boolean eof = false;
        try (Response response = open(urls, range, req)) {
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
            while (true) {
                if (req == 0 || !diagnostic.active()) {
                    while ((n = body.read(buffer)) != -1) out.write(buffer, 0, n);
                    break;
                }
                long readStart = diagnostic.elapsed();
                n = body.read(buffer);
                if (n == -1) break;
                diagnostic.upstream(track, n, diagnostic.elapsed() - readStart);
                long writeStart = diagnostic.elapsed();
                out.write(buffer, 0, n);
                diagnostic.loopback(track, n, diagnostic.elapsed() - writeStart);
            }
            eof = true;
        } finally {
            if (req != 0) diagnostic.finish(req, eof);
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
        try { server.close(); } catch (IOException ignored) {}
        for (Socket socket : sockets) {
            try { socket.close(); } catch (IOException ignored) {}
        }
        client.dispatcher().cancelAll();
        workers.shutdownNow();
    }
}
