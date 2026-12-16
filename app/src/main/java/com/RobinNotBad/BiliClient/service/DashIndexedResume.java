package com.RobinNotBad.BiliClient.service;

import com.RobinNotBad.BiliClient.api.PlayerApi;
import com.RobinNotBad.BiliClient.util.PlaybackStartupDiagnostics;
import com.RobinNotBad.BiliClient.util.PlaybackStartupDiagnostics.Stage;
import com.RobinNotBad.BiliClient.util.PlaybackStartupDiagnostics.Track;
import com.RobinNotBad.BiliClient.util.PlaybackStartupDiagnostics.IndexEvent;
import com.RobinNotBad.BiliClient.util.PlaybackStartupDiagnostics.Result;

import java.io.Closeable;
import java.io.IOException;
import java.util.Map;
import java.util.LinkedHashMap;
import java.util.concurrent.FutureTask;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import okhttp3.Call;
import okhttp3.HttpUrl;
import okhttp3.OkHttpClient;
import okhttp3.Request;
import okhttp3.Response;

/** Optional deep-resume path. Every speculative read is bounded and tied to a single upstream URL. */
final class DashIndexedResume implements Closeable {
    private static final int INDEX_BUDGET_MS = 650;
    private static final int WARM_BUDGET_MS = 1700;
    private static final int MAX_VIDEO_BYTES = 1024 * 1024;
    private static final int MAX_AUDIO_BYTES = 256 * 1024;
    private static final Pattern REQUEST = Pattern.compile("bytes=(\\d{1,19})-(\\d{1,19})");
    private static final Pattern CONTENT = Pattern.compile("bytes (\\d{1,19})-(\\d{1,19})/(\\d{1,19})");
    private final ExecutorService workers = Executors.newFixedThreadPool(2);
    private final OkHttpClient indexClient, warmClient;
    private final HttpUrl videoUrl, audioUrl;
    private final long targetMs, durationMs;
    private static final int CACHE_ENTRIES = 12;
    private static final long CACHE_NS = TimeUnit.MINUTES.toNanos(10);
    // Process-local, exact signed URL plus exact requested coordinates. Never persisted or logged.
    private static final Map<String, Cached> INDEX_CACHE = new LinkedHashMap<>(16, 0.75f, true);
    private static final class Cached {
        final DashSegmentIndex index;
        final long time = System.nanoTime();
        Cached(DashSegmentIndex index) { this.index = index; }
    }
    private volatile PlaybackStartupDiagnostics diagnostics;
    private final boolean independentAacLc;
    private final java.util.ArrayList<Trace> earlyTraces = new java.util.ArrayList<>();
    private static final java.util.concurrent.ScheduledExecutorService EXPIRY =
            Executors.newSingleThreadScheduledExecutor(r -> {
                Thread t = new Thread(r, "dash-preflight-expiry");
                t.setDaemon(true);
                return t;
            });
    private static DashIndexedResume early;
    private static String earlyIdentity;

    static String identity(HttpUrl video, HttpUrl audio, long duration, long target,
                           String vi, String vx, String ai, String ax, boolean aac) {
        return video + "|" + audio + "|" + duration + "|" + target
                + "|" + vi + "|" + vx + "|" + ai + "|" + ax + "|" + aac;
    }

    static synchronized void prime(OkHttpClient client, HttpUrl video, HttpUrl audio,
                                   long duration, long target, String vi, String vx, String ai,
                                   String ax, boolean aac) {
        if (Coordinates.parse(vi, vx) == null || Coordinates.parse(ai, ax) == null) return;
        String identity = identity(video, audio, duration, target, vi, vx, ai, ax, aac);
        if (identity.equals(earlyIdentity)) return;
        if (early != null) early.close();
        DashIndexedResume next = new DashIndexedResume(client, video, audio, duration, target,
                null, vi, vx, ai, ax, aac);
        early = next;
        earlyIdentity = identity;
        EXPIRY.schedule(() -> expire(next), 2500, TimeUnit.MILLISECONDS);
    }

    static synchronized DashIndexedResume adopt(String identity, PlaybackStartupDiagnostics diag) {
        if (!identity.equals(earlyIdentity)) return null;
        DashIndexedResume plan = early;
        early = null;
        earlyIdentity = null;
        plan.attach(diag);
        return plan;
    }

    private static synchronized void expire(DashIndexedResume expected) {
        if (early != expected) return;
        early = null;
        earlyIdentity = null;
        expected.close();
    }

