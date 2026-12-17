package com.RobinNotBad.BiliClient.service;

import com.RobinNotBad.BiliClient.api.PlayerApi;
import com.RobinNotBad.BiliClient.util.Logu;
import com.RobinNotBad.BiliClient.util.NetWorkUtil;

import java.io.Closeable;
import java.io.IOException;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Set;
import java.util.concurrent.ArrayBlockingQueue;
import java.util.concurrent.BlockingQueue;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.RejectedExecutionException;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.ScheduledFuture;
import java.util.concurrent.ThreadPoolExecutor;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;

import okhttp3.Call;
import okhttp3.HttpUrl;
import okhttp3.OkHttpClient;
import okhttp3.Protocol;
import okhttp3.Request;
import okhttp3.Response;

/**
 * Preserve IJK's original MPD and byte seeks. The two candidate lists belong to one
 * selected representation each (PlayerApi.selectPlaybackTracks). Never splice bodies,
 * predict video offsets or treat an arbitrary nonzero Range as a seek.
 */
final class DashResumeTransport implements Closeable {
    static final long HEDGE_MS = 450;
    // The slow W527 video waits reached 7s. Do not discard the pending audio at 4s,
    // but also never leave it alive for a session if the player chooses another path.
    static final long WARM_TTL_MS = 9_000;
    static final long FIRST_BYTE_BUDGET_MS = 10_000 + HEDGE_MS;
    private static final ScheduledExecutorService EXPIRY = Executors.newSingleThreadScheduledExecutor(r -> {
        Thread thread = new Thread(r, "dash-warm-expiry");
        thread.setDaemon(true);
        return thread;
    });

    // SSL InputStream.close() can discard unread HTTP/1.1 bytes. Never run it or
    // transport cancellation on Android's caller/expiry thread. This pool outlives
    // playback probes; at most one pending-warm job and one active batch per proxy.
    private static final ExecutorService CLEANUP = Executors.newFixedThreadPool(2, r -> {
        Thread thread = new Thread(r, "dash-response-cleanup");
        thread.setDaemon(true);
        return thread;
    });

    private final OkHttpClient client;
    private final List<HttpUrl> video, audio;
    private final long duration;
    private final AtomicBoolean videoConnected = new AtomicBoolean(), audioConnected = new AtomicBoolean();
    private final Set<Transfer> active = Collections.newSetFromMap(new ConcurrentHashMap<>());
    private final ThreadPoolExecutor probes = new ThreadPoolExecutor(4, 4, 5, TimeUnit.SECONDS,
            new ArrayBlockingQueue<>(4));
    private volatile boolean closed;
    volatile DashPlaybackProxy.ResumeTrace trace;

    private static final class Opening {
        final long total;
        final String etag;
        final boolean h2;
        final DashAudioSeekHint hint;
        boolean footerProbe;
        Opening(long total, Response response, boolean sound) {
            this.total = total;
            etag = strongTag(response);
            h2 = response.protocol() == Protocol.HTTP_2;
            hint = sound ? new DashAudioSeekHint() : null;
        }

        // MOV may read the 4-byte mfra pointer and return to the first moof in
        // the header (1780/1844 in the fork fixture). These are not resume media.
        boolean isMediaOffset(long offset) {
            if (offset <= 0 || offset >= total) return false;
            if (offset == total - 4) {
                footerProbe = true;
                return false;
            }
            return !footerProbe || offset >= 4096;
        }
    }

    // Accessed under this transport's monitor. A new opening gets a fresh hint;
    // prefix bytes from different responses are never concatenated.
    private Opening videoOpening, audioOpening;
    private long targetMs, armedAt;
    private boolean armedOnce, usedVideo, usedAudio;
    private Transfer pending;
    private ScheduledFuture<?> expiry;

    DashResumeTransport(OkHttpClient client, List<HttpUrl> video, List<HttpUrl> audio, long duration) {
        this.client = client;
        this.video = video;
        this.audio = audio;
        this.duration = duration;
        probes.allowCoreThreadTimeOut(true);
    }

