package com.RobinNotBad.BiliClient.service;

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
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

import okhttp3.OkHttpClient;
import okhttp3.Response;

/**
 * One IJK instance owns one loopback endpoint. Like BiliClassic LocalStreamProxy,
 * expose the two fMP4 files as single-segment representations. Never put the
 * upstream signed URLs or cookies in the manifest or accept a client-supplied URL.
 */
public final class DashPlaybackProxy implements Closeable {
    private final ServerSocket server;
    private final DashResumeTransport transport;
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
        this.video = candidates(video, videos);
        this.audio = audio == null ? null : candidates(audio, audios);
        this.duration = duration;
        transport = new DashResumeTransport(client, this.video, this.audio, duration);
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

    public interface ResumeTrace { void event(String line); }

    public void setResumeTrace(ResumeTrace trace) {
        transport.trace = trace;
    }

    public void armStartupResume(long targetMs) {
        transport.arm(targetMs);
    }

    public void disarmStartupResume() {
        transport.disarm();
    }

    // All fallback and validation happen before these headers. Never splice CDN responses.
    private void forward(List<HttpUrl> urls, String range, OutputStream out) throws IOException {
        try (DashResumeTransport.Transfer transfer = transport.open(urls, range)) {
            if (transfer == null) {
                write(out, "HTTP/1.1 502 Bad Gateway\r\nConnection: close\r\n\r\n");
                return;
            }
            Response response = transfer.response;
            write(out, "HTTP/1.1 " + response.code() + " OK\r\nConnection: close\r\n");
            for (String name : new String[]{"Content-Type", "Content-Length", "Content-Range", "Accept-Ranges"}) {
                if (response.header(name) != null) write(out, name + ": " + response.header(name) + "\r\n");
            }
            write(out, "\r\n");
            InputStream body = response.body().byteStream();
            byte[] buffer = new byte[32768];
            int n;
            while ((n = body.read(buffer)) != -1) {
                if (transfer.hint != null) transfer.hint.feed(buffer, n);
                out.write(buffer, 0, n);
            }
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
        transport.close();
        workers.shutdownNow();
    }
}
