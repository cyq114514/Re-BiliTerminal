package com.RobinNotBad.BiliClient.source.play;

import android.app.Activity;
import com.RobinNotBad.BiliClient.source.SourceChannelHealth;
import com.RobinNotBad.BiliClient.source.SourceManager;
import com.RobinNotBad.BiliClient.source.model.*;
import java.util.*;

/** Flattens matched per-provider targets into one bounded playback episode session.
 * No recursively restarted timers or separately-owned provider runners. */
public final class SourceAutoPlayback {
    public interface Callback { void onStatus(String text); void onStarted(); void onFailed(String reason); }
    public interface ResolveCallback {
        void onStatus(String text);
        void onResolved(SourceInfo info, SourceSubject subject, SourceChannel channel, SourceEpisode episode, SourceMedia media);
        void onFailed(String reason);
    }
    private SourceAutoPlayback() {}
    public static void start(Activity activity, AutoEpisode episode, String scope,
                             Set<String> exhausted, int position, Callback callback) {
        begin(activity, episode, scope, exhausted, position, callback, null);
    }
    public static void resolve(Activity activity, AutoEpisode episode, String scope, Set<String> exhausted,
                               ResolveCallback callback) {
        begin(activity, episode, scope, exhausted, 0, null, callback);
    }
    private static void begin(Activity a, AutoEpisode episode, String scope, Set<String> exhausted, int position,
                              Callback play, ResolveCallback download) {
        List<EpisodePlaybackSession.Route> plan = new ArrayList<>();
        Set<String> seen = new HashSet<>();
        if (episode != null) for (AutoEpisode.Target t : episode.targets) {
            if (t == null || t.info == null || t.subject == null || t.episode == null || t.channel == null || t.channel.id == null) continue;
            if (SourceChannelHealth.get().isBlocked(t.channel.id) || (exhausted != null && exhausted.contains(t.channel.id))) continue;
            String key = t.info.id + "|" + t.subject.key() + "|" + t.channel.id;
            if (seen.add(key)) plan.add(new EpisodePlaybackSession.Route(t.info, t.subject, t.channel, t.episode));
        }
        Collections.sort(plan, (l,r) -> {
            int c = Integer.compare(SourceManager.get().penalty(l.source.id), SourceManager.get().penalty(r.source.id));
            if (c != 0) return c;
            c = Integer.compare(l.source.tier, r.source.tier);
            if (c != 0) return c;
            return Long.compare(ThirdPartyPlayback.last(r.channel), ThirdPartyPlayback.last(l.channel));
        });
        EpisodeAttemptQueue.Failure no = episode == null || episode.targets.isEmpty() ? EpisodeAttemptQueue.Failure.NO_EPISODE
                : exhausted != null && !exhausted.isEmpty() ? EpisodeAttemptQueue.Failure.NO_ROUTE : EpisodeAttemptQueue.Failure.BLOCKED;
        EpisodePlaybackSession.begin(a, plan, true, download != null, exhausted, no, new EpisodePlaybackSession.Sink() {
            public void status(String msg) { if (play != null) play.onStatus(msg); else if (download != null) download.onStatus(msg); }
            public void failed(String msg) { if (play != null) play.onFailed(msg); else if (download != null) download.onFailed(msg); }
            public void ready(EpisodePlaybackSession.Route r, SourceMedia m, String url, long session) {
                if (download != null) download.onResolved(r.source, r.subject, r.channel, r.ep, m);
                else if (play != null) {
                    if (ThirdPartyPlayback.handoff(a, r, m, url, scope, true, position, session)) play.onStarted();
                    else play.onFailed(EpisodeAttemptQueue.Failure.OPEN.label);
                }
            }
        });
    }
}