    synchronized void arm(long target) {
        if (closed || armedOnce || audio == null || audio.isEmpty() || video.isEmpty()
                || target < 60_000 || (duration > 0 && duration - target <= 10_000)) return;
        armedOnce = true;
        targetMs = target;
        armedAt = System.nanoTime();
        event("arm", "both", -1, -1, -1, -1, 0);
    }

    void disarm() {
        Transfer unused;
        synchronized (this) {
            if (targetMs == 0) return;
            targetMs = 0;
            unused = detachWarm();
        }
        if (unused != null) unused.cancelLater();
        event("disarm", "both", -1, -1, -1, -1, since(armedAt));
    }

    private Transfer detachWarm() {
        Transfer old = pending;
        pending = null;
        if (expiry != null) expiry.cancel(false);
        expiry = null;
        return old;
    }

    private void expire(Transfer tentative) {
        synchronized (this) {
            if (pending != tentative) return;
            detachWarm();
        }
        tentative.log("expire", -1);
        tentative.cancelLater();
    }

    // An unread HTTP/2 body can consume OkHttp 3.12's entire shared 16 MiB
    // connection window and starve the video that must complete before adoption.
    // Negotiate HTTP/1.1 for this single speculative GET, preserving TLS checks;
    // skip speculation on explicitly H2-only clients. Normal GETs are unchanged.
    static OkHttpClient warmClient(OkHttpClient source) {
        if (!source.protocols().contains(Protocol.HTTP_1_1)) return null;
        if (source.protocols().size() == 1) return source;
        return source.newBuilder().protocols(Collections.singletonList(Protocol.HTTP_1_1)).build();
    }

    private void preopenAudio() {
        if (usedAudio || audioOpening == null || pending != null) return;
        long offset = audioOpening.hint.offset(targetMs, duration, audioOpening.total);
        if (offset <= 0 || offset >= audioOpening.total) {
            event("miss", "audio", offset, audioOpening.total, -1, -1, 0);
            return;
        }
        OkHttpClient warmClient = warmClient(client);
        if (warmClient == null) return;
        Transfer warm = new Transfer(audio, "bytes=" + offset + "-", audioOpening, 0,
                new ArrayBlockingQueue<>(2), warmClient);
        pending = warm;
        warm.log("warm", -1);
        try {
            probes.execute(warm);
            expiry = EXPIRY.schedule(() -> expire(warm), WARM_TTL_MS, TimeUnit.MILLISECONDS);
        } catch (RejectedExecutionException stopped) {
            detachWarm();
            warm.cancelLater();
        }
    }

    Transfer open(List<HttpUrl> routes, String range) throws IOException {
        boolean sound = routes == audio;
        long offset = DashResumeRange.start(range);
        Transfer warm = null;
        Opening seek = null;
        synchronized (this) {
            if (closed) return null;
            Opening known = sound ? audioOpening : videoOpening;
            if (known != null && known.isMediaOffset(offset) && targetMs > 0
                    && since(armedAt) <= 25_000 && !(sound ? usedAudio : usedVideo)) {
                seek = known;
                if (sound) {
                    usedAudio = true;
                    warm = detachWarm();
                } else {
                    usedVideo = true;
                    preopenAudio();
                }
            }
        }
        if (seek != null) {
            event("range", sound ? "audio" : "video", offset, seek.total, -1, -1, since(armedAt));
            if (warm != null) {
                if (warm.opening == seek && warm.range.equals(range)) {
                    // A speculative failure must not exhaust a route on a host
                    // where only the ordinary TLS/ALPN negotiation works.
                    warm.retrySerial = true;
                    warm.log("adopt", -1);
                } else {
                    warm.log("miss", -1);
                    warm.cancel();
                    warm = null;
                }
            }
            Transfer delivery = race(routes, range, seek, warm);
            return delivery != null && delivery.claim() ? delivery : null;
        }
        // Ordinary reads, non-startup seeks and single-file MP4 retain serial fallback.
        for (int i = 0; i < routes.size() && !closed; i++) {
            Transfer delivery = new Transfer(routes, range, null, i, null);
            delivery.run();
            if (delivery.claim()) {
                if (audio != null && (offset == 0 || range == null)) rememberOpening(delivery);
                return delivery;
            }
        }
        return null;
    }