    private static final class Trace {
        final Track track;
        final IndexEvent event;
        final Result result;
        final int status, size;
        final long headers, total;
        final DashSegmentIndex.Failure detail;
        Trace(Track track, IndexEvent event, Result result, int status, long headers, long total,
              int size, DashSegmentIndex.Failure detail) {
            this.track = track; this.event = event; this.result = result; this.status = status;
            this.headers = headers; this.total = total; this.size = size; this.detail = detail;
        }
        void log(PlaybackStartupDiagnostics d) {
            d.indexProbe(track, event, result, status, headers, total, size,
                    detail == null ? null : detail.name());
        }
    }

    private synchronized void attach(PlaybackStartupDiagnostics d) {
        diagnostics = d;
        log(Stage.DASH_INDEX_PROBE, 1); // prefetched before player launch
        if (d != null) for (Trace trace : earlyTraces) trace.log(d);
        earlyTraces.clear();
    }
    private final Future<DashSegmentIndex> videoTask, audioTask;
    private final Probe videoProbe = new Probe(), audioProbe = new Probe();
    private volatile DashSegmentIndex videoIndex, audioIndex, audioTransportHint;
    private volatile Warm videoWarm, audioWarm;
    private boolean resolved;
    private volatile String manifest;

    DashIndexedResume(OkHttpClient client, HttpUrl video, HttpUrl audio, long durationMs,
                      long targetMs, PlaybackStartupDiagnostics diagnostics,
                      String videoInit, String videoIndex, String audioInit, String audioIndex) {
        this(client, video, audio, durationMs, targetMs, diagnostics,
                videoInit, videoIndex, audioInit, audioIndex, false);
    }

    DashIndexedResume(OkHttpClient client, HttpUrl video, HttpUrl audio, long durationMs,
                      long targetMs, PlaybackStartupDiagnostics diagnostics,
                      String videoInit, String videoIndex, String audioInit, String audioIndex,
                      boolean independentAacLc) {
        indexClient = client.newBuilder().callTimeout(INDEX_BUDGET_MS, TimeUnit.MILLISECONDS).build();
        warmClient = client.newBuilder().callTimeout(WARM_BUDGET_MS, TimeUnit.MILLISECONDS).build();
        this.videoUrl = video;
        this.audioUrl = audio;
        this.targetMs = targetMs;
        this.durationMs = durationMs;
        this.diagnostics = diagnostics;
        this.independentAacLc = independentAacLc;
        log(Stage.DASH_INDEX_PROBE, 0);
        Coordinates v = Coordinates.parse(videoInit, videoIndex);
        Coordinates a = Coordinates.parse(audioInit, audioIndex);
        if (v == null || a == null) {
            info(Track.VIDEO, IndexEvent.INDEX, v == null ? missing(videoInit, videoIndex) : Result.PAIR_UNAVAILABLE, 0, 0, 0);
            info(Track.AUDIO, IndexEvent.INDEX, a == null ? missing(audioInit, audioIndex) : Result.PAIR_UNAVAILABLE, 0, 0, 0);
            videoTask = completed(null);
            audioTask = completed(null);
        } else {
            videoTask = schedule(videoUrl, videoProbe, Track.VIDEO, v);
            audioTask = schedule(audioUrl, audioProbe, Track.AUDIO, a);
        }
    }

    private static Result missing(String init, String index) {
        return init == null || init.isEmpty() || index == null || index.isEmpty()
                ? Result.METADATA_MISSING : Result.METADATA_INVALID;
    }

    private static Future<DashSegmentIndex> completed(DashSegmentIndex index) {
        FutureTask<DashSegmentIndex> task = new FutureTask<>(() -> index);
        task.run();
        return task;
    }

    private Future<DashSegmentIndex> schedule(HttpUrl url, Probe probe, Track track, Coordinates c) {
        String key = url + "|" + c.initLast + "|" + c.indexRange + "|" + track + "|" + independentAacLc;
        synchronized (INDEX_CACHE) {
            Cached cached = INDEX_CACHE.get(key);
            if (cached != null && System.nanoTime() - cached.time < CACHE_NS) {
                info(track, IndexEvent.INDEX, Result.CACHE_HIT, 0, 0, 0);
                return completed(cached.index);
            }
            INDEX_CACHE.remove(key);
        }
        return workers.submit(() -> {
            DashSegmentIndex value = index(url, probe, track, c);
            if (value != null) synchronized (INDEX_CACHE) {
                INDEX_CACHE.put(key, new Cached(value));
                while (INDEX_CACHE.size() > CACHE_ENTRIES)
                    INDEX_CACHE.remove(INDEX_CACHE.keySet().iterator().next());
            }
            return value;
        });
    }

