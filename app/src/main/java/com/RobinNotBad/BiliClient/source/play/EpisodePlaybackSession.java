package com.RobinNotBad.BiliClient.source.play;

import android.app.Activity;
import android.os.Handler;
import com.RobinNotBad.BiliClient.source.net.PlaybackRequestScope;
import android.os.Looper;
import android.os.SystemClock;

import com.RobinNotBad.BiliClient.source.SourceChannelHealth;
import com.RobinNotBad.BiliClient.source.SourceManager;
import com.RobinNotBad.BiliClient.source.ThirdPartySource;
import com.RobinNotBad.BiliClient.source.model.*;
import com.RobinNotBad.BiliClient.source.resolve.MediaResolver;
import com.RobinNotBad.BiliClient.source.resolve.MediaRule;
import com.RobinNotBad.BiliClient.source.resolve.WebViewSniffer;
import com.RobinNotBad.BiliClient.source.rule.RuleLimits;
import com.RobinNotBad.BiliClient.util.Logu;

import java.util.ArrayList;
import java.util.IdentityHashMap;
import java.util.List;
import java.util.Set;
import java.util.WeakHashMap;
import java.util.concurrent.Future;
import java.util.concurrent.RejectedExecutionException;

import static com.RobinNotBad.BiliClient.source.play.EpisodeAttemptQueue.*;

/** Android adapters around the episode coordinator. Main looper owns all state and UI delivery.
 * Resolver/manifest calls run off-main. Raw provider error strings never enter logs or notices. */
final class EpisodePlaybackSession {
    static final class Route {
        final SourceInfo source;
        final SourceSubject subject;
        final SourceChannel channel;
        final SourceEpisode ep;
        Route(SourceInfo source, SourceSubject subject, SourceChannel channel, SourceEpisode ep) {
            this.source = source; this.subject = subject; this.channel = channel; this.ep = ep;
        }
    }

    interface Sink {
        void status(String message);
        void ready(Route route, SourceMedia media, String url, long session);
        void failed(String message);
    }

    private static final WeakHashMap<Activity, EpisodePlaybackSession> owners = new WeakHashMap<>();
    private static final Handler main = new Handler(Looper.getMainLooper());
    private static final java.util.concurrent.atomic.AtomicLong sequence = new java.util.concurrent.atomic.AtomicLong();
    final long id = sequence.incrementAndGet();
    private final long selectionStart = now();
    private final Activity activity;
    private final long catalog = SourceManager.get().catalogGeneration();
    private final Sink sink;
    private final boolean resolveOnly;
    private final Set<String> exhausted;
    private final EpisodeAttemptQueue<Route> queue;
    private final IdentityHashMap<Ticket<Route>, Future<?>> workers = new IdentityHashMap<>();
    private final IdentityHashMap<Ticket<Route>, PlaybackRequestScope> scopes = new IdentityHashMap<>();
    private static final long PREPARE_RESERVE = 3000;
    private volatile boolean closed;
    private final java.util.HashMap<String, Failure> deniedProviders = new java.util.HashMap<>();
    private final IdentityHashMap<Ticket<Route>, java.util.ArrayDeque<SourceMedia>> alternatives = new IdentityHashMap<>();
    private int attempts, verifiedCacheHits, warmHits, samePageFallbacks;
    private boolean sniffUsed;
    private Runnable cancelWeb;
    private final int width;
    private final Runnable expire = this::timeout;


    private EpisodePlaybackSession(Activity activity, List<Route> routes, boolean auto, boolean resolveOnly,
                                   Set<String> exhausted, Failure unavailable, Sink sink) {
        this.activity = activity;
        this.resolveOnly = resolveOnly;
        this.sink = sink;
        this.exhausted = exhausted;
        this.width = auto ? 2 : 1;
        this.queue = new EpisodeAttemptQueue<>(routes, now(), RuleLimits.RESOLVE_TIMEOUT_MS);
        if (routes.isEmpty()) queue.record(unavailable);
    }

