package com.RobinNotBad.BiliClient.source.play;

import com.RobinNotBad.BiliClient.util.Logu;
import com.RobinNotBad.BiliClient.util.NetWorkUtil;

import java.io.BufferedInputStream;
import java.io.ByteArrayOutputStream;
import java.io.Closeable;
import java.io.EOFException;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.InetAddress;
import java.net.ServerSocket;
import java.net.Socket;
import java.nio.charset.StandardCharsets;
import java.security.SecureRandom;
import java.util.HashMap;
import java.util.HashSet;
import java.util.Iterator;
import java.util.LinkedHashMap;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.RejectedExecutionException;
import java.util.concurrent.SynchronousQueue;
import java.util.concurrent.ThreadPoolExecutor;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;
import okhttp3.Call;
import okhttp3.ConnectionPool;
import okhttp3.CookieJar;
import okhttp3.HttpUrl;
import okhttp3.OkHttpClient;
import okhttp3.Request;
import okhttp3.Response;
import okhttp3.ResponseBody;

/** Live-only, bounded replay of the same failed HTTPS route through verified Android TLS. */
public final class LiveHttpsRelay implements Closeable {
    private static final AtomicBoolean ACTIVE = new AtomicBoolean();
    private static final AtomicInteger WORKER_ID = new AtomicInteger();
    private static final String TAG = "live-java";
    private static final int MAX_PLAYLIST = 256 * 1024, MAX_REFERENCES = 96, MAX_ROUTES = 160;
    private static final int MAX_URL = 4096, MAX_REDIRECTS = 3, MAX_DEPTH = 3;
    private static final int MEDIA_MAX = 16 * 1024 * 1024;

    interface HostPolicy { boolean allowed(HttpUrl url); }
    static final HostPolicy PRODUCTION = url -> url.port() == 443 && NetWorkUtil.isBilibiliHost(url.host());
    private enum Kind {
        FLV, PLAYLIST, TS, FMP4, MAP
    }
    static final class Denied extends IOException {
        final int status;
        Denied(int status) { super("live route rejected"); this.status = status; }
    }
    private static final class Route {
        final HttpUrl upstream;
        final Kind kind;
        final int depth;
        final String path;
        Route(HttpUrl url, Kind k, int depth, String path) {
            this.upstream = url; this.kind = k; this.depth = depth; this.path = path;
        }
    }
    private static final class RequestLine {
        final String path, range;
        RequestLine(String p, String r) { path = p; range = r; }
    }

    private final ServerSocket listener;
    private final ThreadPoolExecutor workers;
    private final OkHttpClient client;
    private final ConnectionPool upstreamPool = new ConnectionPool(2, 30L, TimeUnit.SECONDS);
    private final HostPolicy policy;
    private final AtomicBoolean closing = new AtomicBoolean();
    private final AtomicBoolean resourcesClosed = new AtomicBoolean();
    private final AtomicInteger evidence = new AtomicInteger();
    private final Set<Socket> peers = new HashSet<>();
    private final Set<Call> calls = new HashSet<>();
    private final LinkedHashMap<String, Route> byPath = new LinkedHashMap<>(24, 0.75f, true);
    private final Map<String, Route> byTarget = new HashMap<>();
    private final Route root;
    private final String local, capability;
    private final AtomicInteger serial = new AtomicInteger();

    public static boolean supports(String original) {
        HttpUrl exact = parse(original);
        return approved(exact, PRODUCTION) && type(exact) != null;
    }

    public static LiveHttpsRelay start(String original) throws IOException {
        HttpUrl initial = parse(original);
        if (!approved(initial, PRODUCTION) || type(initial) == null) throw new Denied(403);
        // No account interceptors, automatic redirects, cookie persistence, or fallback TLS.
        OkHttpClient verified = NetWorkUtil.setOkHttpSsl(new OkHttpClient.Builder()).build();
        return start(initial, verified, PRODUCTION);
    }

    static synchronized LiveHttpsRelay start(HttpUrl initial, OkHttpClient base, HostPolicy policy) throws IOException {
        if (!approved(initial, policy) || type(initial) == null) throw new Denied(403);
        if (!ACTIVE.compareAndSet(false, true)) throw new Denied(503);
        try {
            return new LiveHttpsRelay(initial, base, policy);
        } catch (IOException | RuntimeException | OutOfMemoryError e) {
            ACTIVE.set(false);
            if (e instanceof IOException) throw (IOException) e;
            throw new Denied(503);
        }
    }

