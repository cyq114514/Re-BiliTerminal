package com.RobinNotBad.BiliClient.source.play;

import android.content.Context;
import android.content.Intent;
import android.content.IntentFilter;
import android.net.ConnectivityManager;
import android.net.NetworkInfo;
import android.os.BatteryManager;
import android.os.Build;
import android.os.PowerManager;
import android.os.SystemClock;

import com.RobinNotBad.BiliClient.source.SourceManager;
import com.RobinNotBad.BiliClient.source.ThirdPartySource;
import com.RobinNotBad.BiliClient.source.model.SourceEpisode;
import com.RobinNotBad.BiliClient.source.model.SourceMedia;
import com.RobinNotBad.BiliClient.source.net.PlaybackRequestScope;
import com.RobinNotBad.BiliClient.source.resolve.MediaResolver;
import com.RobinNotBad.BiliClient.util.Logu;
import java.util.concurrent.Future;
import java.util.concurrent.ThreadPoolExecutor;

/** At most one best-effort metadata request on a spare worker. No WebView, manifest preparation or player. */
public final class NextEpisodeWarmup {
    private static final long TTL_MS = 180_000L;
    private static long owner, generation, until;
    private static EpisodePlaybackSession.Route target, candidate;
    private static SourceMedia media;
    private static boolean attempted;
    private static Future<?> task;
    private static PlaybackRequestScope scope;
    private NextEpisodeWarmup() {}

    static synchronized void rendered(long id, long catalog, EpisodePlaybackSession.Route r) {
        stop();
        owner = id; generation = catalog; attempted = false;
        media = null; candidate = null; target = null;
        if (r.ep.sort <= 0) return;
        // Only the unique following numbered episode of the line that actually rendered.
        for (SourceEpisode ep : r.channel.episodes) {
            if (ep != null && ep.sort == r.ep.sort + 1 && r.channel.id.equals(ep.channelId)) {
                if (target != null) { target = null; return; }
                target = new EpisodePlaybackSession.Route(r.source, r.subject, r.channel, ep);
            }
        }
    }

    public static synchronized void progress(Context ctx, long id, long position, long duration) {
        if (owner != id || target == null || attempted || !WarmupPolicy.eligibleProgress(position, duration)
                || generation != SourceManager.get().catalogGeneration()) return;
        ThreadPoolExecutor pool = (ThreadPoolExecutor) SourceManager.get().pool();
        if (pool.getActiveCount() >= 3 || !pool.getQueue().isEmpty()) return;
        Context app = ctx.getApplicationContext();
        EpisodePlaybackSession.Route next = target;
        PlaybackRequestScope guard = new PlaybackRequestScope(3500, true);
        scope = guard; attempted = true;
        task = pool.submit(() -> guard.run(() -> {
            try {
                if (!allowed(app)) return;
                synchronized (NextEpisodeWarmup.class) {
                    if (owner != id || scope != guard || generation != SourceManager.get().catalogGeneration()) return;
                }
                ThirdPartySource src = SourceManager.get().newSource(next.source);
                if (src == null) return;
                MediaResolver.Outcome out = MediaResolver.resolve(next.source, src, next.subject, next.channel, next.ep);
                if (out.media == null || out.media.isExpired() || !allowed(app)) return;
                synchronized (NextEpisodeWarmup.class) {
                    if (owner != id || scope != guard || generation != SourceManager.get().catalogGeneration()) return;
                    media = out.media; candidate = next; until = SystemClock.elapsedRealtime() + TTL_MS;
                }
                Logu.d("third-session", "stage=next_metadata result=prepared_unverified");
            } catch (RuntimeException ignored) {
                Logu.d("third-session", "stage=next_metadata result=unavailable");
            } finally {
                synchronized (NextEpisodeWarmup.class) {
                    if (scope == guard) { task = null; scope = null; }
                }
            }
        }));
    }
    @SuppressWarnings("deprecation")
    private static boolean allowed(Context context) {
        ConnectivityManager cm = (ConnectivityManager) context.getSystemService(Context.CONNECTIVITY_SERVICE);
        NetworkInfo info = cm == null ? null : cm.getActiveNetworkInfo();
        if (info == null || !info.isConnected() || info.getType() != ConnectivityManager.TYPE_WIFI
                || cm.isActiveNetworkMetered()) return false;
        PowerManager p = (PowerManager) context.getSystemService(Context.POWER_SERVICE);
        if (p == null || (Build.VERSION.SDK_INT >= 21 && p.isPowerSaveMode())) return false;
        Intent battery = context.registerReceiver(null, new IntentFilter(Intent.ACTION_BATTERY_CHANGED));
        return battery != null && WarmupPolicy.healthyBattery(battery.getIntExtra(BatteryManager.EXTRA_LEVEL, -1),
                battery.getIntExtra(BatteryManager.EXTRA_SCALE, 0));
    }
    static synchronized SourceMedia take(long catalog, EpisodePlaybackSession.Route r) {
        if (media == null) return null;
        if (generation != catalog || SystemClock.elapsedRealtime() >= until || media.isExpired()) {
            media = null; candidate = null; return null;
        }
        if (!candidate.source.id.equals(r.source.id) || !candidate.channel.id.equals(r.channel.id)
                || !candidate.ep.id().equals(r.ep.id()) || !candidate.ep.pageUrl.equals(r.ep.pageUrl)) return null;
        SourceMedia hit = media; candidate = null; media = null;
        Logu.d("third-session", "stage=next_metadata result=hit"); return hit;
    }
    private static void stop() {
        if (scope != null) scope.cancel();
        if (task != null) task.cancel(true);
        task = null; scope = null;
    }
    public static synchronized void pause(long id) { if (owner == id) stop(); }
    public static synchronized void exit(long id) {
        if (owner == id) { stop(); owner = 0; target = null; }
        // A completed descriptor is separate from the rendered cache and can be consumed only once.
    }
}