    static void begin(Activity activity, List<Route> routes, boolean auto, boolean resolveOnly,
                      Set<String> exhausted, Failure unavailable, Sink sink) {
        if (Looper.myLooper() != Looper.getMainLooper()) {
            main.post(() -> begin(activity, routes, auto, resolveOnly, exhausted, unavailable, sink));
            return;
        }
        if (activity == null || activity.isFinishing() || activity.isDestroyed()) return;
        cancel(activity);
        EpisodePlaybackSession s = new EpisodePlaybackSession(activity, routes, auto, resolveOnly, exhausted, unavailable, sink);
        owners.put(activity, s);
        main.postDelayed(s.expire, RuleLimits.RESOLVE_TIMEOUT_MS);
        // Do not race the user’s manually selected route. Fall back only after it fails.
        s.pump();
    }

    static void cancel(Activity activity) {
        EpisodePlaybackSession old = owners.remove(activity);
        if (old != null) old.close();
    }

    private static long now() { return SystemClock.elapsedRealtime(); }
    private boolean current() {
        if (closed) return false;
        if (activity.isFinishing() || activity.isDestroyed() || owners.get(activity) != this) {
            close(); return false;
        }
        if (catalog != SourceManager.get().catalogGeneration()) {
            close();
            sink.failed("来源设置已变化，请重新选集");
            return false;
        }
        if (queue.expired(now())) { timeout(); return false; }
        return true;
    }
    private void timeout() {
        if (closed) return;
        boolean deliver = owners.get(activity) == this && !activity.isFinishing() && !activity.isDestroyed();
        queue.record(Failure.TIMEOUT);
        close();
        if (deliver) sink.failed(queue.explanation());
    }
    private void close() {
        if (closed) return;
        closed = true;
        Logu.w("third-session", "session=" + id + " stage=summary attempts=" + attempts
                + " verified_hits=" + verifiedCacheHits + " warm_hits=" + warmHits
                + " declared_fallbacks=" + samePageFallbacks + " web=" + sniffUsed
                + " elapsed_ms=" + Math.max(0L, now() - selectionStart));
        if (owners.get(activity) == this) owners.remove(activity);
        queue.stop();

        main.removeCallbacks(expire);
        if (cancelWeb != null) { cancelWeb.run(); cancelWeb = null; }
        for (PlaybackRequestScope s : scopes.values()) s.cancel();
        scopes.clear();
        for (Future<?> task : workers.values()) task.cancel(true);
        workers.clear();
    }
    private void trace(Ticket<Route> t, String stage, String result) {
        Logu.w("third-session", "session=" + id + " route=" + (t.index + 1) + " stage=" + stage + " result=" + result);
    }
    private void pump() {
        if (!current()) return;
        Ticket<Route> t;
        while ((t = queue.take(now(), width)) != null) {
            final Ticket<Route> job = t;
            Failure denied = deniedProviders.get(job.target.source.id);
            if (denied != null) {
                queue.fail(job, denied, now());
                if (exhausted != null) exhausted.add(job.target.channel.id);
                continue;
            }
            attempts++;
            trace(job, "resolve", "start");
            sink.status("正在解析线路 " + (job.index + 1) + "/" + queue.count());
            submit(job, () -> resolve(job, true));
        }
        if (!closed && queue.done()) {
            close();
            sink.failed(queue.explanation());
        }
    }

    private void submit(Ticket<Route> t, Runnable work) {
        try {
            long budget = queue.remaining(now(), t.stage == Stage.RESOLVE && !resolveOnly ? PREPARE_RESERVE : 0);
            if (budget == 0) { main.post(() -> failed(t, Failure.TIMEOUT)); return; }
            PlaybackRequestScope scope = new PlaybackRequestScope(budget, false);
            scopes.put(t, scope);
            workers.put(t, SourceManager.get().playbackPool().submit(() -> scope.run(() -> {
                if (closed || Thread.currentThread().isInterrupted()) return;
                try { work.run(); }
                catch (RuntimeException ex) { main.post(() -> failed(t, Failure.PREPARATION)); }
            })));
        } catch (RejectedExecutionException ex) {
            main.post(() -> failed(t, Failure.NETWORK));
        }
    }