    private LiveHttpsRelay(HttpUrl initial, OkHttpClient base, HostPolicy policy) throws IOException {
        this.policy = policy;
        this.client = base.newBuilder().connectionPool(upstreamPool).cookieJar(CookieJar.NO_COOKIES).authenticator(okhttp3.Authenticator.NONE)
                .proxyAuthenticator(okhttp3.Authenticator.NONE)
                .followRedirects(false).followSslRedirects(false).retryOnConnectionFailure(false)
                .connectTimeout(6000, TimeUnit.MILLISECONDS).readTimeout(12000, TimeUnit.MILLISECONDS)
                .callTimeout(0, TimeUnit.MILLISECONDS).build();
        this.capability = capability();
        Kind k = type(initial);
        this.root = new Route(initial, k, 0, "/" + capability + (k == Kind.FLV ? "/live.flv" : "/index.m3u8"));
        this.workers = new ThreadPoolExecutor(0, 2, 10L, TimeUnit.SECONDS, new SynchronousQueue<>(), runnable -> {
            Thread thread = new Thread(runnable, "live-java-body-" + WORKER_ID.incrementAndGet());
            thread.setDaemon(true);
            return thread;
        }) {
            @Override protected void terminated() {
                // A canceled call may return its connection after close()'s first eviction.
                // Repeat after the last worker, then permit a replacement session.
                try { upstreamPool.evictAll(); }
                finally { ACTIVE.set(false); }
            }
        };
        this.listener = new ServerSocket(0, 4, InetAddress.getByName("127.0.0.1"));
        this.local = "http://127.0.0.1:" + listener.getLocalPort();
        try {
            Thread accept = new Thread(this::accept, "live-java-listener");
            accept.setDaemon(true);
            accept.start();
        } catch (RuntimeException | OutOfMemoryError insufficientThreads) {
            close();
            throw new Denied(503);
        }
    }

    public String url() { return local + root.path; }

    private static HttpUrl parse(String original) {
        return original == null || original.length() > MAX_URL ? null : HttpUrl.parse(original);
    }

    static boolean approved(HttpUrl url, HostPolicy policy) {
        return url != null && url.isHttps() && url.encodedUsername().isEmpty() && url.encodedPassword().isEmpty()
                && url.encodedFragment() == null && url.toString().length() <= MAX_URL && policy.allowed(url);
    }

    static boolean sameOrigin(HttpUrl a, HttpUrl b) {
        return a.scheme().equals(b.scheme()) && a.host().equals(b.host()) && a.port() == b.port();
    }

    private static Kind type(HttpUrl url) {
        String p = url.encodedPath().toLowerCase(Locale.US);
        return p.endsWith(".m3u8") ? Kind.PLAYLIST : p.endsWith(".flv") ? Kind.FLV : null;
    }

    private static String capability() {
        byte[] bytes = new byte[16];
        new SecureRandom().nextBytes(bytes);
        char[] hex = new char[32];
        String alphabet = "0123456789abcdef";
        for (int i = 0; i < bytes.length; ++i) {
            hex[2 * i] = alphabet.charAt((bytes[i] >>> 4) & 15);
            hex[2 * i + 1] = alphabet.charAt(bytes[i] & 15);
        }
        return new String(hex);
    }

    private void accept() {
        try {
            while (!closing.get()) {
                Socket peer = listener.accept();
                synchronized (this) {
                    if (closing.get()) {
                        closeSocket(peer);
                        break;
                    }
                    peers.add(peer);
                }
                try {
                    peer.setSoTimeout(3000);
                    workers.execute(() -> serve(peer));
                } catch (IOException | RejectedExecutionException | OutOfMemoryError e) {
                    drop(peer);
                }
            }
        } catch (IOException ignored) {
        } finally {
            // Closing the listening FD unblocks accept independently of native retirement
            // or a queued player-ops release. All origin/peer cancellation stays off UI.
            close();
        }
    }

