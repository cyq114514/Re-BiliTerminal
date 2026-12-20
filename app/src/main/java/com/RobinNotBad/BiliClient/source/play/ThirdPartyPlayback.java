package com.RobinNotBad.BiliClient.source.play;

import android.app.Activity;
import android.content.Intent;
import com.RobinNotBad.BiliClient.api.PlayerApi;
import com.RobinNotBad.BiliClient.model.PlayerData;
import com.RobinNotBad.BiliClient.source.SourceChannelHealth;
import com.RobinNotBad.BiliClient.source.SourcePreferenceStore;
import com.RobinNotBad.BiliClient.source.model.*;
import com.RobinNotBad.BiliClient.source.rule.RuleLimits;
import com.RobinNotBad.BiliClient.util.Logu;
import java.util.*;

/** Adapter between episode chooser, the shared session, downloads and the existing IJK player. */
public final class ThirdPartyPlayback {
    public static final int REQUEST_PLAY = 0x3B11;
    public interface Callback {
        void onStatus(String text);
        /** Handoff only. Not a first-frame signal. */
        void onStarted();
        void onFailed(String reason);
    }
    public interface ResolveCallback {
        void onStatus(String text);
        void onResolved(SourceChannel channel, SourceEpisode episode, SourceMedia media);
        void onFailed(String reason);
    }
    private ThirdPartyPlayback() {}

    // Local to this process. No URL is put in an Activity result, diagnostics, or persistent preferences.
    private static final LinkedHashMap<Long, Receipt> pending = new LinkedHashMap<>();
    private static final class Receipt {
        final long catalog, selectionStart;
        final EpisodePlaybackSession.Route route;
        final String source, page, channel;
        final SourceMedia media;
        Receipt(long catalog, EpisodePlaybackSession.Route r, SourceMedia media, long start) {
            this.selectionStart = start; this.route = r;
            this.catalog = catalog; this.source = r.source.id; this.page = r.ep.pageUrl;
            this.channel = r.channel.id; this.media = media;
        }
    }
    static synchronized void rememberPending(long session, long catalog, EpisodePlaybackSession.Route route, SourceMedia media) {
        rememberPending(session, catalog, route, media, 0);
    }
    static synchronized void rememberPending(long session, long catalog, EpisodePlaybackSession.Route route, SourceMedia media, long start) {
        if (pending.size() >= 12) pending.remove(pending.keySet().iterator().next());
        pending.put(session, new Receipt(catalog, route, media, start));
    }
    /** Exactly one rendering event can credit a pending handoff; stale catalog or mismatched ID is ignored. */
    public static synchronized void firstFrame(long session, String channel) {
        Receipt receipt = pending.remove(session);
        com.RobinNotBad.BiliClient.source.SourceManager manager = com.RobinNotBad.BiliClient.source.SourceManager.get();
        if (receipt == null || !receipt.channel.equals(channel) || receipt.catalog != manager.catalogGeneration()) return;
        NextEpisodeWarmup.rendered(session, receipt.catalog, receipt.route);
        manager.putMediaIfCurrent(receipt.catalog, receipt.source, receipt.page, receipt.media);
        long elapsed = receipt.selectionStart == 0 ? 0 : android.os.SystemClock.elapsedRealtime() - receipt.selectionStart;
        SourceChannelHealth.get().noteSuccess(channel, elapsed);
        Logu.d("third-session", "stage=render result=first_frame elapsed_ms=" + elapsed);
    }
    public static synchronized void forget(long session) { pending.remove(session); NextEpisodeWarmup.exit(session); }

    public static void cancel(Activity owner) { EpisodePlaybackSession.cancel(owner); }

    public static void start(Activity a, SourceInfo info, SourceSubject subject, List<SourceChannel> channels,
                             int preferred, SourceEpisode target, String scope, boolean auto,
                             int position, Callback callback) {
        begin(a, info, subject, channels, preferred, target, scope, auto, position, callback, null);
    }
    public static void resolve(Activity a, SourceInfo info, SourceSubject subject, List<SourceChannel> channels,
                               int preferred, SourceEpisode target, String scope, boolean auto, ResolveCallback callback) {
        begin(a, info, subject, channels, preferred, target, scope, auto, 0, null, callback);
    }
    private static void begin(Activity a, SourceInfo info, SourceSubject subject, List<SourceChannel> channels,
                              int preferred, SourceEpisode target, String scope, boolean auto, int position,
                              Callback play, ResolveCallback download) {
        List<EpisodePlaybackSession.Route> plan = new ArrayList<>();
        List<SourceChannel> lines = channels == null ? new ArrayList<>() : new ArrayList<>(channels);
        boolean anyUsable = false;
        if (info != null && subject != null && !lines.isEmpty()) {
            if (auto) Collections.sort(lines, (l,r) -> Long.compare(last(r), last(l)));
            else if (preferred >= 0 && preferred < lines.size()) Collections.rotate(lines, -preferred);
            Set<String> seen = new HashSet<>();
            for (SourceChannel line : lines) {
                if (line == null || line.id == null || SourceChannelHealth.get().isBlocked(line.id) || !seen.add(line.id)) continue;
                anyUsable = true;
                SourceEpisode ep = matchEpisode(line, target);
                if (ep == null) continue;
                plan.add(new EpisodePlaybackSession.Route(info, subject, line, ep));
                if (!auto && plan.size() >= RuleLimits.MAX_FAILOVER_ATTEMPTS) break;
            }
        }
        EpisodeAttemptQueue.Failure no = lines.isEmpty() ? EpisodeAttemptQueue.Failure.NO_ROUTE
                : anyUsable ? EpisodeAttemptQueue.Failure.NO_EPISODE : EpisodeAttemptQueue.Failure.BLOCKED;
        EpisodePlaybackSession.begin(a, plan, auto, download != null, null, no, new EpisodePlaybackSession.Sink() {
            public void status(String msg) { if (play != null) play.onStatus(msg); else if (download != null) download.onStatus(msg); }
            public void failed(String msg) { if (play != null) play.onFailed(msg); else if (download != null) download.onFailed(msg); }
            public void ready(EpisodePlaybackSession.Route r, SourceMedia media, String url, long session) {
                if (download != null) download.onResolved(r.channel, r.ep, media);
                else if (play != null) {
                    if (handoff(a, r, media, url, scope, auto, position, session)) play.onStarted();
                    else play.onFailed(EpisodeAttemptQueue.Failure.OPEN.label);
                }
            }
        });
    }
    static long last(SourceChannel line) {
        return line == null || line.id == null ? Long.MIN_VALUE : SourceChannelHealth.get().playbackScore(line.id);
    }

