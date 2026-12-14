package com.RobinNotBad.BiliClient.api;

import android.os.SystemClock;

import com.RobinNotBad.BiliClient.model.DashAudioStream;
import com.RobinNotBad.BiliClient.model.DashData;
import com.RobinNotBad.BiliClient.model.DashVideoStream;
import com.RobinNotBad.BiliClient.model.PlayerData;
import com.RobinNotBad.BiliClient.util.AudioTrackPicker;
import com.RobinNotBad.BiliClient.util.DashDecoderSupport;
import com.RobinNotBad.BiliClient.util.IjkBackend;
import com.RobinNotBad.BiliClient.util.NetWorkUtil;
import com.RobinNotBad.BiliClient.util.PlaybackQualityPolicy;
import com.RobinNotBad.BiliClient.util.ToolsUtil;

import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

import java.io.IOException;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;

/** One playurl inventory snapshot; does not start playback or retain media URLs. */
public final class PlaybackQualityInventory {
    public enum State { PLAYABLE, DECODER_UNVERIFIED, INCOMPATIBLE, ADVERTISED_ONLY }

    public static final class Option {
        public final int quality;
        public final String label;
        /** PLAYABLE means the response has an eligible source, not that playback is guaranteed. */
        public final State state;

        private Option(int quality, String label, State state) {
            this.quality = quality;
            this.label = label;
            this.state = state;
        }
    }

    private PlaybackQualityInventory() {}

    /** Call on a worker thread with a detached, current content identity. */
    public static List<Option> probe(PlayerData identity) throws IOException, JSONException {
        return probe(identity, IjkBackend.dashEnabled(), (url, wbi) -> NetWorkUtil.getJson(
                wbi ? ConfInfoApi.signWBI(url) : url, NetWorkUtil.webHeaders, 1));
    }

    interface Request {
        JSONObject get(String url, boolean wbi) throws IOException, JSONException;
    }

    static List<Option> probe(PlayerData identity, boolean dash, Request request)
            throws IOException, JSONException {
        if (identity == null || (!identity.isVideo() && !identity.isBangumi()) || identity.cid <= 0
                || (identity.isVideo() && identity.aid <= 0)
                || (identity.isBangumi() && identity.epid <= 0)) {
            throw new JSONException("缺少当前视频信息");
        }
        // Request a broad manifest, never change the user's requested or current quality.
        // With DASH disabled ask only for the modes used by the single-file playback path.
        int qn = dash ? 129 : 80;
        int fnval = dash ? 4048 : 1;
        String capabilities = "qn=" + qn + "&fnval=" + fnval + "&fnver=0&platform=pc"
                + (dash ? "&fourk=1" : "");
        final boolean bangumi = identity.isBangumi();
        final String url;
        if (bangumi) {
            String session = ToolsUtil.md5(String.valueOf(
                    System.currentTimeMillis() - SystemClock.currentThreadTimeMillis()));
            url = "https://api.bilibili.com/pgc/player/web/v2/playurl?aid=" + identity.aid
                    + "&cid=" + identity.cid + "&ep_id=" + identity.epid
                    + (identity.seasonId > 0 ? "&season_id=" + identity.seasonId : "")
                    + "&season_type=" + (identity.seasonType == 0 ? 1 : identity.seasonType)
                    + "&session=" + session + "&" + capabilities;
        } else {
            url = "https://api.bilibili.com/x/player/wbi/playurl?avid=" + identity.aid
                    + "&cid=" + identity.cid + "&" + capabilities
                    + "&voice_balance=1&gaia_source=pre-load&isGaiaAvoided=true";
        }
        JSONObject response = request.get(url, !bangumi);
        if (response == null || response.optInt("code", -1) != 0) throw unavailable();
        JSONObject stream;
        if (bangumi) {
            JSONObject result = response.optJSONObject("result");
            if (result == null) throw unavailable();
            JSONObject business = result.optJSONObject("play_view_business_info");
            JSONObject episode = business == null ? null : business.optJSONObject("episode_info");
            if (episode != null) {
                long cid = episode.optLong("cid");
                long ep = episode.optLong("ep_id");
                if ((cid > 0 && cid != identity.cid) || (ep > 0 && ep != identity.epid))
                    throw unavailable();
            }
            stream = result.optJSONObject("video_info");
        } else {
            stream = response.optJSONObject("data");
        }
        if (stream == null) throw unavailable();
        return readOptions(stream, dash);
    }

    private static JSONException unavailable() {
        return new JSONException("未能检测当前视频的清晰度");
    }