    private void serve(Socket peer) {
        boolean sent = false;
        try (Socket socket = peer) {
            OutputStream out = socket.getOutputStream();
            try {
                RequestLine request = readRequest(socket.getInputStream());
                Route route = find(request.path);
                if (route == null) throw new Denied(404);
                HlsByteRange.Interval range = HlsByteRange.request(request.range);
                if (request.range != null && range == null) throw new Denied(416);
                if (range != null && (route.kind == Kind.FLV || route.kind == Kind.PLAYLIST)
                        && (range.start > 0 || range.end >= 0)) throw new Denied(416);
                try (Body handle = open(route, route.kind == Kind.PLAYLIST ? null : request.range)) {
                    Response response = handle.response;
                    int status = response.code();
                    evidence(route.kind, status, "headers");
                    if ((status != 200 && status != 206) || response.body() == null) {
                        throw new Denied(status >= 400 && status < 600 ? status : 502);
                    }
                    if (route.kind == Kind.PLAYLIST) {
                        if (status != 200) throw new Denied(416);
                        byte[] text = manifest(route, response);
                        sent = true;
                        writeHeaders(out, 200, "application/vnd.apple.mpegurl", text.length, null);
                        out.write(text);
                    } else {
                        ResponseBody body = response.body();
                        long length = body.contentLength();
                        String contentRange = null;
                        if (status == 206) {
                            HlsByteRange.Interval accepted = HlsByteRange.response(response.header("Content-Range"), range, length);
                            if (accepted == null) throw new Denied(416);
                            length = accepted.end - accepted.start + 1;
                            contentRange = "bytes " + accepted.start + "-" + accepted.end + "/" + accepted.total;
                        } else if (range != null && (range.start > 0 || range.end >= 0)) {
                            throw new Denied(416);
                        }
                        InputStream data = route.kind == Kind.FLV ? body.byteStream() : HlsPayload.bounded(body, MEDIA_MAX);
                        data = checkPrefix(route, data);
                        sent = true;
                        writeHeaders(out, status, route.kind == Kind.FLV ? "video/x-flv" : "application/octet-stream", length, contentRange);
                        if (length < 0) HlsPayload.copy(data, out, closing::get, true);
                        else copyExact(data, out, length);
                    }
                    out.flush();
                }
            } catch (IOException | RuntimeException error) {
                if (closing.get()) return;
                int code = error instanceof Denied ? ((Denied) error).status : 502;
                if (!(error instanceof Denied)) evidence(null, 0, HlsPayload.failure(error));
                if (!sent) {
                    writeHeaders(out, code, "text/plain", 0, null);
                    out.flush();
                }
            }
        } catch (IOException ignored) {
        } finally {
            synchronized (this) { peers.remove(peer); }
        }
    }

    private static InputStream checkPrefix(Route r, InputStream src) throws IOException {
        int size = r.kind == Kind.FLV ? 4 : r.kind == Kind.TS ? 564 : 8;
        BufferedInputStream in = new BufferedInputStream(src, 8192);
        in.mark(size);
        byte[] prefix = new byte[size];
        int n = 0;
        while (n < size) {
            int bytes = in.read(prefix, n, size - n);
            if (bytes < 0) break;
            n += bytes;
        }
        in.reset();
        String box = n >= 8 && r.kind != Kind.TS ? new String(prefix, 4, 4, StandardCharsets.US_ASCII) : "";
        boolean ok = r.kind == Kind.FLV
                ? n == 4 && prefix[0] == 'F' && prefix[1] == 'L' && prefix[2] == 'V' && prefix[3] == 1
                : r.kind == Kind.TS ? PreparedHlsManifest.transportStream(prefix, n)
                : "ftyp".equals(box) || "styp".equals(box) || "moov".equals(box)
                || "moof".equals(box) || "sidx".equals(box);
        if (!ok) throw new Denied(415);
        return in;
    }

    private void copyExact(InputStream input, OutputStream out, long length) throws IOException {
        byte[] chunk = new byte[16 * 1024];
        for (long remaining = length; remaining > 0; ) {
            if (closing.get()) throw new EOFException();
            int count = input.read(chunk, 0, (int) Math.min(remaining, chunk.length));
            if (count < 0) throw new EOFException();
            if (count == 0) continue;
            out.write(chunk, 0, count);
            remaining -= count;
        }
    }

    private synchronized Route find(String path) {
        return root.path.equals(path) ? root : byPath.get(path);
    }

    private String key(HttpUrl address, Kind kind, int depth) {
        return kind + "|" + depth + "|" + address;
    }

