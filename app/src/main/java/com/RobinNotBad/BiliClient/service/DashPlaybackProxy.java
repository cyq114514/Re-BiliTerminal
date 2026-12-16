package com.RobinNotBad.BiliClient.service;

import com.RobinNotBad.BiliClient.api.PlayerApi;
import com.RobinNotBad.BiliClient.util.NetWorkUtil;
import com.RobinNotBad.BiliClient.util.PlaybackStartupDiagnostics;
import com.RobinNotBad.BiliClient.util.PlaybackStartupDiagnostics.Track;
import com.RobinNotBad.BiliClient.util.PlaybackStartupDiagnostics.Stage;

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
import java.util.concurrent.ExecutorCompletionService;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.Future;
import java.util.concurrent.RejectedExecutionException;
import java.util.concurrent.TimeUnit;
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
    private final PlaybackStartupDiagnostics diagnostic;
    static final long RESUME_FIRST_BYTE_MS = 900;
    private final AtomicBoolean videoConnected = new AtomicBoolean();
    private final AtomicBoolean resumeRangeArmed = new AtomicBoolean();
    private final AtomicBoolean resumeRaceUsed = new AtomicBoolean();
    private static final DashRouteHistory ROUTE_HISTORY = new DashRouteHistory();
    private final AtomicBoolean resumeAudioSampleArmed = new AtomicBoolean();
    private volatile long openingVideoLength = -1, openingAudioLength = -1;
    private long routeTargetMs;
    private volatile DashIndexedResume indexedResume;
    private final ExecutorService audioWarmWorker =
            Executors.newSingleThreadExecutor();
    private final AtomicBoolean audioHandoffArmed = new AtomicBoolean();
    private volatile DashRangeHandoff audioHandoff;
    private static final java.util.concurrent.ScheduledExecutorService WARM_EXPIRY =
            Executors.newSingleThreadScheduledExecutor(r -> {
                Thread t = new Thread(r, "dash-audio-expiry");
                t.setDaemon(true);
                return t;
            });
    private final AtomicBoolean audioConnected = new AtomicBoolean();
    private final String path = "/" + UUID.randomUUID() + "/";
    private final String base;
    private final List<HttpUrl> video, audio;
    private final long duration;
    private final ExecutorService workers = Executors.newFixedThreadPool(4);
    // Pool threads are created only when this player's one-shot resume race actually runs.
    private final ExecutorService resumeWorkers = Executors.newFixedThreadPool(2);
    private final Set<Socket> sockets = Collections.newSetFromMap(new ConcurrentHashMap<>());
    private final OkHttpClient client = newMediaClient();

    private static OkHttpClient newMediaClient() {
        return NetWorkUtil.setOkHttpSsl(new OkHttpClient.Builder())
                .followRedirects(false).followSslRedirects(false)
                .dns(new NetWorkUtil.Inet4Selector()).build();
    }
    private static final class LaunchClient {
        static final OkHttpClient INSTANCE = newMediaClient();
    }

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
        if (this.audio != null) {
            preferNonMcdn(this.video);
            preferNonMcdn(this.audio);
        }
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

    // The UPOS hostname alone is not enough: some responses carry os=mcdn.
    // Keep server-issued URLs intact and never promote a third-party route over a trusted one.
    static void preferNonMcdn(List<HttpUrl> urls) {
        Collections.sort(urls, (a, b) -> Integer.compare(routeRank(a), routeRank(b)));
    }

    private static int routeRank(HttpUrl url) {
        String host = url.host();
        if (!NetWorkUtil.isBilibiliHost(host)) return 2;
        if (host.contains("mcdn") || host.contains("pcdn") || host.contains("szbdyd")) return 1;
        for (String value : url.queryParameterValues("os")) {
            if ("mcdn".equalsIgnoreCase(value)) return 1;
        }
        return 0;
    }

    static int hedgeBackupIndex(List<HttpUrl> urls) {
        if (urls.size() < 2) return -1;
        String primaryHost = urls.get(0).host();
        for (int i = 1; i < urls.size(); i++) {
            if (!primaryHost.equals(urls.get(i).host())) return i;
        }
        return 1;
    }

    private static long routeNowMs() {
        return TimeUnit.NANOSECONDS.toMillis(System.nanoTime());
    }

    private static String routeKey(HttpUrl url, Track track) {
        return track + ":" + url.host() + ":" + url.port();
    }

    private static boolean eligibleLearnedRoute(HttpUrl url) {
        return url.isHttps() && routeRank(url) == 0;
    }

    private static void preferMeasuredResume(List<HttpUrl> routes, Track track,
                                             PlaybackStartupDiagnostics diagnostic) {
        long now = routeNowMs();
        long baseline = ROUTE_HISTORY.score(routeKey(routes.get(0), track), now), bestScore = baseline;
        int best = 0;
        for (int i = 1; i < routes.size(); i++) {
            HttpUrl candidate = routes.get(i);
            if (!eligibleLearnedRoute(candidate)) continue;
            long score = ROUTE_HISTORY.score(routeKey(candidate, track), now);
            if (DashRouteHistory.meaningfullyFaster(score, baseline) && score < bestScore) {
                best = i;
                bestScore = score;
            }
        }
        if (diagnostic != null) diagnostic.routePreference(track, best, baseline, bestScore);
        if (best != 0) routes.add(0, routes.remove(best));
    }

    public static void primeIndexedResume(String video, String audio, long duration, long target,
                                          List<String> videos, List<String> audios,
                                          String vi, String vx, String ai, String ax, boolean aac) {
        if (target < 60_000 || duration - target <= 10_000 || audio == null
                || vi == null || vx == null || ai == null || ax == null
                || vi.isEmpty() || vx.isEmpty() || ai.isEmpty() || ax.isEmpty()) return;
        try {
            List<HttpUrl> v = candidates(video, videos), a = candidates(audio, audios);
            if (v.isEmpty() || a.isEmpty()) return;
            preferNonMcdn(v);
            preferNonMcdn(a);
            if (!eligibleLearnedRoute(v.get(0)) || !eligibleLearnedRoute(a.get(0))) return;
            preferMeasuredResume(v, Track.VIDEO, null);
            preferMeasuredResume(a, Track.AUDIO, null);
            DashIndexedResume.prime(LaunchClient.INSTANCE, v.get(0), a.get(0), duration, target,
                    vi, vx, ai, ax, aac);
        } catch (RuntimeException unavailable) {
            // An optimization before Activity launch must never prevent ordinary playback.
        }
    }

    public void enableIndexedResume(long targetMs, String videoInit, String videoIndex,
                                    String audioInit, String audioIndex, boolean aac) {
        // A private test path: short/resume-near-end, MP4, and ordinary playback are untouched.
        if (diagnostic != null && targetMs >= 60_000 && duration - targetMs > 10_000
                && audio != null && !audio.isEmpty() && !video.isEmpty() && !server.isClosed()
                && indexedResume == null && video.get(0).isHttps() && audio.get(0).isHttps()
                && routeRank(video.get(0)) == 0 && routeRank(audio.get(0)) == 0) {
            routeTargetMs = targetMs;
            preferMeasuredResume(video, Track.VIDEO, diagnostic);
            preferMeasuredResume(audio, Track.AUDIO, diagnostic);
            String identity = DashIndexedResume.identity(video.get(0), audio.get(0), duration, targetMs,
                    videoInit, videoIndex, audioInit, audioIndex, aac);
            DashIndexedResume early = DashIndexedResume.adopt(identity, diagnostic);
            indexedResume = early != null ? early : new DashIndexedResume(client, video.get(0), audio.get(0),
                    duration, targetMs, diagnostic, videoInit, videoIndex, audioInit, audioIndex, aac);
        }
    }

    public boolean usingIndexedResume() {
        DashIndexedResume index = indexedResume;
        return index != null && index.usingIndex();
    }

    public void armStartupResume() {
        if (audio != null && !server.isClosed() && !resumeRaceUsed.get()) {
            resumeRangeArmed.set(true);
            if (routeTargetMs > 0) {
                resumeAudioSampleArmed.set(true);
                audioHandoffArmed.set(true);
            }
        }
    }

    public void disarmStartupResume() {
        resumeRangeArmed.set(false);
        resumeAudioSampleArmed.set(false);
        stopLegacyAudioWarm();
        DashIndexedResume index = indexedResume;
        if (index != null) index.finishWarmup();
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
                DashIndexedResume index = indexedResume;
                String indexed = index == null ? null : index.manifest(base);
                byte[] bytes = (indexed == null ? manifest(base, duration) : indexed)
                        .getBytes(StandardCharsets.UTF_8);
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

    private Response open(List<HttpUrl> urls, String range, int req, int first, int limit,
                          long offset, long expectedTotal, RouteProbe probe) {
        long start = System.nanoTime();
        AtomicBoolean connected = urls == video ? videoConnected : audioConnected;
        String track = urls == video ? "video" : "audio";
        DashIndexedResume index = indexedResume;
        DashSegmentIndex selected = index == null ? null : index.selected(urls == video ? Track.VIDEO : Track.AUDIO);
        long[] bounded = selected == null ? null : DashIndexedResume.bounds(range);
        if (selected != null) {
            if (bounded == null || first != 0) return null;
            // The advertised offsets came from candidate 0, not a same-length mirror.
            limit = Math.min(limit, 1);
        }
        for (int i = first; i < Math.min(limit, urls.size()); i++) {
            HttpUrl url = urls.get(i);
            for (int hop = 0; hop <= 3; hop++) {
                if (server.isClosed() || (probe != null && probe.cancelled())) return null;
                Request.Builder request = new Request.Builder().url(url).header("Accept-Encoding", "identity");
                for (java.util.Map.Entry<String, String> h : PlayerApi.mediaHeadersFor(url.toString()).entrySet())
                    request.header(h.getKey(), h.getValue());
                if (range != null && range.matches("bytes=[0-9]+-[0-9]*")) request.header("Range", range);
                Response response;
                long routeAttemptNs = System.nanoTime();
                long attempt = req != 0 ? diagnostic.elapsed() : 0;
                long headers;
                try {
                    Call call = client.newCall(request.build());
                    if (probe != null && !probe.attach(call)) return null;
                    response = call.execute();
                    headers = req != 0 ? diagnostic.elapsed() - attempt : -1;
                } catch (IOException e) {
                    if (req != 0) diagnostic.response(req, i, hop, url.host(), -1, -1,
                            diagnostic.elapsed() - attempt, -1);
                    if (!server.isClosed()) Logu.w("ijk-proxy", track + " #" + i + " " + e.getClass().getSimpleName());
                    break;
                }
                boolean valid = bounded != null ? DashIndexedResume.matches(response, bounded, selected.fileLength)
                        : expectedTotal > 0
                        ? DashResumeRange.accepts(response.code(), response.header("Content-Range"),
                            response.header("Content-Encoding"), bodyLength(response), offset, expectedTotal)
                        : response.code() == 200 || response.code() == 206;
                // A partial/capped transfer remains acceptable to ordinary fallback, but
                // must not beat a complete open-ended response merely by starting faster.
                if (valid && probe != null && expectedTotal > 0 && !DashResumeRange.coversFullTail(
                        response.header("Content-Range"), offset, expectedTotal)) {
                    probe.cappedTail = true;
                    valid = false;
                }
                boolean hasBytes = valid && hasMediaBytes(response);
                if (req != 0) diagnostic.response(req, i, hop, url.host(), response.code(), response.protocol().ordinal(),
                        headers, hasBytes ? diagnostic.elapsed() - attempt : -1);
                if (hasBytes) {
                    if (routeTargetMs > 0 && hop == 0 && eligibleLearnedRoute(url)
                            && response.code() == 206
                            && ((expectedTotal > 0 && offset > 0)
                            || (expectedTotal < -1 && offset > 0 && DashResumeRange.accepts(
                                response.code(), response.header("Content-Range"),
                                response.header("Content-Encoding"), bodyLength(response), offset, -expectedTotal))
                            || (selected != null && bounded != null
                            && bounded[0] > 0 && range.equals(selected.rangeFor(routeTargetMs))))) {
                        Track measured = urls == audio ? Track.AUDIO : Track.VIDEO;
                        long firstByteMs = TimeUnit.NANOSECONDS.toMillis(System.nanoTime() - routeAttemptNs);
                        ROUTE_HISTORY.record(routeKey(url, measured), firstByteMs, routeNowMs());
                        if (req != 0) diagnostic.routeSample(req, measured, firstByteMs);
                    }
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
                    if (selected != null || !response.isRedirect() || location == null) break;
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

    private static long bodyLength(Response response) {
        return response.body() == null ? -1 : response.body().contentLength();
    }

    private synchronized void stopLegacyAudioWarm() {
        audioHandoffArmed.set(false);
        if (audioHandoff != null) audioHandoff.close();
    }

    private synchronized void warmLegacyAudio(long videoOffset, long videoLength) {
        DashIndexedResume index = indexedResume;
        if (index == null || index.usingIndex() || audio == null || audio.isEmpty() || server.isClosed()
                || videoOffset <= 0 || videoOffset >= videoLength
                || !audioHandoffArmed.compareAndSet(true, false)) return;
        HttpUrl url = audio.get(0);
        long total = openingAudioLength;
        long offset = index.legacyAudioOffset(url, total);
        if (offset <= 0 || offset >= total) return;
        String range = "bytes=" + offset + "-";
        Request.Builder b = new Request.Builder().url(url);
        for (java.util.Map.Entry<String, String> h : PlayerApi.mediaHeadersFor(url.toString()).entrySet())
            b.header(h.getKey(), h.getValue());
        b.header("Accept-Encoding", "identity").header("Range", range);
        DashRangeHandoff handoff = new DashRangeHandoff(range, offset, total, client.newCall(b.build()));
        audioHandoff = handoff;
        if (diagnostic != null) diagnostic.stage(Stage.DASH_LEGACY_AUDIO_WARM, 1);
        handoff.start(audioWarmWorker);
        WARM_EXPIRY.schedule(handoff::close, 4200, TimeUnit.MILLISECONDS);
    }

    private Response openForPlayback(List<HttpUrl> urls, String range, int req, Track track) {
        if (track == Track.AUDIO && !usingIndexedResume() && routeTargetMs > 0) {
            long audioOffset = DashResumeRange.start(range);
            long total = openingAudioLength;
            if (audioOffset > 0 && audioOffset < total && resumeAudioSampleArmed.compareAndSet(true, false)) {
                DashRangeHandoff warm = audioHandoff;
                if (warm != null) {
                    Response reused = warm.take(range, total, 120);
                    stopLegacyAudioWarm();
                    if (reused != null) {
                        if (diagnostic != null) diagnostic.stage(Stage.DASH_LEGACY_AUDIO_HIT, 1);
                        return reused;
                    }
                    if (diagnostic != null) diagnostic.stage(Stage.DASH_LEGACY_AUDIO_MISS, 1);
                }
                // Negative total: validate only for scoring; do not change accepted playback responses.
                return open(urls, range, req, 0, urls.size(), audioOffset, -total, null);
            }
        }
        long offset = track == Track.VIDEO ? DashResumeRange.start(range) : -1;
        long total = openingVideoLength;
        warmLegacyAudio(offset, total);
        if (offset <= 0 || offset >= total || urls.size() < 2
                || !resumeRangeArmed.compareAndSet(true, false) || !resumeRaceUsed.compareAndSet(false, true)) {
            return open(urls, range, req, 0, urls.size(), -1, -1, null);
        }
        return openResumeRange(urls, range, req, offset, total);
    }

    private Response openResumeRange(List<HttpUrl> urls, String range, int req, long offset, long total) {
        int backupIndex = hedgeBackupIndex(urls);
        RouteProbe primary = new RouteProbe();
        RouteProbe backup = new RouteProbe();
        ExecutorCompletionService<RouteProbe> done = new ExecutorCompletionService<>(resumeWorkers);
        try {
            launch(done, primary, urls, range, req, offset, total, 0);
            Future<RouteProbe> early = done.poll(RESUME_FIRST_BYTE_MS, TimeUnit.MILLISECONDS);
            if (early != null) {
                Response response = take(early, req, 0);
                if (response != null) return response;
            }
            if (server.isClosed()) return null;
            if (req != 0) diagnostic.hedge(req, -1);
            launch(done, backup, urls, range, req, offset, total, backupIndex);
            int pending = early == null ? 2 : 1;
            while (pending-- > 0) {
                Future<RouteProbe> finished = done.take();
                RouteProbe probe = completed(finished);
                if (probe == null) continue;
                Response response = probe.take();
                if (response != null) {
                    if (req != 0) diagnostic.hedge(req, probe == primary ? 0 : backupIndex);
                    return response;
                }
            }
        } catch (InterruptedException stopped) {
            Thread.currentThread().interrupt();
            return null;
        } catch (RejectedExecutionException stopped) {
            return null;
        } finally {
            primary.abortUnclaimed();
            backup.abortUnclaimed();
        }
        if (server.isClosed() || Thread.currentThread().isInterrupted()) return null;
        // Preserve serial fallback for any remaining mirrors, with the same exact-byte check.
        for (int i = 1; i < urls.size(); i++) {
            if (i == backupIndex) continue;
            Response response = open(urls, range, req, i, i + 1, offset, total, null);
            if (response != null) return response;
        }
        // Preserve capped tails if no full response worked. Do not retry failed
        // or timed-out racers; only a racer that returned a matching partial tail.
        if (primary.cappedTail) {
            Response response = open(urls, range, req, 0, 1, offset, total, null);
            if (response != null) return response;
        }
        return backup.cappedTail
                ? open(urls, range, req, backupIndex, backupIndex + 1, offset, total, null) : null;
    }

    private void launch(ExecutorCompletionService<RouteProbe> done, RouteProbe probe, List<HttpUrl> urls,
                        String range, int req, long offset, long total, int index) {
        done.submit(() -> {
            probe.publish(open(urls, range, req, index, index + 1, offset, total, probe));
            return probe;
        });
    }

    private static RouteProbe completed(Future<RouteProbe> done) throws InterruptedException {
        try { return done.get(); }
        catch (ExecutionException failed) { return null; }
    }

    private Response take(Future<RouteProbe> done, int req, int winner) throws InterruptedException {
        RouteProbe probe = completed(done);
        Response response = probe == null ? null : probe.take();
        if (response != null && req != 0) diagnostic.hedge(req, winner);
        return response;
    }

    /** A cancelled or late probe must close its response; ownership of the winner goes to forward(). */
    private static final class RouteProbe {
        private Call call;
        private Response ready;
        private boolean stopped;
        private boolean claimed;
        private volatile boolean cappedTail;

        synchronized boolean cancelled() { return stopped; }

        synchronized boolean attach(Call next) {
            if (stopped) return false;
            call = next;
            return true;
        }

        synchronized void publish(Response response) {
            if (response == null) return;
            if (stopped) response.close();
            else ready = response;
        }

        synchronized Response take() {
            if (stopped || ready == null) return null;
            Response winner = ready;
            ready = null;
            claimed = true;
            return winner;
        }

        synchronized void abortUnclaimed() {
            if (claimed) return;
            stopped = true;
            if (call != null) call.cancel();
            if (ready != null) ready.close();
            ready = null;
        }
    }

    private void forward(List<HttpUrl> urls, String range, OutputStream out, Track track) throws IOException {
        int req = diagnostic == null ? 0 : diagnostic.request(track, range, sockets.size());
        boolean eof = false;
        try {
            if (serveWarmRange(range, out, track)) {
                eof = true;
                return;
            }
            try (Response response = openForPlayback(urls, range, req, track)) {
                if (response == null) {
                    write(out, "HTTP/1.1 502 Bad Gateway\r\nConnection: close\r\n\r\n");
                    return;
                }
                if (track != Track.FILE && DashResumeRange.start(range) == 0 && response.code() == 206) {
                    long length = DashResumeRange.total(response.header("Content-Range"), 0, bodyLength(response));
                    if (length > 0) {
                        if (track == Track.VIDEO) openingVideoLength = length;
                        else openingAudioLength = length;
                    }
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
            }
        } finally {
            if (req != 0) diagnostic.finish(req, eof);
        }
    }

    private boolean serveWarmRange(String range, OutputStream out, Track track) throws IOException {
        DashIndexedResume index = indexedResume;
        DashSegmentIndex selected = index == null ? null : index.selected(track);
        if (selected == null) return false;
        long[] bounds = DashIndexedResume.bounds(range);
        if (bounds == null) return false;
        byte[] bytes = index.claim(track, range);
        if (bytes == null || bytes.length != bounds[1] - bounds[0] + 1) return false;
        write(out, "HTTP/1.1 206 Partial Content\r\nConnection: close\r\nAccept-Ranges: bytes\r\n"
                + "Content-Length: " + bytes.length + "\r\nContent-Range: bytes " + bounds[0] + "-"
                + bounds[1] + "/" + selected.fileLength + "\r\n\r\n");
        long writeStart = diagnostic.elapsed();
        out.write(bytes);
        diagnostic.loopback(track, bytes.length, diagnostic.elapsed() - writeStart);
        diagnostic.stage(Stage.DASH_INDEX_PREFETCH_HIT, track.ordinal());
        return true;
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
        DashIndexedResume index = indexedResume;
        if (index != null) index.close();
        stopLegacyAudioWarm();
        DashRangeHandoff warm = audioHandoff;
        if (warm != null) warm.abort();
        client.dispatcher().cancelAll();
        audioWarmWorker.shutdownNow();
        workers.shutdownNow();
        resumeWorkers.shutdownNow();
    }
}