    long legacyAudioOffset(HttpUrl url, long lastSeenLength) {
        if (!audioUrl.equals(url)) return -1;
        DashSegmentIndex hint = audioTransportHint;
        if (hint == null && audioTask.isDone()) {
            try { hint = audioTask.get(0, TimeUnit.MILLISECONDS); }
            catch (InterruptedException stop) { Thread.currentThread().interrupt(); }
            catch (ExecutionException | TimeoutException | java.util.concurrent.CancellationException ignored) {}
        }
        return hint != null && hint.fileLength == lastSeenLength
                ? hint.hintOffset(targetMs, durationMs) : -1;
    }

    boolean indexesReady() { return videoTask.isDone() && audioTask.isDone(); }

    synchronized String manifest(String base) {
        if (resolved) return manifest;
        resolved = true;
        // Commit to a manifest once. Never block IJK's first request or switch its manifest later.
        if (!indexesReady()) {
            info(Track.VIDEO, IndexEvent.MANIFEST,
                    videoTask.isDone() ? Result.AVAILABLE : Result.IN_FLIGHT, 0, 0, 0);
            info(Track.AUDIO, IndexEvent.MANIFEST,
                    audioTask.isDone() ? Result.AVAILABLE : Result.IN_FLIGHT, 0, 0, 0);
            log(Stage.DASH_INDEX_FALLBACK, 0);
            return null; // completed background reads may populate the bounded next-play cache
        }
        try {
            DashSegmentIndex v = videoTask.get(0, TimeUnit.MILLISECONDS);
            DashSegmentIndex a = audioTask.get(0, TimeUnit.MILLISECONDS);
            String indexed = DashSegmentIndex.build(base, durationMs, targetMs, v, a, 1000000, 192000);
            if (indexed != null && !workers.isShutdown()) {
                videoIndex = v;
                audioIndex = a;
                videoWarm = warm(videoUrl, v, MAX_VIDEO_BYTES, Track.VIDEO);
                audioWarm = warm(audioUrl, a, MAX_AUDIO_BYTES, Track.AUDIO);
                manifest = indexed;
                log(Stage.DASH_INDEX_READY, 1);
            } else {
                if (v != null) info(Track.VIDEO, IndexEvent.MANIFEST,
                        v.contains(targetMs, durationMs) ? Result.AVAILABLE : Result.TIMELINE_MISMATCH, 0, 0, 0);
                if (a != null) info(Track.AUDIO, IndexEvent.MANIFEST,
                        a.contains(targetMs, durationMs) ? Result.AVAILABLE : Result.TIMELINE_MISMATCH, 0, 0, 0);
            }
        } catch (InterruptedException stop) {
            Thread.currentThread().interrupt();
        } catch (ExecutionException | TimeoutException | java.util.concurrent.RejectedExecutionException
                 | java.util.concurrent.CancellationException ignored) {
            // The ordinary single-file representations remain available.
        }
        if (manifest == null) log(Stage.DASH_INDEX_FALLBACK, 0);
        return manifest;
    }

    private static final class Coordinates {
        final long initLast, start, end;
        final String indexRange;
        Coordinates(long initLast, long start, long end) {
            this.initLast = initLast;
            this.start = start;
            this.end = end;
            indexRange = "bytes=" + start + "-" + end;
        }
        static Coordinates parse(String init, String index) {
            if (init == null || index == null || init.length() > 40 || index.length() > 40) return null;
            long[] i = bounds("bytes=" + init), x = bounds("bytes=" + index);
            if (i == null || x == null || i[0] != 0 || i[1] < 15 || i[1] >= DashSegmentIndex.MAX_INIT_BYTES
                    || x[0] <= i[1] || x[0] > DashSegmentIndex.MAX_PREFIX_BYTES
                    || x[1] - x[0] >= DashSegmentIndex.MAX_INDEX_BYTES) return null;
            return new Coordinates(i[1], x[0], x[1]);
        }
    }

    DashSegmentIndex selected(Track track) {
        if (manifest == null) return null;
        return track == Track.VIDEO ? videoIndex : track == Track.AUDIO ? audioIndex : null;
    }