    private synchronized void rememberOpening(Transfer delivery) {
        Response response = delivery.response;
        if (!unambiguous(response)) return;
        long length = response.body().contentLength();
        String encoding = response.header("Content-Encoding");
        if (encoding != null && !"identity".equalsIgnoreCase(encoding)) return;
        long total = response.code() == 206
                ? DashResumeRange.total(response.header("Content-Range"), 0, length)
                : response.code() == 200 && response.header("Content-Range") == null ? length : -1;
        if (total <= 0) return;
        boolean sound = delivery.routes == audio;
        Opening opening = new Opening(total, response, sound);
        if (sound) audioOpening = opening;
        else videoOpening = opening;
        delivery.hint = opening.hint;
        event("opening", delivery.track, 0, total, delivery.index, response.code(), since(delivery.start));
    }

    static int backupIndex(List<HttpUrl> routes) {
        if (routes.size() < 2) return -1;
        HttpUrl first = routes.get(0);
        for (int i = 1; i < routes.size(); i++) {
            HttpUrl candidate = routes.get(i);
            if (!candidate.host().equals(first.host())
                    && NetWorkUtil.isBilibiliHost(candidate.host())) return i;
        }
        for (int i = 1; i < routes.size(); i++)
            if (!routes.get(i).host().equals(first.host())) return i;
        return 1;
    }

    /** One primary, at most one staggered backup per track. No 0-byte probes. */
    private Transfer race(List<HttpUrl> routes, String range, Opening opening, Transfer warm) throws IOException {
        int alternate = backupIndex(routes);
        // A sole H2 origin may not support HTTP/1.1. Do not wait the entire
        // first-byte budget before giving its normal protocol a chance.
        if (alternate < 0 && warm != null && opening.h2) alternate = 0;
        BlockingQueue<Transfer> done = warm == null ? new ArrayBlockingQueue<>(2) : warm.done;
        Transfer primary = warm != null ? warm : new Transfer(routes, range, opening, 0, done);
        Transfer backup = null, winner = null;
        long requested = System.nanoTime();
        try {
            if (warm == null) probes.execute(primary);
            Transfer first = done.poll(Math.max(0, HEDGE_MS - since(primary.start)), TimeUnit.MILLISECONDS);
            if (first != null && first.response != null) return winner = first;
            if (closed) return null;
            int waiting = first == null ? 1 : 0;
            if (alternate >= 0) {
                backup = new Transfer(routes, range, opening, alternate, done);
                backup.log("hedge", -1);
                probes.execute(backup);
                waiting++;
            }
            while (waiting-- > 0) {
                long remaining = FIRST_BYTE_BUDGET_MS - since(requested);
                Transfer next = done.poll(Math.max(0, remaining), TimeUnit.MILLISECONDS);
                if (next == null || closed) break;
                if (next.response != null) return winner = next;
            }
        } catch (InterruptedException interrupted) {
            Thread.currentThread().interrupt();
            throw new IOException("Interrupted during DASH startup");
        } catch (RejectedExecutionException stopped) {
            if (closed) return null;
            primary.retrySerial = true;
            if (backup != null) backup.retrySerial = true;
        } finally {
            if (winner != primary) primary.cancel();
            if (backup != null && winner != backup) backup.cancel();
            if (winner != null) winner.log("win", winner.responseCode);
        }
        // A correct CDN may cap open-ended ranges, omit Content-Length or have a
        // slower route. Retry a valid partial as a sole source, never as a race winner.
        for (int i = 0; i < routes.size() && !closed; i++) {
            Transfer attempted = i == alternate && backup != null ? backup : i == 0 ? primary : null;
            if (attempted != null && !attempted.retrySerial) continue;
            Transfer fallback = new Transfer(routes, range, opening, i, null);
            fallback.log("fallback", -1);
            fallback.run();
            if (fallback.response != null) return fallback;
        }
        return null;
    }

