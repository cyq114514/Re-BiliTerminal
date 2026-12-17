package com.RobinNotBad.BiliClient.service;

import com.RobinNotBad.BiliClient.api.PlayerApi;
import com.RobinNotBad.BiliClient.util.NetWorkUtil;
import com.RobinNotBad.BiliClient.util.DashRedirectTrace;
import com.RobinNotBad.BiliClient.BuildConfig;

import android.os.SystemClock;
import java.net.InetSocketAddress;
import java.net.Proxy;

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
import okhttp3.Call;
import okhttp3.Connection;
import okhttp3.EventListener;
import okhttp3.Handshake;
import okhttp3.Protocol;
import java.util.concurrent.atomic.AtomicLong;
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
    private final VerifiedMediaRedirects redirects;
    private final ExecutorService workers = Executors.newFixedThreadPool(4);
    private final Set<Socket> sockets = Collections.newSetFromMap(new ConcurrentHashMap<>());
    private final OkHttpClient client;
    private final AtomicLong traceRequests = new AtomicLong();
    private volatile DashRedirectTrace trace;

    public void setRedirectLabTrace(DashRedirectTrace trace) {
        this.trace = trace;
    }

    private static final class Attempt {
        final DashRedirectTrace trace;
        final int track, route, hop;
        final long logicalId;
        Attempt(DashRedirectTrace trace, int track, long logicalId, int route, int hop) {
            this.trace = trace;
            this.track = track;
            this.logicalId = logicalId;
            this.route = route;
            this.hop = hop;
        }
        void note(int type, long x, long y, long z) {
            trace.event(type, track, logicalId, route, hop, x, y, z);
        }
    }

    private static EventListener eventListener(Call call) {
        Object tag = call.request().tag();
        if (!(tag instanceof Attempt)) return EventListener.NONE;
        Attempt attempt = (Attempt) tag;
        return new EventListener() {
            private long dnsAt, connectAt, tlsAt;
            private boolean connected;

            @Override public void dnsStart(Call c, String name) {
                dnsAt = SystemClock.elapsedRealtime();
            }
            @Override public void dnsEnd(Call c, String name, List<InetAddress> ignored) {
                attempt.note(DashRedirectTrace.DNS, SystemClock.elapsedRealtime() - dnsAt, 0, 0);
            }
            @Override public void connectStart(Call c, InetSocketAddress address, Proxy proxy) {
                connected = true;
                connectAt = SystemClock.elapsedRealtime();
            }
            @Override public void secureConnectStart(Call c) {
                tlsAt = SystemClock.elapsedRealtime();
                attempt.note(DashRedirectTrace.TCP, tlsAt - connectAt, 0, 0);
            }
            @Override public void secureConnectEnd(Call c, Handshake handshake) {
                attempt.note(DashRedirectTrace.TLS, SystemClock.elapsedRealtime() - tlsAt, 0, 0);
            }
            @Override public void connectEnd(Call c, InetSocketAddress address, Proxy proxy, Protocol protocol) {
                if (tlsAt == 0) attempt.note(DashRedirectTrace.TCP, SystemClock.elapsedRealtime() - connectAt, 0, 0);
            }
            @Override public void connectionAcquired(Call c, Connection conn) {
                attempt.note(DashRedirectTrace.CONNECTION,
                        System.identityHashCode(conn), connected ? 0 : 1, 0);
            }
        };
    }

    public DashPlaybackProxy(String video, String audio, long duration) throws IOException {
        this(video, audio, duration, null, null);
    }

    public DashPlaybackProxy(String video, String audio, long duration,
                             List<String> videos, List<String> audios) throws IOException {
        this(video, audio, duration, videos, audios, false);
    }

    /** Opt-in lab experiment only. Keep existing callers on the baseline. */
    public DashPlaybackProxy(String video, String audio, long duration,
                             List<String> videos, List<String> audios,
                             boolean reuseVerifiedRedirects) throws IOException {
        OkHttpClient.Builder builder = NetWorkUtil.setOkHttpSsl(new OkHttpClient.Builder())
                .followRedirects(false).followSslRedirects(false)
                .dns(new NetWorkUtil.Inet4Selector());
        if (BuildConfig.DASH_REDIRECT_LAB) builder.eventListenerFactory(DashPlaybackProxy::eventListener);
        this.client = builder.build();
        this.redirects = reuseVerifiedRedirects ? new VerifiedMediaRedirects() : null;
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

    private static long rangeStart(String range) {
        if (range == null || !range.startsWith("bytes=")) return -1;
        try { return Long.parseLong(range.substring(6, range.indexOf('-', 6))); }
        catch (RuntimeException invalid) { return -1; }
    }
    private static void noteResponse(Response response, int event, long x, long y, long z) {
        Object tag = response.request().tag();
        if (tag instanceof Attempt) ((Attempt) tag).note(event, x, y, z);
    }

    private Response requestMedia(HttpUrl url, String range, int track, long logicalId, int route, int hop)
            throws IOException {
        Request.Builder request = new Request.Builder().url(url).header("Accept-Encoding", "identity");
        for (java.util.Map.Entry<String, String> h : PlayerApi.mediaHeadersFor(url.toString()).entrySet())
            request.header(h.getKey(), h.getValue());
        if (range != null && range.matches("bytes=[0-9]+-[0-9]*")) request.header("Range", range);
        DashRedirectTrace currentTrace = trace;
        Attempt attempt = currentTrace == null ? null : new Attempt(currentTrace, track, logicalId, route, hop);
        if (attempt != null) {
            request.tag(attempt);
            // Classify the host only. No host names, signed URLs, headers, IPs or exception strings.
            attempt.note(DashRedirectTrace.GET, rangeStart(range), url.port(),
                    NetWorkUtil.isBilibiliHost(url.host()) ? 1 : 0);
        }
        try {
            Response response = client.newCall(request.build()).execute();
            if (attempt != null) attempt.note(DashRedirectTrace.HEADERS, response.code(), 0, 0);
            return response;
        } catch (IOException failed) {
            if (attempt != null) attempt.note(DashRedirectTrace.FAILURE, 1, 0, 0);
            throw failed;
        }
    }

    private Response cachedRange(boolean video, HttpUrl original, String range, long logicalId, int route) {
        VerifiedMediaRedirects.Entry entry = redirects.lookup(video, original, range,
                System.nanoTime(), System.currentTimeMillis());
        if (entry == null) return null;
        Response response = null;
        boolean keep = false;
        try {
            response = requestMedia(entry.target, range, video ? 0 : 1, logicalId, route, -1);
            // Do not follow changed redirects on the shortcut. Let the original URL
            // reauthorize and choose the next hop; never append a partial response.
            if (!entry.matches(range, response) || !hasMediaBytes(response)) {
                noteResponse(response, DashRedirectTrace.CACHE_DECISION, 0, 0, 0);
                return null;
            }
            noteResponse(response, DashRedirectTrace.CACHE_DECISION, 1, 0, 0);
            noteResponse(response, DashRedirectTrace.FIRST_BODY, 0, 0, 0);
            keep = true;
            return response;
        } catch (IOException unavailable) {
            return null;
        } finally {
            if (!keep) {
                redirects.drop(video, original, entry);
                if (response != null) response.close();
            }
        }
    }

    private Response open(List<HttpUrl> urls, String range) {
        long start = System.nanoTime();
        AtomicBoolean connected = urls == video ? videoConnected : audioConnected;
        String track = urls == video ? "video" : "audio";
        long logicalId = trace != null ? traceRequests.incrementAndGet() : 0;
        for (int i = 0; i < urls.size(); i++) {
            HttpUrl original = urls.get(i), url = original;
            if (redirects != null && !server.isClosed()) {
                Response hit = cachedRange(urls == video, original, range, logicalId, i);
                if (hit != null) return hit;
            }
            for (int hop = 0; hop <= 3; hop++) {
                if (server.isClosed()) return null;
                Response response;
                try {
                    response = requestMedia(url, range, urls == video ? 0 : 1, logicalId, i, hop);
                } catch (IOException e) {
                    if (!server.isClosed()) Logu.w("ijk-proxy", track + " #" + i + " " + e.getClass().getSimpleName());
                    break;
                }
                if ((response.code() == 200 || response.code() == 206) && hasMediaBytes(response)) {
                    noteResponse(response, DashRedirectTrace.FIRST_BODY, 0, 0, 0);
                    // 首次连接和备用地址命中，不记录签名 URL、请求头或每次 seek。
                    if (connected.compareAndSet(false, true) || i > 0) {
                        Logu.i("ijk-proxy", track + " #" + i + " HTTP " + response.code()
                                + " ms=" + (System.nanoTime() - start) / 1_000_000);
                    }
                    if (redirects != null && hop > 0 && !server.isClosed()) {
                        redirects.learn(urls == video, original, url, range, response,
                                System.nanoTime(), System.currentTimeMillis());
                    }
                    return response;
                }
                try {
                    Logu.w("ijk-proxy", track + " #" + i + " HTTP " + response.code());
                    String location = response.header("Location");
                    if (!response.isRedirect() || location == null) break;
                    HttpUrl next = url.resolve(location);
                    boolean accepted = next != null && next.isHttps() && NetWorkUtil.isBilibiliHost(next.host());
                    noteResponse(response, DashRedirectTrace.REDIRECT_DECISION, accepted ? 1 : 0,
                            accepted && next.host().equals(url.host()) ? 1 : 0, 0);
                    if (!accepted) break;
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
            long read = 0, written = 0;
            boolean complete = false;
            try {
                while ((n = body.read(buffer)) != -1) {
                    read += n;
                    out.write(buffer, 0, n);
                    written += n;
                }
                complete = true;
            } finally {
                noteResponse(response, DashRedirectTrace.TRANSFER, read, written, complete ? 1 : 0);
                DashRedirectTrace current = trace;
                if (current != null) current.checkpoint(false);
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

    /**
     * At most eight media URLs per track per player. Never serialized/logged. A
     * lease is learned only during a real request, not by a probe. Monotonic
     * expiry is not extended by lookups. Known CDN wall-clock deadlines may
     * shorten the lease. Re-evaluate request headers on every actual call.
     */
    static final class VerifiedMediaRedirects {
        static final long TTL_NANOS = 30_000_000_000L;
        private boolean closed;
        private final java.util.LinkedHashMap<HttpUrl, Entry> v = new java.util.LinkedHashMap<>();
        private final java.util.LinkedHashMap<HttpUrl, Entry> a = new java.util.LinkedHashMap<>();
        private static final java.util.regex.Pattern RANGE =
                java.util.regex.Pattern.compile("bytes=([0-9]+)-([0-9]*)");
        private static final java.util.regex.Pattern EXTENT =
                java.util.regex.Pattern.compile("bytes ([0-9]+)-([0-9]+)/([0-9]+)");
        private static boolean permitted(HttpUrl u) {
            return u != null && u.isHttps() && u.username().isEmpty() && u.password().isEmpty()
                    && NetWorkUtil.isBilibiliHost(u.host());
        }
        private static long deadline(HttpUrl u) {
            long limit = Long.MAX_VALUE;
            for (String k : new String[]{"deadline", "expires"}) {
                for (String s : u.queryParameterValues(k)) {
                    // These fields, when present, must be unambiguous Unix seconds.
                    if (s == null || !s.matches("[0-9]{9,11}")) return 0L;
                    limit = Math.min(limit, Long.parseLong(s) * 1000L);
                }
            }
            return limit;
        }
        private static boolean strong(String etag) {
            if (etag == null || etag.length() <= 2 || etag.charAt(0) != '"'
                    || etag.charAt(etag.length() - 1) != '"') return false;
            for (int i = 1; i < etag.length() - 1; i++) {
                char c = etag.charAt(i);
                if (c < 0x21 || c == '"' || c > 0x7e) return false;
            }
            return true;
        }
        private static long extent(String range, Response r) {
            if (range == null || r == null || r.code() != 206 || r.body() == null
                    || r.headers("Content-Range").size() != 1 || r.headers("Content-Length").size() != 1
                    || r.headers("ETag").size() != 1 || !strong(r.header("ETag"))
                    || r.headers("Content-Encoding").size() > 1
                    || !"identity".equalsIgnoreCase(r.header("Content-Encoding", "identity"))
                    || r.header("Content-Type", "").toLowerCase(java.util.Locale.US).startsWith("multipart/")) return -1;
            java.util.regex.Matcher req = RANGE.matcher(range), got = EXTENT.matcher(r.header("Content-Range"));
            if (!req.matches() || !got.matches()) return -1;
            try {
                long first = Long.parseLong(req.group(1)), start = Long.parseLong(got.group(1));
                long end = Long.parseLong(got.group(2)), total = Long.parseLong(got.group(3));
                if (first != start || end < start || end >= total) return -1;
                long last = req.group(2).isEmpty() ? total - 1 : Math.min(Long.parseLong(req.group(2)), total - 1);
                return end == last && r.body().contentLength() == end - start + 1
                        && Long.parseLong(r.header("Content-Length")) == end - start + 1 ? total : -1;
            } catch (NumberFormatException malformed) {
                return -1;
            }
        }
        static final class Entry {
            final HttpUrl target;
            final String etag;
            final long total, bornNs, expiresMs;
            Entry(HttpUrl target, String etag, long total, long bornNs, long expiresMs) {
                this.target = target; this.etag = etag; this.total = total;
                this.bornNs = bornNs; this.expiresMs = expiresMs;
            }
            boolean matches(String range, Response r) {
                return total == extent(range, r) && etag.equals(r.header("ETag"));
            }
        }
        synchronized void learn(boolean video, HttpUrl original, HttpUrl target, String range,
                                Response r, long nowNs, long wallMs) {
            if (closed || !permitted(original) || !permitted(target) || original.equals(target)) return;
            long size = extent(range, r);
            if (size <= 0) return;
            long expires = Math.min(deadline(original), deadline(target));
            if (expires - 2000L <= wallMs) return;
            java.util.LinkedHashMap<HttpUrl, Entry> map = video ? v : a;
            if (!map.containsKey(original) && map.size() >= 8) map.remove(map.keySet().iterator().next());
            map.put(original, new Entry(target, r.header("ETag"), size, nowNs, expires));
        }
        synchronized Entry lookup(boolean video, HttpUrl original, String range, long nowNs, long wallMs) {
            if (closed || range == null || !RANGE.matcher(range).matches()) return null;
            java.util.LinkedHashMap<HttpUrl, Entry> map = video ? v : a;
            Entry e = map.get(original);
            if (e != null && (nowNs - e.bornNs >= TTL_NANOS || e.expiresMs - 2000L <= wallMs)) {
                map.remove(original);
                return null;
            }
            return e;
        }
        synchronized void drop(boolean video, HttpUrl original, Entry expected) {
            java.util.LinkedHashMap<HttpUrl, Entry> map = video ? v : a;
            if (map.get(original) == expected) map.remove(original);
        }
        synchronized void clear() { closed = true; v.clear(); a.clear(); }
    }

    @Override public void close() {
        try { server.close(); } catch (IOException ignored) {}
        for (Socket socket : sockets) {
            try { socket.close(); } catch (IOException ignored) {}
        }
        if (redirects != null) redirects.clear();
        client.dispatcher().cancelAll();
        workers.shutdownNow();
    }
}