    boolean warmReady(Track track) {
        Warm warm = track == Track.VIDEO ? videoWarm : track == Track.AUDIO ? audioWarm : null;
        return warm != null && warm.future.isDone();
    }

    byte[] claim(Track track, String requestedRange) {
        Warm warm = track == Track.VIDEO ? videoWarm : track == Track.AUDIO ? audioWarm : null;
        if (warm == null || !warm.range.equals(requestedRange)
                || !warm.claimed.compareAndSet(false, true)) return null;
        try {
            byte[] bytes = warm.future.get(0, TimeUnit.MILLISECONDS);
            return bytes;
        } catch (InterruptedException stop) {
            Thread.currentThread().interrupt();
        } catch (ExecutionException | TimeoutException | java.util.concurrent.CancellationException ignored) {
        } finally {
            cancel(warm.future, warm.probe);
        }
        return null;
    }

    private DashSegmentIndex index(HttpUrl url, Probe probe, Track track, Coordinates c) {
        long start = System.nanoTime();
        int status = 0, size = 0;
        long headMs = -1;
        Result result = Result.IO;
        DashSegmentIndex.Failure[] detail = {null};
        try (Response response = request(indexClient, url, c.indexRange, probe)) {
            headMs = took(start);
            status = response.code();
            result = Result.HTTP_STATUS;
            if (status != 206) return null;
            ReturnedRange r = ReturnedRange.parse(response);
            result = Result.RANGE_MISMATCH;
            if (r == null || r.start != c.start || r.end != c.end) return null;
            size = (int)r.length();
            byte[] bytes = readExact(response, size);
            result = Result.BODY_MISMATCH;
            if (bytes == null) return null;
            DashSegmentIndex value = DashSegmentIndex.parseIndexRange(bytes, c.start, c.initLast, r.total,
                    track == Track.AUDIO && independentAacLc, failure -> detail[0] = failure);
            if (value == null && track == Track.AUDIO && independentAacLc
                    && detail[0] == DashSegmentIndex.Failure.TIMELINE_ORIGIN) {
                audioTransportHint = DashSegmentIndex.audioRangeHint(bytes, c.start, c.initLast, r.total);
            }
            result = value == null ? Result.SIDX_REJECTED : Result.VALID;
            return value;
        } catch (java.io.InterruptedIOException timeout) {
            result = Thread.currentThread().isInterrupted() ? Result.CANCELLED : Result.TIMEOUT;
            return null;
        } catch (IOException unavailable) {
            result = Result.IO;
            return null;
        } finally {
            info(track, IndexEvent.INDEX, result, status, headMs, took(start), size, detail[0]);
        }
    }

    private Warm warm(HttpUrl url, DashSegmentIndex index, int limit, Track track) {
        String range = index.rangeFor(targetMs);
        long[] bounds = bounds(range);
        if (bounds == null || bounds[1] - bounds[0] >= limit) {
            info(track, IndexEvent.WARM, Result.BYTE_LIMIT, 0, 0, 0);
            return null;
        }
        log(Stage.DASH_INDEX_PREFETCH, track.ordinal());
        Probe probe = new Probe();
        return new Warm(range, probe, workers.submit(() -> {
            long start = System.nanoTime();
            int status = 0, size = 0;
            long headMs = -1;
            Result result = Result.IO;
            try (Response response = request(warmClient, url, range, probe)) {
                headMs = took(start);
                status = response.code();
                result = status == 206 ? Result.RANGE_MISMATCH : Result.HTTP_STATUS;
                if (!matches(response, bounds, index.fileLength)) return null;
                byte[] bytes = readExact(response, (int) (bounds[1] - bounds[0] + 1));
                result = bytes == null ? Result.BODY_MISMATCH : Result.VALID;
                if (bytes != null) {
                    size = bytes.length;
                    if (diagnostics != null) diagnostics.upstream(track, size, took(start));
                }
                return bytes;
            } catch (java.io.InterruptedIOException e) {
                result = Thread.currentThread().isInterrupted() ? Result.CANCELLED : Result.TIMEOUT;
                return null;
            } catch (IOException unavailable) {
                return null;
            } finally {
                info(track, IndexEvent.WARM, result, status, headMs, took(start), size);
            }
        }));
    }

    private static long took(long startNs) {
        return TimeUnit.NANOSECONDS.toMillis(System.nanoTime() - startNs);
    }

    private void info(Track track, IndexEvent event, Result result, int status, long duration, int size) {
        info(track, event, result, status, -1, duration, size);
    }