    private static long since(long start) {
        return TimeUnit.NANOSECONDS.toMillis(System.nanoTime() - start);
    }

    private static boolean unambiguous(Response r) {
        String type = r.header("Content-Type");
        return r.headers("Content-Range").size() <= 1 && r.headers("Content-Length").size() <= 1
                && r.headers("Content-Encoding").size() <= 1 && r.headers("ETag").size() <= 1
                && (type == null || !type.regionMatches(true, 0, "multipart/", 0, 10));
    }

    private static String strongTag(Response response) {
        String etag = response.header("ETag");
        return etag != null && etag.length() >= 2 && etag.startsWith("\"") && etag.endsWith("\"") ? etag : null;
    }

    private void event(String what, String track, long offset, long total, int index, int code, long ms) {
        DashPlaybackProxy.ResumeTrace listener = trace;
        if (listener != null) try {
            listener.event("event=" + what + " track=" + track + " offset=" + offset
                    + " total=" + total + " route=" + index + " code=" + code + " ms=" + ms);
        } catch (RuntimeException ignored) {
            // Diagnostics must not alter playback.
        }
    }

    /** Registered until the response body has been forwarded, not merely until execute() returns. */
    final class Transfer implements Runnable, Closeable {
        final List<HttpUrl> routes;
        final int index;
        final String range, track;
        final long offset, start = System.nanoTime();
        final Opening opening;
        final BlockingQueue<Transfer> done;
        private final OkHttpClient origin;
        private Call call;
        private boolean stopped, claimed;
        volatile boolean retrySerial;
        volatile Response response;
        private int responseCode;
        DashAudioSeekHint hint;

        Transfer(List<HttpUrl> routes, String range, Opening opening, int index, BlockingQueue<Transfer> done) {
            this(routes, range, opening, index, done, client);
        }

        Transfer(List<HttpUrl> routes, String range, Opening opening, int index, BlockingQueue<Transfer> done,
                 OkHttpClient origin) {
            this.origin = origin;
            this.routes = routes;
            this.index = index;
            this.range = range;
            this.opening = opening;
            this.done = done;
            track = routes == audio ? "audio" : "video";
            offset = DashResumeRange.start(range);
        }

        void log(String action, int code) {
            if (opening != null) event(action, track, offset, opening.total, index, code, since(start));
        }

        @Override public void run() {
            active.add(this);
            try {
                fetch();
            } catch (IOException | RuntimeException e) {
                log("fail", -1);
                if (!closed) Logu.w("ijk-proxy", track + " #" + index + " " + e.getClass().getSimpleName());
            } finally {
                if (response == null) active.remove(this);
                if (done != null) done.offer(this);
            }
        }

        private void fetch() throws IOException {
            HttpUrl url = routes.get(index);
            for (int hop = 0; hop <= 3; hop++) {
                if (closed) return;
                Request.Builder request = new Request.Builder().url(url);
                for (java.util.Map.Entry<String, String> h : PlayerApi.mediaHeadersFor(url.toString()).entrySet())
                    request.header(h.getKey(), h.getValue());
                request.header("Accept-Encoding", "identity");
                if (range != null && range.matches("bytes=[0-9]+-[0-9]*")) request.header("Range", range);
                synchronized (this) {
                    if (stopped || closed) return;
                    call = origin.newCall(request.build());
                }
                log("start", -1);
                Response received = call.execute();
                boolean transferred = false;
                try {
                    log("headers", received.code());
                    if (received.isRedirect()) {
                        String location = received.header("Location");
                        HttpUrl next = location == null ? null : url.resolve(location);
                        if (next == null || !next.isHttps() || !NetWorkUtil.isBilibiliHost(next.host())) return;
                        url = next;
                        continue;
                    }
                    if (!valid(received) || !received.body().source().request(1)) {
                        log("reject", received.code());
                        return;
                    }
                    synchronized (this) {
                        if (stopped || closed) return;
                        responseCode = received.code();
                        response = received;
                        transferred = true;
                    }
                    log("ready", received.code());
                    return;
                } finally {
                    if (!transferred) received.close();
                }
            }
        }