    static List<Option> readOptions(JSONObject stream, boolean dashEnabled) throws JSONException {
        Map<Integer, String> labels = new TreeMap<>(Collections.reverseOrder());
        Map<Integer, State> states = new TreeMap<>();

        JSONArray accepted = stream.optJSONArray("accept_quality");
        JSONArray descriptions = stream.optJSONArray("accept_description");
        if (accepted != null) {
            boolean paired = descriptions != null && accepted.length() == descriptions.length();
            for (int i = 0; i < accepted.length(); i++) {
                add(labels, states, accepted.optInt(i), paired ? descriptions.optString(i, "") : "",
                        State.ADVERTISED_ONLY);
            }
        }
        JSONArray formats = stream.optJSONArray("support_formats");
        if (formats != null) {
            for (int i = 0; i < formats.length(); i++) {
                JSONObject format = formats.optJSONObject(i);
                if (format == null) continue;
                int qn = format.optInt("quality");
                String label = format.optString("new_description", "");
                if (label.isEmpty()) label = format.optString("display_desc", "");
                add(labels, states, qn, label, State.ADVERTISED_ONLY);
            }
        }

        JSONObject dash = stream.optJSONObject("dash");
        if (dash != null) {
            // Parse each video entry independently so an invalid sibling doesn't mask all offers.
            DashData parsed = new DashData();
            JSONArray audioTracks = dash.optJSONArray("audio");
            if (audioTracks != null) for (int i = 0; i < audioTracks.length(); i++) {
                JSONObject entry = audioTracks.optJSONObject(i);
                if (entry != null) parsed.audioStreams.add(DashAudioStream.fromJson(entry));
            }
            DashAudioStream audio = AudioTrackPicker.pick(parsed);
            boolean audioUsable = audio != null && audio.codecs != null && audio.codecs.startsWith("mp4a")
                    && !PlayerApi.buildMediaCandidates(audio.baseUrl, audio.backupUrl).isEmpty();
            JSONArray tracks = dash.optJSONArray("video");
            if (tracks != null) for (int i = 0; i < tracks.length(); i++) {
                JSONObject entry = tracks.optJSONObject(i);
                if (entry == null) continue;
                DashVideoStream track = DashVideoStream.fromJson(entry);
                boolean candidate = !PlayerApi.buildMediaCandidates(track.baseUrl, track.backupUrl).isEmpty();
                boolean usableSource = dashEnabled && audioUsable && candidate
                        && PlayerApi.canTryUncheckedDecoder(track, track.id);
                State state = !usableSource ? State.INCOMPATIBLE
                        : decoderSupports(track) ? State.PLAYABLE : State.DECODER_UNVERIFIED;
                add(labels, states, track.id, "", state);
            }
        }
        JSONArray files = stream.optJSONArray("durl");
        int actual = stream.optInt("quality");
        if (files != null && files.length() != 0) {
            JSONObject first = files.optJSONObject(0);
            if (first != null) {
                List<String> backups = new ArrayList<>();
                JSONArray backup = first.optJSONArray("backup_url");
                if (backup != null) for (int i = 0; i < backup.length(); i++) {
                    backups.add(backup.optString(i, ""));
                }
                boolean candidate = !PlayerApi.buildMediaCandidates(first.optString("url", ""), backups).isEmpty();
                boolean known = PlaybackQualityPolicy.choices(dashEnabled).containsValue(actual);
                add(labels, states, actual, "", candidate && known ? State.PLAYABLE : State.INCOMPATIBLE);
            }
        }

        List<Option> result = new ArrayList<>();
        for (Map.Entry<Integer, String> entry : labels.entrySet()) {
            int quality = entry.getKey();
            String label = PlaybackQualityPolicy.qualityLabel(quality);
            if (label == null) label = entry.getValue().isEmpty() ? "清晰度 " + quality : entry.getValue();
            result.add(new Option(quality, label, states.get(quality)));
        }
        return Collections.unmodifiableList(result);
    }

    private static boolean decoderSupports(DashVideoStream track) {
        try {
            return DashDecoderSupport.supports(track);
        } catch (RuntimeException ignored) {
            return false;
        }
    }

    private static void add(Map<Integer, String> labels, Map<Integer, State> states,
                            int quality, String label, State state) {
        if (quality <= 0) return;
        String safe = safeLabel(label);
        if (!labels.containsKey(quality) || !safe.isEmpty()) labels.put(quality, safe);
        State existing = states.get(quality);
        if (existing == null || state.ordinal() < existing.ordinal()) states.put(quality, state);
    }

    private static String safeLabel(String raw) {
        if (raw == null || raw.contains("://")) return "";
        // Single line, bounded display text; drop directional/control characters.
        String clean = raw.replaceAll("[\\p{Cc}\\p{Cf}\\p{Zl}\\p{Zp}]", "").trim();
        int length = clean.codePointCount(0, clean.length());
        return length <= 24 ? clean : clean.substring(0, clean.offsetByCodePoints(0, 24));
    }
}
