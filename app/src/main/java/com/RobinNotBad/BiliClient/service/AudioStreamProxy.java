package com.RobinNotBad.BiliClient.service;

import com.RobinNotBad.BiliClient.api.PlayerApi;
import com.RobinNotBad.BiliClient.util.HttpTrace;
import com.RobinNotBad.BiliClient.util.HttpTraceInterceptor;
import com.RobinNotBad.BiliClient.util.Logu;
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
import java.util.Locale;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;

import okhttp3.Call;
import okhttp3.HttpUrl;
import okhttp3.OkHttpClient;
import okhttp3.Request;
import okhttp3.Response;

/**
 * 单条远程媒体 URL 的本机回环 HTTP 中继（音频 au 流专用）。
 *
 * <p>为什么需要它：打包的 IJK 内核使用 wolfSSL 做 HTTPS 握手，在 OPPO Watch 等设备上访问部分
 * 音频 CDN（如 upos-sz-mirrorcos.bilivideo.com）会直接报
 * {@code WolfSSL operation failed (error -232)} → IJK onError(-10000, 0)，
 * 换 CDN 候选也未必有可用证书链。视频的 DASH/单文件已有各自的回环代理，音频之前没有。
 *
 * <p>这里用项目统一的 OkHttp（系统 TLS + 媒体请求头）回源，在 127.0.0.1 上暴露普通 HTTP
 * 地址给 IJK 播放：支持 Range 透传（ijk 拖动进度条用）、Content-Range/Length 回传。
 * 签名 URL 与 Cookie 不进入本地地址（只在本进程内存里），随机路径防止被其他应用探测。
 * 生命周期与单个 IJK 实例绑定：换候选/换歌/退出时调用 {@link #close()}。
 */
public final class AudioStreamProxy implements Closeable {

    private final ServerSocket server;
    private final HttpUrl url;
    private final String path = "/" + UUID.randomUUID() + "/audio.m4a";
    private final String base;
    private final ExecutorService workers = Executors.newFixedThreadPool(4);
    private final AtomicBoolean closing = new AtomicBoolean();
    private final Set<Socket> sockets = Collections.newSetFromMap(new ConcurrentHashMap<>());
    private final Set<Call> calls = Collections.newSetFromMap(new ConcurrentHashMap<>());
    private final OkHttpClient client = NetWorkUtil.setOkHttpSsl(new OkHttpClient.Builder())
            .followRedirects(true)
            .followSslRedirects(true)
            .retryOnConnectionFailure(true)
            .dns(new NetWorkUtil.Inet4Selector())
            .connectTimeout(8, TimeUnit.SECONDS)
            .readTimeout(20, TimeUnit.SECONDS)
            .addInterceptor(new HttpTraceInterceptor(HttpTrace.TYPE_CDN))
            .build();

    public AudioStreamProxy(String remoteUrl) throws IOException {
        HttpUrl parsed = remoteUrl == null ? null : HttpUrl.parse(remoteUrl);
        if (parsed == null) throw new IOException("无效音频地址");
        if (!parsed.isHttps() && NetWorkUtil.isBilibiliHost(parsed.host())) {
            parsed = parsed.newBuilder().scheme("https").build();
        }
        url = parsed;
        ServerSocket socket = new ServerSocket(0, 4, InetAddress.getByName("127.0.0.1"));
        server = socket;
        base = "http://127.0.0.1:" + socket.getLocalPort() + path;
        try {
            Thread acceptor = new Thread(this::accept, "audio-stream-proxy");
            acceptor.setDaemon(true);
            acceptor.start();
        } catch (Throwable failure) {
            try {
                socket.close();
            } catch (IOException ignored) {
            }
            workers.shutdownNow();
            throw new IOException("音频代理线程创建失败", failure);
        }
    }

    /** 给 IJK 的本机播放地址（无签名、无 Cookie） */
    public String url() {
        return base;
    }

    private void accept() {
        try {
            while (!closing.get()) {
                Socket socket = server.accept();
                if (closing.get()) {
                    closeQuietly(socket);
                    break;
                }
                sockets.add(socket);
                try {
                    workers.execute(() -> serve(socket));
                } catch (RuntimeException rejected) {
                    sockets.remove(socket);
                    closeQuietly(socket);
                }
            }
        } catch (IOException stopped) {
            // close() 会关闭 server，唤醒 accept
        }
    }

