package com.RobinNotBad.BiliClient.service;

import com.RobinNotBad.BiliClient.api.PlayerApi;
import com.RobinNotBad.BiliClient.util.PlaybackStartupDiagnostics;
import com.RobinNotBad.BiliClient.util.PlaybackStartupDiagnostics.Stage;
import com.RobinNotBad.BiliClient.util.PlaybackStartupDiagnostics.Track;

import java.io.Closeable;
import java.io.IOException;
import java.util.Map;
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
    private final long targetMs, durationMs, deadlineNs;
    private final PlaybackStartupDiagnostics diagnostics;
    private final Future<DashSegmentIndex> videoTask, audioTask;
    private final Probe videoProbe = new Probe(), audioProbe = new Probe();
    private volatile DashSegmentIndex videoIndex, audioIndex;
    private volatile Warm videoWarm, audioWarm;
    private boolean resolved;
    private volatile String manifest;

    DashIndexedResume(OkHttpClient client, HttpUrl video, HttpUrl audio, long durationMs,
                      long targetMs, PlaybackStartupDiagnostics diagnostics) {
        indexClient = client.newBuilder().callTimeout(INDEX_BUDGET_MS, TimeUnit.MILLISECONDS).build();
        warmClient = client.newBuilder().callTimeout(WARM_BUDGET_MS, TimeUnit.MILLISECONDS).build();
        this.videoUrl = video;
        this.audioUrl = audio;
        this.targetMs = targetMs;
        this.durationMs = durationMs;
        this.diagnostics = diagnostics;
        deadlineNs = System.nanoTime() + TimeUnit.MILLISECONDS.toNanos(INDEX_BUDGET_MS);
        videoTask = workers.submit(() -> index(videoUrl, videoProbe));
        audioTask = workers.submit(() -> index(audioUrl, audioProbe));
        log(Stage.DASH_INDEX_PROBE, 0);
    }

    synchronized String manifest(String base) {
        if (resolved) return manifest;
        resolved = true;
        try {
            DashSegmentIndex v = remaining(videoTask);
            DashSegmentIndex a = remaining(audioTask);
            String indexed = DashSegmentIndex.build(base, durationMs, targetMs, v, a, 1000000, 192000);
            if (indexed != null && !workers.isShutdown()) {
                videoIndex = v;
                audioIndex = a;
                videoWarm = warm(videoUrl, v, MAX_VIDEO_BYTES, Track.VIDEO);
                audioWarm = warm(audioUrl, a, MAX_AUDIO_BYTES, Track.AUDIO);
                manifest = indexed;
                log(Stage.DASH_INDEX_READY, 1);
            }
        } catch (InterruptedException stop) {
            Thread.currentThread().interrupt();
        } catch (ExecutionException | TimeoutException | java.util.concurrent.RejectedExecutionException
                 | java.util.concurrent.CancellationException ignored) {
            // The ordinary single-file representations remain available.
        } finally {
            cancel(videoTask, videoProbe);
            cancel(audioTask, audioProbe);
            if (manifest == null) log(Stage.DASH_INDEX_FALLBACK, 0);
        }
        return manifest;
    }

    private DashSegmentIndex remaining(Future<DashSegmentIndex> future)
            throws ExecutionException, InterruptedException, TimeoutException {
        return future.get(Math.max(0, deadlineNs - System.nanoTime()), TimeUnit.NANOSECONDS);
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

    private DashSegmentIndex index(HttpUrl url, Probe probe) {
        long end = DashSegmentIndex.MAX_PREFIX_BYTES - 1L;
        try (Response response = request(indexClient, url, "bytes=0-" + end, probe)) {
            ReturnedRange r = ReturnedRange.parse(response);
            if (r == null || r.start != 0 || Math.min(end, r.total - 1) != r.end) return null;
            byte[] bytes = readExact(response, (int) r.length());
            return bytes == null ? null : DashSegmentIndex.parsePrefix(bytes, r.total);
        } catch (IOException unavailable) {
            return null;
        }
    }

    private Warm warm(HttpUrl url, DashSegmentIndex index, int limit, Track track) {
        String range = index.rangeFor(targetMs);
        long[] bounds = bounds(range);
        if (bounds == null || bounds[1] - bounds[0] >= limit) return null;
        log(Stage.DASH_INDEX_PREFETCH, track.ordinal());
        Probe probe = new Probe();
        return new Warm(range, probe, workers.submit(() -> {
            long started = diagnostics == null ? 0 : diagnostics.elapsed();
            try (Response response = request(warmClient, url, range, probe)) {
                if (!matches(response, bounds, index.fileLength)) return null;
                byte[] bytes = readExact(response, (int) (bounds[1] - bounds[0] + 1));
                if (bytes != null && diagnostics != null)
                    diagnostics.upstream(track, bytes.length, diagnostics.elapsed() - started);
                return bytes;
            } catch (IOException unavailable) {
                return null;
            }
        }));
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