    private void resolve(Ticket<Route> t, boolean useCache) {
        Route r = t.target;
        SourceManager manager = SourceManager.get();
        SourceMedia cached = useCache ? manager.takeMedia(r.source.id, r.ep.pageUrl) : null;
        if (cached != null && !cached.isExpired()) {
            main.post(() -> { if (!closed) verifiedCacheHits++; resolved(t, cached, true); }); return;
        }
        SourceMedia warm = useCache ? NextEpisodeWarmup.take(catalog, r) : null;
        if (warm != null) { main.post(() -> { if (!closed) warmHits++; resolved(t, warm, true); }); return; }
        ThirdPartySource src = manager.newSource(r.source);
        if (src == null) { main.post(() -> failed(t, Failure.UNSUPPORTED)); return; }
        src.setCancelSignal(() -> closed || Thread.currentThread().isInterrupted());
        MediaResolver.Outcome outcome = MediaResolver.resolve(r.source, src, r.subject, r.channel, r.ep);
        main.post(() -> {
            if (!current() || !queue.live(t, Stage.RESOLVE, now())) return;
            workers.remove(t);
            if (outcome.media != null) {
                if (!outcome.alternates.isEmpty()) alternatives.put(t, new java.util.ArrayDeque<>(outcome.alternates));
                resolved(t, outcome.media, false); return;
            }
            if (outcome.needWebView) {
                // This budget belongs to the selection, never to the provider's health.
                if (!manager.sniffEnabled()) { failed(t, Failure.WEB_DISABLED); return; }
                if (sniffUsed) { failed(t, Failure.WEB_BUDGET); return; }
                if (!WebViewSniffer.available()) { failed(t, Failure.WEB_UNAVAILABLE); return; }
                long webBudget = Math.min(RuleLimits.SNIFF_TIMEOUT_MS, queue.remaining(now(), resolveOnly ? 0 : PREPARE_RESERVE));
                if (webBudget <= 0) { failed(t, Failure.TIMEOUT); return; }
                sniffUsed = true;
                final MediaRule rule = src.mediaRule();
                final String page = outcome.nestedUrls.isEmpty() ? r.ep.pageUrl : outcome.nestedUrls.get(0);
                trace(t, "resolve", "webview");
                cancelWeb = WebViewSniffer.start(activity, page, rule,
                        rule == null ? "" : rule.playPageUserAgent(), "",
                        webBudget, new WebViewSniffer.Callback() {
                            public void onFound(String url) {
                                if (!current() || !queue.live(t, Stage.RESOLVE, now())) return;
                                SourceMedia media = MediaResolver.fromUrl(r.source, r.subject, r.ep, url, rule);
                                if (media == null) failed(t, Failure.WEB_EMPTY);
                                else resolved(t, media, false);
                            }
                            public void onFail(WebViewSniffer.Error error) {
                                switch (error) {
                                    case DENIED: failed(t, Failure.DENIED); break;
                                    case RATE_LIMIT: failed(t, Failure.RATE_LIMIT); break;
                                    case NOT_FOUND: failed(t, Failure.NOT_FOUND); break;
                                    case NO_MATCH: failed(t, Failure.WEB_EMPTY); break;
                                    case INVALID_PAGE: failed(t, Failure.UNSUPPORTED); break;
                                    case LOAD_FAILED: failed(t, Failure.NETWORK); break;
                                    default: failed(t, Failure.WEB_UNAVAILABLE);
                                }
                            }
                        });
                return;
            }
            failed(t, classify(outcome));
        });
    }
    static Failure classify(MediaResolver.Outcome out) {
        if (out.httpStatus == 401 || out.httpStatus == 402 || out.httpStatus == 403 || out.httpStatus == 407 || out.httpStatus == 451 || out.httpStatus == 468) return Failure.DENIED;
        if (out.httpStatus == 429) return Failure.RATE_LIMIT;
        if (out.httpStatus == 404 || out.httpStatus == 410) return Failure.NOT_FOUND;
        if (out.httpStatus >= 400 || out.errorKind == SourceException.Kind.NETWORK) return Failure.NETWORK;
        if (out.errorKind == SourceException.Kind.CONFIG || out.errorKind == SourceException.Kind.UNSUPPORTED) return Failure.UNSUPPORTED;
        return Failure.NO_MEDIA;
    }
    private void resolved(Ticket<Route> t, SourceMedia media, boolean cached) {
        if (!current() || media == null) return;
        Failure denied = deniedProviders.get(t.target.source.id);
        if (denied != null) { failed(t, denied); return; }
        if (!queue.prepare(t, now())) return;
        workers.remove(t);
        if (cached) trace(t, "cache", "hit");
        trace(t, "resolve", "found");
        if (resolveOnly) { ready(t, media, media.mediaUrl); return; }
        prepareOne(t, media, cached);
    }
    private void prepareOne(Ticket<Route> t, SourceMedia media, boolean cached) {
        trace(t, "prepare", "start");
        submit(t, () -> {
            try {
                String prepared = LocalHlsProxy.get().prepare(media.mediaUrl, media.mimeType, media.headers, id, t.index + 1);
                main.post(() -> ready(t, media, prepared));
            } catch (LocalHlsProxy.PreparationException e) {
                Failure why = "denied".equals(e.reason) ? Failure.DENIED
                        : "rate_limited".equals(e.reason) ? Failure.RATE_LIMIT
                        : "timeout".equals(e.reason) ? Failure.TIMEOUT
                        : "unsupported_media".equals(e.reason) ? Failure.UNSUPPORTED
                        : "invalid_playlist".equals(e.reason) ? Failure.INVALID_MANIFEST
                        : "not_found".equals(e.reason) ? Failure.NOT_FOUND
                        : "dns".equals(e.reason) || "connect".equals(e.reason) ? Failure.NETWORK
                        : Failure.PREPARATION;
                main.post(() -> {
                    if (!current()) return;
                    Failure blocked = deniedProviders.get(t.target.source.id);
                    if (blocked != null) { failed(t, blocked); return; }
                    // takeMedia already removed the stale entry. Do not consume another cached
                    // descriptor or extend the session budget when refreshing this route.
                    java.util.ArrayDeque<SourceMedia> rest = alternatives.get(t);
                    if (queue.live(t, Stage.PREPARE, now()) && rest != null && !rest.isEmpty()
                            && ((why == Failure.NOT_FOUND && e.stage == LocalHlsProxy.Stage.root_http)
                            || (why == Failure.INVALID_MANIFEST && (e.stage == LocalHlsProxy.Stage.root_body
                                || e.stage == LocalHlsProxy.Stage.root_playlist)))) {
                        samePageFallbacks++;
                        trace(t, "prepare", "declared_fallback");
                        prepareOne(t, rest.removeFirst(), false); return;
                    }
                    if (queue.refresh(t, cached, e.stage == LocalHlsProxy.Stage.root_http, e.httpStatus, now())) {
                        trace(t, "cache", "refresh");
                        submit(t, () -> resolve(t, false));
                    } else failed(t, why);
                });
            }
        });
    }