        private boolean valid(Response r) {
            if (r.body() == null) return false;
            if (opening == null) return r.code() == 200 || r.code() == 206;
            // A same-length response for another representation must not win.
            // A differing strong ETag vetoes the mirror, even if its path looks similar.
            if (!unambiguous(r)) return false;
            String tag = strongTag(r);
            if (opening.etag != null && tag != null && !opening.etag.equals(tag)) return false;
            long length = r.body().contentLength();
            if (!DashResumeRange.accepts(r.code(), r.header("Content-Range"), r.header("Content-Encoding"),
                    length, offset, opening.total)) return false;
            if (done != null && length != opening.total - offset) {
                retrySerial = true;
                return false;
            }
            return true;
        }

        synchronized boolean claim() {
            if (stopped || closed || response == null || claimed) return false;
            claimed = true;
            AtomicBoolean connected = routes == video ? videoConnected : audioConnected;
            if (connected.compareAndSet(false, true) || index > 0) {
                Logu.i("ijk-proxy", track + " #" + index + " HTTP " + response.code() + " ms=" + since(start));
            }
            return true;
        }

        // Taking ownership is atomic. A running fetch that has not yet published
        // its response will close its local body; a claimed reader closes its own.
        Runnable takeCancellation() {
            Call owner;
            Response discard;
            synchronized (this) {
                if (stopped) return null;
                stopped = true;
                owner = call;
                discard = claimed ? null : response;
                if (!claimed) response = null;
            }
            active.remove(this);
            if (owner == null && discard == null) return null;
            return () -> {
                try {
                    // Only Call.cancel() may interrupt a claimed body's reader.
                    if (owner != null) owner.cancel();
                } catch (RuntimeException failed) {
                    Logu.w("ijk-proxy", "cancel " + failed.getClass().getSimpleName());
                }
                releaseBody(discard);
            };
        }

        void cancel() { // already on an HTTP worker (race loser or mispredicted offset)
            Runnable cleanup = takeCancellation();
            if (cleanup != null) cleanup.run();
        }

        void cancelLater() {
            Runnable cleanup = takeCancellation();
            if (cleanup != null) CLEANUP.execute(cleanup);
        }

        @Override public void close() {
            Response body;
            synchronized (this) {
                stopped = true;
                body = response;
                response = null;
            }
            try { releaseBody(body); }
            finally { active.remove(this); }
        }
    }

    // Called by an HTTP worker or CLEANUP, never by disarm/close caller.
    private static void releaseBody(Response response) {
        if (response == null) return;
        try {
            response.close();
        } catch (RuntimeException failed) {
            // A custom response body or provider can throw during cleanup. The
            // remaining transfers in the same batch still have to be released.
            Logu.w("ijk-proxy", "close " + failed.getClass().getSimpleName());
        }
    }

    @Override public void close() {
        synchronized (this) {
            if (closed) return;
            closed = true;
        }
        disarm();
        probes.shutdownNow();
        // Four serving workers plus four probes bound this batch. Calls added
        // after closed=true cannot start. No dispatcher-wide or caller-thread I/O.
        List<Runnable> batch = new ArrayList<>(8);
        for (Transfer t : active) {
            Runnable cleanup = t.takeCancellation();
            if (cleanup != null) batch.add(cleanup);
        }
        if (!batch.isEmpty()) CLEANUP.execute(() -> {
            for (Runnable cleanup : batch) cleanup.run();
        });
    }
}
