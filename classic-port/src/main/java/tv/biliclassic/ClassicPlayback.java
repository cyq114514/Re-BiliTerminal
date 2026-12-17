package tv.biliclassic;

import android.content.Context;
import android.content.Intent;
import java.io.IOException;
import java.net.URL;
import org.json.JSONException;
import tv.biliclassic.api.BangumiApi;
import tv.biliclassic.api.PlayerApi;
import tv.biliclassic.api.VideoInfoApi;
import tv.biliclassic.model.Bangumi;
import tv.biliclassic.model.PlayerData;
import tv.biliclassic.model.VideoInfo;
import tv.biliclassic.player.BiliPlayerActivity;

/** Accept only Re's content identity, not Re URLs, quality, filtering or networking. */
public final class ClassicPlayback {
    public static final String SESSION = "classic.diag.session";
    public static final String PGC = "classic.transport.pgc";
    public static final String SCOPE = "classic.account.epoch";
    public static final String CLICK = "classic.diag.click";

    private ClassicPlayback() {}

    public static Intent prepare(Context context, long aid, String bvid, long cid, long episode,
                                 boolean bangumi, boolean dedicatedPgc, int explicitStartMs,
                                 String fallbackTitle) throws IOException, JSONException {
        String scope = ClassicSession.cacheScope();
        if (bangumi && episode > 0) {
            Bangumi series = BangumiApi.getBangumiByEpid(episode);
            Bangumi.Episode ep = findEpisode(series, episode);
            if (ep != null && ep.aid > 0 && ep.cid > 0) {
                aid = ep.aid;
                cid = ep.cid;
            } else if (aid <= 0 || cid <= 0) {
                throw new IOException("Episode identity unavailable");
            } else {
                ClassicSession.note("fallback", "phase", "season", "reason", "missing");
            }
        }
        boolean pgc = bangumi && dedicatedPgc;
        VideoInfo info;
        if (pgc) {
            info = new VideoInfo();
            info.aid = aid;
            info.title = fallbackTitle;
            info.cids.add(cid);
            info.pagenames.add(fallbackTitle);
        } else if (aid > 0) info = VideoInfoApi.getVideoInfo(aid);
        else if (bvid != null && bvid.matches("BV[0-9A-Za-z]{10}")) info = VideoInfoApi.getVideoInfo(bvid);
        else throw new IOException("Missing content identity");
        if (info == null || info.aid <= 0 || info.cids == null || info.cids.isEmpty())
            throw new IOException("No playable parts");
        int index = cid > 0 ? info.cids.indexOf(cid) : 0;
        if (index < 0) throw new IOException("Selected part no longer available");
        PlayerData data = new PlayerData(pgc ? PlayerData.TYPE_BANGUMI : PlayerData.TYPE_VIDEO);
        data.aid = info.aid;
        data.cid = info.cids.get(index);
        if (data.cid <= 0) throw new IOException("Missing part identity");
        data.title = info.cids.size() > 1 && index < info.pagenames.size() ? info.pagenames.get(index) : info.title;
        data.qn = SettingsActivity.getVideoQuality();
        ClassicSession.note("quality", "phase", "request", "requested_qn", data.qn,
                "dash", ClassicSession.dash(), "route", pgc ? "pgc_playurl" : "ugc_playurl");
        ClassicDetail detail = new ClassicDetail(context, info);
        request(data, pgc, scope);
        if (!pgc) detail.reconcileQuality(data);
        validate(data, scope);
        long[] cids = null;
        String[] names = null;
        if (info.cids.size() > 1) {
            cids = new long[info.cids.size()];
            for (int i = 0; i < cids.length; i++) cids[i] = info.cids.get(i);
            names = info.pagenames.toArray(new String[0]);
        }
        int position = explicitStartMs >= 0 ? explicitStartMs : detail.computeResumeMs(data, data.cid);
        Intent intent = detail.buildPlayerIntent(BiliPlayerActivity.class, data.videoUrl, data, data.title,
                data.aid, data.cid, index, position, cids, names, true);
        intent.putExtra(SESSION, ClassicSession.id());
        intent.putExtra(PGC, pgc);
        intent.putExtra(SCOPE, scope);
        return intent;
    }

    public static void request(PlayerData data, boolean pgc, String scope) throws IOException, JSONException {
        if (scope == null || !scope.equals(ClassicSession.cacheScope())) throw new IOException("Session changed");
        if (pgc) {
            data.type = PlayerData.TYPE_BANGUMI;
            PlayerApi.getBangumi(data);
        } else PlayerApi.getVideo(data, false);
        validate(data, scope);
    }

    private static void validate(PlayerData data, String scope) throws IOException {
        if (!scope.equals(ClassicSession.cacheScope())) throw new IOException("Session changed");
        if (data.videoUrl == null || data.videoUrl.isEmpty() || !ClassicSession.validMedia(new URL(data.videoUrl)))
            throw new IOException("Video unavailable");
        if (data.audioUrl != null && !data.audioUrl.isEmpty() && !ClassicSession.validMedia(new URL(data.audioUrl)))
            throw new IOException("Audio unavailable");
    }

    static Bangumi.Episode findEpisode(Bangumi series, long episode) {
        if (series == null || series.sectionList == null) return null;
        for (Bangumi.Section section : series.sectionList) {
            if (section == null || section.episodeList == null) continue;
            for (Bangumi.Episode item : section.episodeList) {
                if (item != null && !item.isDivider && item.id == episode) return item;
            }
        }
        return null;
    }
}