    /** The native client may follow redirects beyond the original origin. It must not retain site credentials. */
    static String directHeaders(SourceMedia media) {
        SourceMedia safe = new SourceMedia();
        for (Map.Entry<String,String> h : media.headers.entrySet()) {
            String k = h.getKey(), v = h.getValue();
            if (k == null || v == null || v.indexOf('\r') >= 0 || v.indexOf('\n') >= 0 || v.indexOf(1) >= 0) continue;
            if ("User-Agent".equalsIgnoreCase(k) || "Accept".equalsIgnoreCase(k) || "Accept-Language".equalsIgnoreCase(k))
                safe.addHeader(k, v);
            if ("Referer".equalsIgnoreCase(k) || "Origin".equalsIgnoreCase(k)) {
                String origin = com.RobinNotBad.BiliClient.source.net.UrlGuard.originOf(v);
                if (origin.startsWith("https://")) safe.addHeader(k, "Referer".equalsIgnoreCase(k) ? origin + "/" : origin);
            }
        }
        return safe.headersForIntent();
    }

    static boolean handoff(Activity activity, EpisodePlaybackSession.Route r, SourceMedia media, String url,
                           String scope, boolean auto, int position, long session) {
        PlayerData data = new PlayerData(PlayerData.TYPE_THIRD_PARTY);
        data.title = r.subject.title + " · " + r.ep.display();
        data.videoUrl = url;
        // Loopback proxy owns the upstream headers. Never give credentials to a local HTTP client.
        data.extraHeaders = url.equals(media.mediaUrl) ? directHeaders(media) : "";
        data.progress = Math.max(0, position);
        String title = r.subject.danmakuTitle;
        if (title == null || title.isEmpty()) title = r.subject.title;
        data.danmakuTitle = title == null ? "" : title;
        data.danmakuEpisode = r.ep.sort > 0 ? (int) Math.round(r.ep.sort) : r.ep.index + 1;
        try {
            Intent intent = PlayerApi.jumpToPlayer(data, true);
            intent.putExtra("third_channel_key", r.channel.id);
            intent.putExtra("third_session_seq", session);
            if (!url.equals(media.mediaUrl)) intent.putExtra("third_prepared_hls", url);
            if (auto) intent.putExtra("third_auto_retry", true);
            activity.startActivityForResult(intent, REQUEST_PLAY);
        } catch (RuntimeException e) {
            forget(session);
            LocalHlsProxy.get().discard(url);
            Logu.w("third-session", "stage=handoff result=failed");
            return false;
        }
        SourcePreferenceStore.setChannelId(scope, r.channel.id);
        SourcePreferenceStore.setEpisodeIndex(scope, r.ep.index);
        Logu.w("third-resolve", "stage=handoff proxy=" + !url.equals(media.mediaUrl));
        Logu.w("third-resolve", "stage=handoff result=started");
        return true;
    }

    static SourceEpisode matchEpisode(SourceChannel channel, SourceEpisode target) {
        if (channel == null || channel.episodes.isEmpty()) return null;
        if (target == null) return channel.episodes.get(0);

        //同一条线路：用户点的就是它，按 index 取最准确
        if (channel.id != null && channel.id.equals(target.channelId)
                && target.index >= 0 && target.index < channel.episodes.size())
            return channel.episodes.get(target.index);

        if (target.sort > 0) {
            for (SourceEpisode episode : channel.episodes) {
                if (episode.sort > 0 && Math.abs(episode.sort - target.sort) < 1e-6)
                    return episode;
            }
        }
        String raw = target.sortRaw == null ? "" : target.sortRaw.trim();
        if (!raw.isEmpty()) {
            for (SourceEpisode episode : channel.episodes) {
                String candidate = episode.sortRaw == null ? "" : episode.sortRaw.trim();
                if (raw.equalsIgnoreCase(candidate)) return episode;
            }
        }
        String name = target.name == null ? "" : target.name.trim();
        if (!name.isEmpty()) {
            for (SourceEpisode episode : channel.episodes) {
                String candidate = episode.name == null ? "" : episode.name.trim();
                if (name.equals(candidate)) return episode;
            }
        }
        //单集线路（剧场版、单集站）允许兜底；多集线路匹配不到就判失败，避免播错集
        if (channel.episodes.size() == 1) return channel.episodes.get(0);
        return null;
    }

}