    private void ready(Ticket<Route> t, SourceMedia media, String url) {
        if (!current()) { if (!resolveOnly) LocalHlsProxy.get().discard(url); return; }
        Failure denied = deniedProviders.get(t.target.source.id);
        if (denied != null || !queue.win(t, now())) {
            if (!resolveOnly) LocalHlsProxy.get().discard(url);
            if (denied != null) failed(t, denied);
            return;
        }
        workers.remove(t);
        trace(t, "prepare", resolveOnly ? "descriptor" : "ready");
        close(); // no stale resolver, WebView, or UI callback can publish after this point
        if (!resolveOnly) ThirdPartyPlayback.rememberPending(id, catalog, t.target, media, selectionStart);
        sink.ready(t.target, media, url, id); // first frame is reported by the player, not here
    }
    private void failed(Ticket<Route> t, Failure failure) {
        if (!current() || !queue.fail(t, failure, now())) return;
        workers.remove(t);
        scopes.remove(t);
        if (failure == Failure.DENIED || failure == Failure.RATE_LIMIT) deniedProviders.put(t.target.source.id, failure);
        trace(t, "attempt", failure.name());
        if (exhausted != null) exhausted.add(t.target.channel.id);
        if (failure.countsAgainstRoute())
            SourceChannelHealth.get().noteResolveFailure(t.target.channel.id);
        pump();
    }
}