    private void info(Track track, IndexEvent event, Result result, int status, long headMs, long duration, int size) {
        info(track, event, result, status, headMs, duration, size, null);
    }

    private synchronized void info(Track track, IndexEvent event, Result result, int status, long headMs,
                                   long duration, int size, DashSegmentIndex.Failure detail) {
        Trace trace = new Trace(track, event, result, status, headMs, duration, size, detail);
        if (diagnostics != null) trace.log(diagnostics);
        else if (earlyTraces.size() < 8) earlyTraces.add(trace);
    }

    private static Response request(OkHttpClient client, HttpUrl url, String range, Probe probe)
            throws IOException {
        Request.Builder request = new Request.Builder().url(url)
                .header("Accept-Encoding", "identity").header("Range", range);
        for (Map.Entry<String, String> h : PlayerApi.mediaHeadersFor(url.toString()).entrySet())
            request.header(h.getKey(), h.getValue());
        return probe.execute(client.newCall(request.build()));
    }

    private static byte[] readExact(Response response, int length) throws IOException {
        // Reject short and oversized bodies, even if HTTP framing lies about Content-Length.
        okio.BufferedSource source = response.body().source();
        if (!source.request(length) || source.request(length + 1L)) return null;
        return source.readByteArray(length);
    }

    static long[] bounds(String range) {
        if (range == null || range.length() > 45) return null;
        Matcher m = REQUEST.matcher(range);
        if (!m.matches()) return null;
        try {
            long from = Long.parseLong(m.group(1)), to = Long.parseLong(m.group(2));
            return to >= from && to < Long.MAX_VALUE ? new long[]{from, to} : null;
        } catch (NumberFormatException invalid) {
            return null;
        }
    }

    static boolean matches(Response response, long[] bounds, long expectedTotal) {
        ReturnedRange parsed = ReturnedRange.parse(response);
        return parsed != null && parsed.start == bounds[0] && parsed.end == bounds[1]
                && parsed.total == expectedTotal;
    }

    private void log(Stage stage, int value) {
        if (diagnostics != null) diagnostics.stage(stage, value);
    }

    boolean usingIndex() { return manifest != null; }

    void finishWarmup() {
        Warm v = videoWarm, a = audioWarm;
        videoWarm = null;
        audioWarm = null;
        if (v != null && !v.claimed.get()) cancel(v.future, v.probe);
        if (a != null && !a.claimed.get()) cancel(a.future, a.probe);
    }

    @Override public void close() {
        finishWarmup();
        cancel(videoTask, videoProbe);
        cancel(audioTask, audioProbe);
        workers.shutdownNow();
    }

    private static void cancel(Future<?> future, Probe probe) {
        if (!future.isDone()) {
            probe.cancel();
            future.cancel(true);
        }
    }

    private static final class Probe {
        private Call call;
        private boolean cancelled;

        Response execute(Call active) throws IOException {
            synchronized (this) {
                if (cancelled) throw new IOException("index request cancelled");
                call = active;
            }
            return active.execute();
        }

        synchronized void cancel() {
            cancelled = true;
            if (call != null) call.cancel();
        }
    }

    private static final class Warm {
        final String range;
        final Probe probe;
        final Future<byte[]> future;
        final java.util.concurrent.atomic.AtomicBoolean claimed = new java.util.concurrent.atomic.AtomicBoolean();

        Warm(String range, Probe probe, Future<byte[]> future) {
            this.range = range;
            this.probe = probe;
            this.future = future;
        }
    }

    private static final class ReturnedRange {
        final long start, end, total;

        ReturnedRange(long start, long end, long total) {
            this.start = start;
            this.end = end;
            this.total = total;
        }

        long length() { return end - start + 1; }

        static ReturnedRange parse(Response response) {
            if (response.code() != 206 || response.body() == null) return null;
            String encoding = response.header("Content-Encoding");
            if (encoding != null && !"identity".equalsIgnoreCase(encoding)) return null;
            String contentRange = response.header("Content-Range");
            if (contentRange == null || contentRange.length() > 66) return null;
            Matcher m = CONTENT.matcher(contentRange);
            if (!m.matches()) return null;
            try {
                long from = Long.parseLong(m.group(1)), to = Long.parseLong(m.group(2));
                long total = Long.parseLong(m.group(3));
                if (from > to || to >= total
                        || response.body().contentLength() != to - from + 1) return null;
                return new ReturnedRange(from, to, total);
            } catch (NumberFormatException invalid) {
                return null;
            }
        }
    }
}