    private void serve(Socket socket) {
        try (Socket peer = socket) {
            peer.setSoTimeout(8000);
            InputStream in = new BufferedInputStream(peer.getInputStream());
            OutputStream out = peer.getOutputStream();
            String requestLine = readLine(in);
            if (requestLine == null || !requestLine.startsWith("GET ")) {
                writeError(out, "400 Bad Request");
                return;
            }
            String[] parts = requestLine.split(" ");
            if (parts.length < 2 || !path.equals(parts[1])) {
                writeError(out, "404 Not Found");
                return;
            }
            String range = null;
            for (int i = 0; i < 64; i++) {
                String line = readLine(in);
                if (line == null || line.isEmpty()) break;
                if (line.regionMatches(true, 0, "Range:", 0, 6)) {
                    range = line.substring(6).trim();
                }
            }
            Request.Builder builder = new Request.Builder()
                    .url(url)
                    .header("Accept-Encoding", "identity");
            for (java.util.Map.Entry<String, String> header
                    : PlayerApi.mediaHeadersFor(url.toString()).entrySet()) {
                builder.header(header.getKey(), header.getValue());
            }
            if (range != null && range.matches("bytes=[0-9]+-[0-9]*")) {
                builder.header("Range", range);
            }
            Call call = client.newCall(builder.build());
            calls.add(call);
            try (Response response = call.execute()) {
                if (closing.get()) return;
                if (response.code() != 200 && response.code() != 206) {
                    Logu.w("audio-proxy", "upstream HTTP " + response.code());
                    writeError(out, "502 Bad Gateway");
                    return;
                }
                StringBuilder head = new StringBuilder();
                head.append("HTTP/1.1 ").append(response.code()).append(' ')
                        .append(response.code() == 206 ? "Partial Content" : "OK")
                        .append("\r\nConnection: close\r\n");
                String type = response.header("Content-Type");
                head.append("Content-Type: ").append(type == null || type.isEmpty() ? "audio/mp4" : type)
                        .append("\r\n");
                for (String name : new String[]{"Content-Length", "Content-Range", "Accept-Ranges"}) {
                    String value = response.header(name);
                    if (value != null) head.append(name).append(": ").append(value).append("\r\n");
                }
                head.append("\r\n");
                out.write(head.toString().getBytes(StandardCharsets.US_ASCII));
                if (response.body() != null) {
                    InputStream body = response.body().byteStream();
                    byte[] buffer = new byte[32768];
                    int count;
                    while (!closing.get() && (count = body.read(buffer)) != -1) {
                        out.write(buffer, 0, count);
                    }
                    out.flush();
                }
            } catch (IOException ignored) {
                // IJK 在 seek / release 时会主动断开旧连接
            } finally {
                calls.remove(call);
            }
        } catch (IOException ignored) {
        } finally {
            sockets.remove(socket);
            closeQuietly(socket);
        }
    }

    private static String readLine(InputStream in) throws IOException {
        StringBuilder line = new StringBuilder();
        while (line.length() < 4096) {
            int c = in.read();
            if (c == -1) return line.length() == 0 ? null : line.toString();
            if (c == '\n') return line.toString().replace("\r", "");
            line.append((char) c);
        }
        throw new IOException("HTTP header too long");
    }

    private static void writeError(OutputStream out, String status) throws IOException {
        out.write(("HTTP/1.1 " + status + "\r\nConnection: close\r\nContent-Length: 0\r\n\r\n")
                .getBytes(StandardCharsets.US_ASCII));
    }

    private static void closeQuietly(Socket socket) {
        if (socket == null) return;
        try {
            socket.close();
        } catch (IOException ignored) {
        }
    }

    @Override
    public void close() {
        if (!closing.compareAndSet(false, true)) return;
        try {
            server.close();
        } catch (IOException ignored) {
        }
        for (Call call : calls) {
            try {
                call.cancel();
            } catch (Throwable ignored) {
            }
        }
        calls.clear();
        for (Socket socket : sockets) closeQuietly(socket);
        sockets.clear();
        workers.shutdownNow();
    }
}