    private byte[] manifest(Route route, Response response) throws IOException {
        byte[] input = HlsPayload.readSmall(HlsPayload.bounded(response.body(), MAX_PLAYLIST));
        return registerManifest(route, response.request().url(), new String(input, StandardCharsets.UTF_8));
    }

    private byte[] registerManifest(Route route, HttpUrl effective, String input) throws IOException {
        if (closing.get() || !approved(effective, policy) || !sameOrigin(route.upstream, effective))
            throw new Denied(403);
        Map<String, Route> existing;
        synchronized (this) { existing = new HashMap<>(byTarget); }
        Map<String, Route> used = new LinkedHashMap<>();
        int depth = route.depth + 1;
        int[] count = {0};
        String parsed = PreparedHlsManifest.convert(input, effective.toString(), (value, k) -> {
            if (++count[0] > MAX_REFERENCES || (k == PreparedHlsManifest.Kind.PLAYLIST && depth > MAX_DEPTH))
                throw new Denied(413);
            // Never relay encrypted key URIs or hand a non-loopback URI to the native engine.
            if (k == PreparedHlsManifest.Kind.KEY) throw new Denied(415);
            HttpUrl address = parse(value);
            if (!approved(address, policy)) throw new Denied(403);
            String found = PreparedHlsManifest.mediaSuffix(address.toString());
            final Kind childKind;
            final String suffix;
            if (k == PreparedHlsManifest.Kind.PLAYLIST) {
                childKind = Kind.PLAYLIST;
                suffix = ".m3u8";
            } else if (k == PreparedHlsManifest.Kind.MAP) {
                childKind = Kind.MAP;
                suffix = ".mp4";
            } else if (found.isEmpty() || ".ts".equals(found) || ".mpegts".equals(found)) {
                childKind = Kind.TS;
                suffix = ".ts";
            } else if (".mp4".equals(found) || ".m4a".equals(found) || ".m4s".equals(found)
                    || ".cmfv".equals(found) || ".cmfa".equals(found) || ".fmp4".equals(found)) {
                childKind = Kind.FMP4;
                suffix = ".m4s";
            } else throw new Denied(415);
            String id = key(address, childKind, depth);
            Route known = used.get(id);
            if (known == null) known = existing.get(id);
            if (known != null) {
                used.put(id, known);
                return local + known.path;
            }
            Route child = new Route(address, childKind, depth, "/" + capability + "/r" + serial.incrementAndGet() + suffix);
            used.put(id, child);
            return local + child.path;
        });
        byte[] output = parsed.getBytes(StandardCharsets.UTF_8);
        if (output.length > MAX_PLAYLIST) throw new Denied(413);
        // Do not expose half a playlist if any line is rejected.
        synchronized (this) {
            if (closing.get()) throw new Denied(503);
            for (Map.Entry<String, Route> entry : used.entrySet()) {
                byTarget.put(entry.getKey(), entry.getValue());
                byPath.put(entry.getValue().path, entry.getValue());
            }
            Iterator<Route> entries = byPath.values().iterator();
            while (byPath.size() > MAX_ROUTES && entries.hasNext()) {
                Route old = entries.next();
                entries.remove();
                String oldKey = key(old.upstream, old.kind, old.depth);
                if (byTarget.get(oldKey) == old) byTarget.remove(oldKey);
            }
        }
        return output;
    }

    private final class Body implements Closeable {
        final Call call;
        final Response response;
        Body(Call call, Response response) { this.call = call; this.response = response; }
        @Override public void close() {
            try { response.close(); }
            finally { synchronized (LiveHttpsRelay.this) { calls.remove(call); } }
        }
    }

    private Body open(Route route, String range) throws IOException {
        HttpUrl target = route.upstream;
        for (int hop = 0; hop <= MAX_REDIRECTS; hop++) {
            if (!approved(target, policy) || !sameOrigin(route.upstream, target)) throw new Denied(403);
            Request.Builder request = new Request.Builder().url(target)
                    .header("User-Agent", NetWorkUtil.USER_AGENT_WEB)
                    .header("Referer", "https://www.bilibili.com/")
                    .header("Origin", "https://www.bilibili.com")
                    .header("Accept-Encoding", "identity");
            if (range != null) request.header("Range", range);
            Call call = client.newCall(request.build());
            if (route.kind == Kind.PLAYLIST) call.timeout().timeout(8000, TimeUnit.MILLISECONDS);
            synchronized (this) {
                if (closing.get()) throw new Denied(503);
                calls.add(call);
            }
            Response response;
            try { response = call.execute(); }
            catch (IOException | RuntimeException error) {
                synchronized (this) { calls.remove(call); }
                throw error;
            }
            int code = response.code();
            if (code != 301 && code != 302 && code != 303 && code != 307 && code != 308)
                return new Body(call, response);
            try {
                String location = response.header("Location");
                if (location == null || location.length() > MAX_URL || hop == MAX_REDIRECTS)
                    throw new Denied(502);
                HttpUrl next = target.resolve(location);
                if (!approved(next, policy) || !sameOrigin(route.upstream, next)) throw new Denied(403);
                target = next;
            } finally {
                call.cancel();
                response.close();
                synchronized (this) { calls.remove(call); }
            }
        }
        throw new Denied(502);
    }

    private static RequestLine readRequest(InputStream body) throws IOException {
        BufferedInputStream in = new BufferedInputStream(body);
        String[] first = line(in).split(" ", -1);
        if (first.length != 3 || !"GET".equals(first[0]) || !(first[2].equals("HTTP/1.0") || first[2].equals("HTTP/1.1")))
            throw new Denied(405);
        if (first[1].length() > 96 || !first[1].matches("/[a-f0-9]{32}/[a-z0-9.]{1,28}"))
            throw new Denied(404);
        String range = null;
        int total = 0;
        for (int i = 0; i < 24; ++i) {
            String h = line(in);
            if (h.isEmpty()) return new RequestLine(first[1], range);
            total += h.length();
            if (total > 8192) break;
            if (h.regionMatches(true, 0, "Range:", 0, 6)) {
                if (range != null) throw new Denied(416);
                range = h.substring(6).trim();
            }
        }
        throw new Denied(431);
    }

    private static String line(InputStream in) throws IOException {
        ByteArrayOutputStream out = new ByteArrayOutputStream(64);
        while (out.size() < 2048) {
            int c = in.read();
            if (c == -1) throw new EOFException();
            if (c == 13) {
                if (in.read() != 10) throw new Denied(400);
                return out.toString("US-ASCII");
            }
            if ((c < 32 && c != 9) || c > 126) throw new Denied(400);
            out.write(c);
        }
        throw new Denied(431);
    }

    private static void writeHeaders(OutputStream out, int code, String type, long len, String range) throws IOException {
        String headers = "HTTP/1.1 " + code + " Live relay\r\nConnection: close\r\nContent-Type: " + type + "\r\n"
                + (len < 0 ? "Transfer-Encoding: chunked" : "Content-Length: " + len) + "\r\n"
                + (range == null ? "" : "Content-Range: " + range + "\r\n") + "\r\n";
        out.write(headers.getBytes(StandardCharsets.US_ASCII));
    }

    private void evidence(Kind kind, int status, String state) {
        if (evidence.getAndIncrement() < 12)
            Logu.w(TAG, "kind=" + (kind == null ? "request" : kind) + " status=" + status + " result=" + state);
    }

    /** Only signals this session's listening FD. No origin/body I/O or wait occurs on UI. */
    public void requestClose() {
        if (closing.compareAndSet(false, true)) {
            try { listener.close(); } catch (IOException ignored) { }
        }
    }

    /** Bounded drain for the player's existing retirement worker; must not run on UI. */
    public void closeBeforeNativeRelease() {
        close();
        try { workers.awaitTermination(600L, TimeUnit.MILLISECONDS); }
        catch (InterruptedException ignored) { Thread.currentThread().interrupt(); }
    }

    @Override public void close() {
        requestClose();
        if (!resourcesClosed.compareAndSet(false, true)) return;
        try {
            synchronized (this) {
                // Unblock native loopback reads before canceling any independent HTTPS call.
                for (Socket peer : peers) closeSocket(peer);
                for (Call call : calls) call.cancel();
                calls.clear();
                peers.clear();
                byPath.clear();
                byTarget.clear();
            }
        } finally {
            try { upstreamPool.evictAll(); }
            finally { workers.shutdownNow(); }
        }
    }

    private void drop(Socket socket) {
        closeSocket(socket);
        synchronized (this) { peers.remove(socket); }
    }

    private static void closeSocket(Socket socket) {
        try { socket.close(); } catch (IOException ignored) { }
    }
}
