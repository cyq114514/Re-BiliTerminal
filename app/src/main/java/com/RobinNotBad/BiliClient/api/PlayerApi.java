package com.RobinNotBad.BiliClient.api;

import android.content.Context;
import android.content.Intent;
import android.net.Uri;
import android.os.Build;
import android.os.SystemClock;

import androidx.core.content.FileProvider;

import com.RobinNotBad.BiliClient.BiliTerminal;
import com.RobinNotBad.BiliClient.R;
import com.RobinNotBad.BiliClient.util.IjkBackend;
import com.RobinNotBad.BiliClient.util.AudioTrackPicker;
import com.RobinNotBad.BiliClient.util.PlaybackQualityPolicy;
import com.RobinNotBad.BiliClient.util.FixedPlaybackQuality;
import com.RobinNotBad.BiliClient.util.DashDecoderSupport;
import com.RobinNotBad.BiliClient.activity.player.PlayerActivity;
import com.RobinNotBad.BiliClient.activity.settings.SettingPlayerChooseActivity;
import com.RobinNotBad.BiliClient.activity.video.JumpToPlayerActivity;
import com.RobinNotBad.BiliClient.model.ApiResponse;
import com.RobinNotBad.BiliClient.model.ClipInfo;
import com.RobinNotBad.BiliClient.model.DashAudioStream;
import com.RobinNotBad.BiliClient.model.DashData;
import com.RobinNotBad.BiliClient.model.DashPlaybackSelection;
import com.RobinNotBad.BiliClient.model.DashVideoStream;

import com.RobinNotBad.BiliClient.model.PlayerData;
import com.RobinNotBad.BiliClient.model.Subtitle;
import com.RobinNotBad.BiliClient.model.SubtitleLink;
import com.RobinNotBad.BiliClient.model.VideoInfo;
import com.RobinNotBad.BiliClient.service.DownloadService;
import com.RobinNotBad.BiliClient.util.CookieGenerator;
import com.RobinNotBad.BiliClient.util.FileUtil;
import com.RobinNotBad.BiliClient.util.GsonUtil;
import com.RobinNotBad.BiliClient.util.Logu;
import com.RobinNotBad.BiliClient.util.NetWorkUtil;
import com.RobinNotBad.BiliClient.util.PlayerProgressRules;
import com.RobinNotBad.BiliClient.util.PlayerSentinel;
import com.RobinNotBad.BiliClient.util.ProgressDiag;
import com.RobinNotBad.BiliClient.util.SharedPreferencesUtil;
import com.RobinNotBad.BiliClient.util.ToolsUtil;
import com.google.gson.annotations.SerializedName;

import org.json.JSONException;
import org.json.JSONObject;

import java.io.File;
import java.io.IOException;
import java.io.Serializable;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

public class PlayerApi {

    //续播位置的合理上限，用于兜底异常数据


    //番剧取流：v2 才有 play_view_business_info（观看进度），v1 只做兜底
    private static final String PGC_PLAYURL_V2 = "https://api.bilibili.com/pgc/player/web/v2/playurl";
    private static final String PGC_PLAYURL_V1 = "https://api.bilibili.com/pgc/player/web/playurl";

    public static class PlayUrlData {
        @SerializedName("quality") public int quality;
        @SerializedName("format") public String format;
        @SerializedName("durl") public List<DurlItem> durl;
        @SerializedName("dash") public DashData dash;
        @SerializedName("last_play_cid") public long last_play_cid;
        @SerializedName("last_play_time") public int last_play_time;
        @SerializedName("timelength") public long timelength;
        @SerializedName("accept_description") public List<String> accept_description;
        @SerializedName("accept_quality") public List<Integer> accept_quality;
        //官方下发的片头/片尾片段（实测路径 result.video_info.clip_info_list）。
        //v1/v2 的流信息都是这个模型，因此两条路径都能拿到，不需要额外请求
        @SerializedName("clip_info_list") public List<ClipInfo> clip_info_list;
    }

    public static class DurlItem {
        @SerializedName("size") public long size;
        @SerializedName("url") public String url;
        /** 备用地址：B 站对 1080P 的 mp4 首地址常常给 PCDN，官方 upos CDN 只出现在这里 */
        @SerializedName("backup_url") public List<String> backup_url;
    }

    public static class PlayUrlResult {
        @SerializedName("result") public PlayUrlData result;
    }

    /** pgc/player/web/v2/playurl：流信息在 result.video_info，观看进度在 result.play_view_business_info。 */
    public static class PgcPlayUrlResult {
        @SerializedName("result") public PgcPlayUrlData result;
    }

    public static class PgcPlayUrlData {
        @SerializedName("video_info") public PlayUrlData video_info;
        @SerializedName("play_view_business_info") public PgcBusinessInfo play_view_business_info;
    }

    public static class PgcBusinessInfo {
        @SerializedName("episode_info") public PgcEpisodeInfo episode_info;
        @SerializedName("user_status") public PgcUserStatus user_status;
    }

    /** 服务端认定的"这次请求的是哪一集/哪条流"：拿它给进度做身份校验，不能只信调用方传参。 */
    public static class PgcEpisodeInfo {
        @SerializedName("ep_id") public long ep_id;
        @SerializedName("cid") public long cid;
    }

    public static class PgcUserStatus {
        @SerializedName("watch_progress") public WatchProgress watch_progress;
    }

    /**
     * 服务端保存的番剧观看进度（只有 pgc/player/web/v2/playurl 会返回）。
     *
     * <p>**单位：这里三个字段全部是毫秒**（诊断实测：本集位置 421 秒时
     * {@code current_watch_progress=421000}；同一位置在季级状态接口
     * {@code pgc/view/web/season/user/status} 里是 {@code last_time=421}（秒）——
     * 两个接口的同名字段单位不同，不能互相套用）。
     *
     * <p><b>{@code current_watch_progress} 的"集级"语义只在"每集有独立 aid"的番剧上成立。</b>
     * 早期注释曾据 season 1178（CLANNAD，每集 aid 各不相同）断言"服务端按集保存、不需要本地记录"，
     * 该结论对 season 1564（攻壳 SAC，**整季共享 aid=135433**）不成立——真机日志场景：
     * 打开 ep28960 返回 {@code current=687000}；打开 ep28961 后返回 {@code current=0, last_ep_id=28960}；
     * 再打开 ep28960 时变成 {@code current=0, last_ep_id=28961}
     * ——即这类番剧的 {@code current_watch_progress} 实际是"本季最近一集"的位置，切集后先前那集会被清零。
     *
     * <p>因此判断"本集有没有记录"不能只看 {@code watchProgress != null}，
     * 必须配合 {@code last_ep_id == 本集 epid} 才成立（见 {@link #getEpisodeProgressMs}）。
     * 对这类番剧，唯一可靠的按集数据源是观看记录 {@code x/web-interface/history/cursor}，
     * 其条目带 epid/cid，能精确区分同季的不同集。
     */
    public static class WatchProgress {
        @SerializedName("current_watch_progress") public long current_watch_progress;
        @SerializedName("last_ep_id") public long last_ep_id;
        @SerializedName("last_time") public long last_time;
    }

    public static class SubtitleLinkData {
        @SerializedName("data") public SubtitleDataInner data;
    }
    public static class SubtitleDataInner {
        @SerializedName("subtitle") public SubtitleInner subtitle;
        @SerializedName("interaction") public InteractionData interaction;
        @SerializedName("view_points") public List<ViewPointData> view_points;
        //x/player/wbi/v2 同时返回续播进度，与字幕是同一个响应体。
        //last_play_time 只属于 last_play_cid 那一集/那一P，必须成对使用（见 getLastPlayProgress）
        @SerializedName("last_play_time") public long last_play_time;
        @SerializedName("last_play_cid") public long last_play_cid;
    }
    public static class SubtitleInner {
        @SerializedName("subtitles") public List<SubtitleItem> subtitles;
    }
    public static class SubtitleItem {
        @SerializedName("id") public long id;
        @SerializedName("type") public int type;
        @SerializedName("lan_doc") public String lan_doc;
        @SerializedName("subtitle_url") public String subtitle_url;
    }
    public static class InteractionData {
        @SerializedName("graph_version") public long graph_version;
    }
    public static class ViewPointData {
        @SerializedName("content") public String content;
        @SerializedName("from") public int from;
        @SerializedName("to") public int to;
        @SerializedName("type") public int type;
        @SerializedName("imgUrl") public String imgUrl;
        @SerializedName("logoUrl") public String logoUrl;
    }

    public static class SubtitleBody {
        @SerializedName("body") public List<SubtitleEntry> body;
    }
    public static class SubtitleEntry {
        @SerializedName("content") public String content;
        @SerializedName("from") public double from;
        @SerializedName("to") public double to;
    }

    public static void startGettingUrl(PlayerData playerData) {
        Context context = BiliTerminal.context;
        //播放哨兵起点：放在"用户点播放"这一层，连跳转页都没起来就闪退的情况也能留下线索
        PlayerSentinel.begin("点击播放");
        context.startActivity(new Intent().setClass(context, JumpToPlayerActivity.class).putExtra("data", playerData).setFlags(Intent.FLAG_ACTIVITY_NEW_TASK));
    }

    public static void startDownloading(VideoInfo videoInfo, int page, int qn) {
        if (SharedPreferencesUtil.getBoolean("dev_download_old", false)) {
            Context context = BiliTerminal.context;
            context.startActivity(new Intent(context, JumpToPlayerActivity.class).putExtra("data", videoInfo.toPlayerData(page)).putExtra("download", videoInfo.pagenames.size() == 1 ? 1 : 2).putExtra("cover", videoInfo.cover).putExtra("parent_title", videoInfo.title).putExtra("qn", qn).setFlags(Intent.FLAG_ACTIVITY_NEW_TASK));
            return;
        }
        if (videoInfo.cids.size() == 1) DownloadService.startDownload(videoInfo.title, videoInfo.aid, videoInfo.cids.get(0), videoInfo.cover, qn, "video", "");
        else DownloadService.startDownload(videoInfo.title, videoInfo.pagenames.get(page), videoInfo.aid, videoInfo.cids.get(page), videoInfo.cover, qn, "video", "");
    }

    public static void startDownloadingAudioOnly(VideoInfo videoInfo, int page, int qn, String audioUrl) {
        if (videoInfo.cids.size() == 1) DownloadService.startDownload(videoInfo.title, videoInfo.aid, videoInfo.cids.get(0), videoInfo.cover, qn, "audio_only", audioUrl);
        else DownloadService.startDownload(videoInfo.title, videoInfo.pagenames.get(page), videoInfo.aid, videoInfo.cids.get(page), videoInfo.cover, qn, "audio_only", audioUrl);
    }

    /**
     * DASH 双流下载（1080P 高码率/4K 等 durl 拿不到的清晰度）：
     * 下载服务会分别拉视频与音频流并用 MediaMerger 合成单个 MP4。
     * audioUrl 只作入库兜底，真正下载时服务端会重新取新链接（旧链接几小时就过期）。
     */
    public static void startDownloadingDash(VideoInfo videoInfo, int page, int qn, String audioUrl) {
        if (videoInfo.cids.size() == 1) DownloadService.startDownload(videoInfo.title, videoInfo.aid, videoInfo.cids.get(0), videoInfo.cover, qn, "video_dash", audioUrl);
        else DownloadService.startDownload(videoInfo.title, videoInfo.pagenames.get(page), videoInfo.aid, videoInfo.cids.get(page), videoInfo.cover, qn, "video_dash", audioUrl);
    }

    /**
     * 把 playurl 下发的地址整理成「下载候选列表」：去重 + 官方 CDN 优先（PiliPlus 的 getCdnUrl 同思路）。
     *
     * <p>实测 B 站现在给 1080P 的 mp4（format=mp4720）与 DASH 流，首地址大量是 PCDN：
     * {@code *.edge.mountaintoys.cn:4483}、{@code *.mcdn.bilivideo.cn:8082}；而 backup_url
     * 里始终带着 {@code upos-sz-*.bilivideo.com}。下载器按本列表顺序尝试，
     * 官方线路优先（实测快 5 倍），PCDN 作兜底（能下，只是慢）。
     */
    public static ArrayList<String> buildMediaCandidates(String primary, List<String> backups) {
        ArrayList<String> all = new ArrayList<>();
        if (primary != null && !primary.isEmpty()) all.add(primary);
        if (backups != null) {
            for (String b : backups) {
                if (b != null && !b.isEmpty() && !all.contains(b)) all.add(b);
            }
        }
        ArrayList<String> trusted = new ArrayList<>();
        ArrayList<String> others = new ArrayList<>();
        for (String u : all) {
            if (isTrustedMediaHost(u)) {
                trusted.add(u);
            } else if (isHttpsUrl(u)) {
                //第三方 PCDN 只保留 https：这类地址本就不该拿到登录 Cookie（见 mediaHeadersFor），
                //再走明文等于把播放内容也一并交给中间人，直接从候选里剔除
                others.add(u);
            }
        }
        //PCDN / 边缘节点（mcdn、szbdyd、edge、mountaintoys…）虽然也在 B 站域名下，
        //但实测是最容易在移动网络/手表上 403 或读超时的一批（音频日志里 5 次 -10000 全部发生在首个候选上）。
        //排序规则：主流 CDN(upos-) → 其它 B 站自有 → 第三方 → PCDN，稳定排序保持原有相对顺序
        java.util.Collections.sort(trusted, (a, b) ->
                Integer.compare(mediaUrlPriority(a), mediaUrlPriority(b)));
        ArrayList<String> ordered = new ArrayList<>(trusted.size() + others.size());
        ordered.addAll(trusted);
        ordered.addAll(others);
        return ordered;
    }

    /** 媒体地址优先级：数字越小越先尝试 */
    private static int mediaUrlPriority(String url) {
        try {
            okhttp3.HttpUrl parsed = okhttp3.HttpUrl.parse(url);
            if (parsed == null) return 9;
            String host = parsed.host() == null ? "" : parsed.host().toLowerCase(java.util.Locale.US);
            if (host.contains("mcdn") || host.contains("pcdn") || host.contains("szbdyd")
                    || host.contains("mountaintoys") || host.startsWith("edge.")) {
                return 5;
            }
            if (host.startsWith("upos-")) return 1;
            return 2;
        } catch (Exception e) {
            return 9;
        }
    }

    /** 该地址是否属于 B 站自己的域名（可用于携带登录 Cookie 的媒体请求）。 */
    public static boolean isTrustedMediaHost(String url) {
        try {
            okhttp3.HttpUrl parsed = okhttp3.HttpUrl.parse(url);
            return parsed != null && NetWorkUtil.isBilibiliHost(parsed.host());
        } catch (Exception e) {
            return false;
        }
    }

    /** 是否是 https 地址（无法解析的一律按不安全处理）。 */
    private static boolean isHttpsUrl(String url) {
        try {
            okhttp3.HttpUrl parsed = okhttp3.HttpUrl.parse(url);
            return parsed != null && parsed.isHttps();
        } catch (Exception e) {
            return false;
        }
    }

    /**
     * 媒体（视频/音频流）请求头的唯一出口。
     *
     * <p>playurl 下发的候选地址里混着第三方 PCDN（如 {@code *.edge.mountaintoys.cn:4483}），
     * 把带着 SESSDATA/bili_jct 的完整 Cookie 发给它，等于把登录态交给第三方 CDN 运营方。
     * 下载链路一直按域剥离 Cookie（见 {@code DownloadService} 的 isBilibiliHost 判定），
     * 内置播放器与短视频此前漏了这一层，这里收口成一处，避免再各写一套。
     */
    public static Map<String, String> mediaHeadersFor(String url) {
        Map<String, String> headers = anonymousMediaHeaders();
        if (isTrustedMediaHost(url)) {
            headers.put("Cookie", CookieGenerator.getCookieString(true));
        }
        return headers;
    }

    /** Native IJK may follow redirects itself. Never attach session credentials to a mirror retry. */
    public static Map<String, String> anonymousMediaHeaders() {
        Map<String, String> headers = new HashMap<>();
        headers.put("Referer", "https://www.bilibili.com/");
        headers.put("Origin", "https://www.bilibili.com");
        //B 站 CDN（尤其 bcache 与移动节点）会对非浏览器 UA 直接返回 403；
        //拉流必须与领取 playurl 用同一套 UA，否则签名校验也可能失败
        headers.put("User-Agent", NetWorkUtil.USER_AGENT_WEB);
        return headers;
    }

    /** 仅内置点播走双轨，外部播放器和缓存仍请求单文件。 */
    public static final class PlaybackQualityUnavailable extends JSONException {
        private final boolean decoderCheckFailed;

        private PlaybackQualityUnavailable(int target, String reason, boolean decoderCheckFailed) {
            super(reason + exactQualityLabel(target));
            this.decoderCheckFailed = decoderCheckFailed;
        }

        public boolean isDecoderCheckFailed() {
            return decoderCheckFailed;
        }
    }

    private static String exactQualityLabel(int target) {
        String label = PlaybackQualityPolicy.qualityLabel(target);
        return label == null ? "画质档位 " + target : label;
    }

    /** Exact matching still runs the same URL, codec and device checks as ordinary playback. */
    public static void getOnlineVideoExact(PlayerData data, int target, boolean singleFile)
            throws IOException, JSONException {
        requireOnlineVideoQuality(data, target, singleFile, false);
    }

    /** Only the explicit confirmation in the built-in player's quality menu may call this. */
    public static void getOnlineVideoWithConfirmedQuality(PlayerData data, int target)
            throws IOException, JSONException {
        requireOnlineVideoQuality(data, target, false, true);
    }

    private static void requireOnlineVideoQuality(PlayerData data, int target, boolean singleFile,
                                                  boolean allowUncheckedDecoder)
            throws IOException, JSONException {
        data.qn = data.requestedQn = target;
        data.actualQn = 0;
        data.timeStamp = 0;
        clearDash(data);
        clearDownloadCandidate(data);
        if (singleFile) getVideo(data, false);
        else fetchOnlineVideo(data, target, allowUncheckedDecoder);
        if (!FixedPlaybackQuality.matches(target, data.actualQn) || data.videoUrls.isEmpty()) {
            clearDash(data);
            clearDownloadCandidate(data);
            data.qn = target;
            throw unavailableQuality(target);
        }
    }

    public static PlaybackQualityUnavailable unavailableQuality(int target) {
        return new PlaybackQualityUnavailable(target, "本次未获取到", false);
    }

    private static PlaybackQualityUnavailable decoderRejectedQuality(int target) {
        return new PlaybackQualityUnavailable(target, "设备未通过兼容性检查：", true);
    }

    static boolean canTryUncheckedDecoder(DashVideoStream track, int target) {
        return track != null && track.id == target && (track.codecid == 7 || track.codecid == 12)
                && PlaybackQualityPolicy.choices(true).containsValue(target);
    }

    static boolean rejectedByDecoder(PlayerData data, int target) {
        if (data.dashData == null || data.dashData.videoStreams == null) return false;
        DashAudioStream audio = AudioTrackPicker.pick(data.dashData);
        if (audio == null || audio.codecs == null || !audio.codecs.startsWith("mp4a")
                || buildMediaCandidates(audio.baseUrl, audio.backupUrl).isEmpty()) return false;
        boolean rejected = false;
        for (DashVideoStream track : data.dashData.videoStreams) {
            if (!canTryUncheckedDecoder(track, target)) continue;
            if (buildMediaCandidates(track.baseUrl, track.backupUrl).isEmpty()) continue;
            if (DashDecoderSupport.supports(track)) return false;
            rejected = true;
        }
        return rejected;
    }

    public static void getOnlineVideo(PlayerData data) throws IOException, JSONException {
        fetchOnlineVideo(data, 0, false);
    }

    private static void fetchOnlineVideo(PlayerData data, int exactQuality, boolean allowUncheckedDecoder)
            throws IOException, JSONException {
        if (data.isBangumi()) {
            getBangumi(data, IjkBackend.dashEnabled(), true, NetWorkUtil::getJson);
            return;
        }
        fetchOnlineUgc(data, exactQuality, allowUncheckedDecoder, IjkBackend.dashEnabled(),
                android.os.Build.VERSION.SDK_INT, PlayerApi::fetchVideoPlayUrl);
    }

    static void fetchOnlineUgc(PlayerData data, int exactQuality, boolean allowUncheckedDecoder,
                               boolean dashEnabled, int sdk, VideoRequest request)
            throws IOException, JSONException {
        if (data.dashData != null) clearDash(data);
        if (prepareVideoDash(data, dashEnabled)) {
            try {
                PlayUrlData response = getVideoDash(data, 4048, true, false, request);
                if (data.dashData == null) return; // getVideoDash already obtained durl
                if (!preferSingleFileForLegacyPreview(response, exactQuality, sdk)) {
                    if (selectOnlineDashTracks(data, exactQuality, allowUncheckedDecoder)) return;
                } else {
                    Logu.i("player", "旧安卓：服务端标记为试看，使用单文件播放");
                }
            } catch (PlaybackQualityUnavailable unavailable) {
                throw unavailable;
            } catch (IOException | JSONException | RuntimeException unavailable) {
                Logu.w("player", "DASH 取流失败，回退 MP4");
            }
            clearDash(data);
            if (exactQuality > 0) {
                clearDownloadCandidate(data);
                data.qn = data.requestedQn = exactQuality;
            }
        }
        getVideo(data, false, request);
    }

    static boolean preferSingleFileForLegacyPreview(PlayUrlData response, int exactQuality, int sdk) {
        if (sdk > android.os.Build.VERSION_CODES.LOLLIPOP_MR1 || exactQuality > 0
                || response == null || response.accept_description == null) return false;
        for (String description : response.accept_description) {
            if (description != null && "试看".equals(description.trim())) return true;
        }
        return false;
    }

    static boolean prepareVideoDash(PlayerData data, boolean enabled) {
        if (!enabled || !data.isVideo() || data.aid <= 0 || data.cid <= 0) return false;
        // 详情页/评论时间戳用 MP4 预取进度，回包的实际档位不能限制后续 DASH 请求和选轨。
        // 手动切换和重试新建请求，没有预取结果，保留本次指定的 qn。
        if (data.actualQn > 0 && data.qn == data.actualQn && PlaybackQualityPolicy.valid(data.requestedQn)) {
            data.qn = data.requestedQn;
        }
        data.actualQn = 0;
        data.timeStamp = 0;
        return true;
    }

    private static void clearDash(PlayerData data) {
        data.dashData = null;
        data.indexedDash = null;
        data.audioUrl = "";
        data.audioUrls.clear();
        data.timeStamp = 0;
    }

    static boolean selectOnlineDashTracks(PlayerData data, int exactQuality) throws PlaybackQualityUnavailable {
        return selectOnlineDashTracks(data, exactQuality, false);
    }

    static boolean selectOnlineDashTracks(PlayerData data, int exactQuality, boolean allowUncheckedDecoder)
            throws PlaybackQualityUnavailable {
        boolean playable = selectPlaybackTracks(data, allowUncheckedDecoder ? exactQuality : 0);
        if (exactQuality == 0 || (playable && data.actualQn == exactQuality)) return playable;

        boolean decoderRejected = rejectedByDecoder(data, exactQuality);
        clearDash(data);
        clearDownloadCandidate(data);
        data.qn = exactQuality;
        if (decoderRejected) throw decoderRejectedQuality(exactQuality);
        throw unavailableQuality(exactQuality);
    }

    static boolean selectPlaybackTracks(PlayerData data) {
        return selectPlaybackTracks(data, 0);
    }

    private static boolean selectPlaybackTracks(PlayerData data, int uncheckedTarget) {
        data.indexedDash = null;
        DashAudioStream audio = AudioTrackPicker.pick(data.dashData);
        if (audio == null || audio.codecs == null || !audio.codecs.startsWith("mp4a")) return false;
        ArrayList<String> sounds = buildMediaCandidates(audio.baseUrl, audio.backupUrl);
        if (sounds.isEmpty()) return false;
        Map<Integer, DashVideoStream> selectedVideo = new HashMap<>();
        Map<Integer, ArrayList<String>> streams = new java.util.TreeMap<>(java.util.Collections.reverseOrder());
        // 同档优先 AVC。仅在有合适的硬解码器时使用 HEVC。
        for (int codec : new int[]{7, 12}) {
            for (DashVideoStream track : data.dashData.videoStreams) {
                if (track.codecid != codec || streams.containsKey(track.id)) continue;
                if (!DashDecoderSupport.supports(track)) continue;
                ArrayList<String> pictures = buildMediaCandidates(track.baseUrl, track.backupUrl);
                if (!pictures.isEmpty()) {
                    streams.put(track.id, pictures);
                    selectedVideo.put(track.id, track);
                }
            }
        }
        // Try an unchecked stream only for the exact quality explicitly confirmed by the user.
        // Still prefer any checked candidate of that quality; do not accept new codecs or raw URLs.
        if (uncheckedTarget > 0 && data.qn == uncheckedTarget && !streams.containsKey(uncheckedTarget)) {
            for (int codec : new int[]{7, 12}) {
                for (DashVideoStream track : data.dashData.videoStreams) {
                    if (!canTryUncheckedDecoder(track, uncheckedTarget) || track.codecid != codec) continue;
                    ArrayList<String> pictures = buildMediaCandidates(track.baseUrl, track.backupUrl);
                    if (!pictures.isEmpty()) {
                        streams.put(uncheckedTarget, pictures);
                        selectedVideo.put(uncheckedTarget, track);
                        break;
                    }
                }
                if (streams.containsKey(uncheckedTarget)) break;
            }
        }
        Map<String, Integer> levels = PlaybackQualityPolicy.choices(true);
        ArrayList<String> names = new ArrayList<>();
        ArrayList<Integer> values = new ArrayList<>();
        int selected = 0;
        for (int id : streams.keySet()) {
            for (Map.Entry<String, Integer> entry : levels.entrySet()) {
                if (entry.getValue() != id) continue;
                values.add(id);
                names.add(entry.getKey());
                if (selected == 0 && id <= data.qn) selected = id;
            }
        }
        if (selected == 0) return false;
        data.qn = selected;
        data.actualQn = selected;
        data.qnStrList = names.toArray(new String[0]);
        data.qnValueList = new int[values.size()];
        for (int i = 0; i < values.size(); i++) data.qnValueList[i] = values.get(i);
        data.videoUrls = streams.get(selected);
        data.videoUrl = data.videoUrls.get(0);
        data.audioUrls = sounds;
        data.audioUrl = sounds.get(0);
        data.indexedDash = DashPlaybackSelection.of(selectedVideo.get(selected), audio,
                data.videoUrls, data.audioUrls);
        return true;
    }

    public static void getVideoDash(PlayerData playerData) throws IOException, JSONException {
        getVideoDash(playerData, 16);
    }

    /**
     * DASH 取流。fnval 是位掩码：16=基础 DASH，4048=DASH|HDR|4K|杜比|8K|AV1 全开——
     * 4K(qn=120) 及以上不带对应位时服务端不会返回该清晰度的流。
     */
    public static void getVideoDash(PlayerData playerData, int fnval) throws IOException, JSONException {
        getVideoDash(playerData, fnval, false);
    }

    private static void getVideoDash(PlayerData playerData, int fnval, boolean fourK) throws IOException, JSONException {
        getVideoDash(playerData, fnval, fourK, false, PlayerApi::fetchVideoPlayUrl);
    }

    /** Same exact-quality policy for download preflight and the actual queued worker. */
    public static void getVideoDashForDownload(PlayerData playerData) throws IOException, JSONException {
        // Request the high-quality capability bits used by the chooser; account permissions or
        // available qualities are still entirely decided by the server response.
        getVideoDashForDownload(playerData, PlayerApi::fetchVideoPlayUrl);
    }

    static void getVideoDashForDownload(PlayerData playerData, VideoRequest request) throws IOException, JSONException {
        getVideoDash(playerData, 4048, false, true, request);
    }

    interface VideoRequest {
        JSONObject fetch(String url) throws IOException, JSONException;
    }

    private static JSONObject fetchVideoPlayUrl(String url) throws IOException, JSONException {
        return NetWorkUtil.getJson(ConfInfoApi.signWBI(url), NetWorkUtil.webHeaders);
    }

    public static final class DownloadQualityUnavailable extends JSONException {
        private DownloadQualityUnavailable() {
            super("服务器未返回所选清晰度的完整音视频，请重新选择");
        }
    }

    private static void clearDownloadCandidate(PlayerData data) {
        data.videoUrl = "";
        data.videoUrls.clear();
        data.actualQn = 0;
    }

    private static boolean selectExactDownloadVideo(PlayerData data) {
        clearDownloadCandidate(data);
        if (data.dashData == null || data.dashData.videoStreams == null) return false;
        for (DashVideoStream track : data.dashData.videoStreams) {
            if (track == null || track.id != data.qn) continue;
            ArrayList<String> candidates = buildMediaCandidates(track.baseUrl, track.backupUrl);
            if (candidates.isEmpty()) continue;
            data.videoUrls = candidates;
            data.videoUrl = candidates.get(0);
            data.actualQn = track.id;
            return true;
        }
        return false;
    }

    static boolean isExactDownloadVideo(PlayerData data) {
        return data.qn > 0 && data.actualQn == data.qn && !data.videoUrls.isEmpty();
    }

    private static PlayUrlData getVideoDash(PlayerData playerData, int fnval, boolean fourK,
                                            boolean exactDownloadQuality, VideoRequest request) throws IOException, JSONException {
        if (exactDownloadQuality) {
            // Never allow a reused request to supply a previous candidate for this exact-quality check.
            clearDash(playerData);
            clearDownloadCandidate(playerData);
        }
        playerData.danmakuUrl = "https://comment.bilibili.com/" + playerData.cid + ".xml";
        String url = "https://api.bilibili.com/x/player/wbi/playurl?avid=" + playerData.aid + "&cid=" + playerData.cid + "&qn=" + playerData.qn + "&fnval=" + fnval + (fourK ? "&fourk=1" : "") + "&fnver=0&platform=pc&voice_balance=1&gaia_source=pre-load&isGaiaAvoided=true";
        String json = request.fetch(url).toString();
        ApiResponse<PlayUrlData> resp = GsonUtil.fromJson(json, new com.google.gson.reflect.TypeToken<ApiResponse<PlayUrlData>>(){}.getType());
        if (resp == null || !resp.isSuccess() || resp.data == null) throw new JSONException("获取播放地址失败");
        PlayUrlData data = resp.data;

        if (data.dash != null) {
            playerData.dashData = data.dash;
            playerData.durationMs = data.timelength;  //弹幕分段数按真实时长算（F4）
            if (exactDownloadQuality) {
                if (!selectExactDownloadVideo(playerData)) {
                    getExactSingleFileForDownload(playerData, request);
                    return data;
                }
            } else {
                DashVideoStream vs = playerData.dashData.getVideoStream(playerData.qn);
                if (vs != null) {
                    playerData.videoUrls = buildMediaCandidates(vs.baseUrl, vs.backupUrl);
                    playerData.videoUrl = playerData.videoUrls.isEmpty() ? vs.baseUrl : playerData.videoUrls.get(0);
                }
            }
            DashAudioStream as = playerData.dashData.getBestAudioStream();
            if (as != null) {
                playerData.audioUrls = buildMediaCandidates(as.baseUrl, as.backupUrl);
                playerData.audioUrl = playerData.audioUrls.isEmpty() ? as.baseUrl : playerData.audioUrls.get(0);
            }
            if (exactDownloadQuality && playerData.audioUrls.isEmpty()) {
                // The queued DASH job promises playable audio+video; only a verified muxed
                // single file may replace the pair when the manifest has no usable audio.
                getExactSingleFileForDownload(playerData, request);
                return data;
            }
            //解析层曾经"静默成功"：dash 字段在、但流全空（Gson 字段名对不上），
            //调用方拿到 null 只会提示"没有可用的音频流"，把解析 bug 伪装成内容问题
            if (playerData.videoUrls.isEmpty() && playerData.audioUrls.isEmpty())
                throw new JSONException("DASH 解析结果为空：音视频流都未取到");
        } else {
            if (exactDownloadQuality) getExactSingleFileForDownload(playerData, request);
            else loadVideo(playerData, true, request);
            return data;
        }

        //last_play_cid/last_play_time 是 aid 级"上次播放"数据：进度只属于 last_play_cid 那一P。
        //请求的 cid 与上次播放的 cid 不一致时（多P视频换P续播）不能把别人的进度套在本P上，应从头播
        playerData.cidHistory = data.last_play_cid;
        playerData.progress = PlayerProgressRules.adoptLastPlayTime(data.last_play_cid, playerData.cid, data.last_play_time);
        if (playerData.cidHistory == 0) { playerData.cidHistory = playerData.cid; playerData.progress = 0; }
        //评论时间戳跳转：外部已明确指定起播位置，不能被服务端历史进度覆盖
        if (playerData.forceProgressMs > 0) playerData.progress = playerData.forceProgressMs;

        if (data.accept_description != null && data.accept_quality != null) {
            String[] qnStrList = data.accept_description.toArray(new String[0]);
            int[] qnValueList = new int[data.accept_quality.size()];
            for (int i = 0; i < qnValueList.length; i++) qnValueList[i] = data.accept_quality.get(i);
            playerData.qnStrList = qnStrList; playerData.qnValueList = qnValueList;
        }
        return data;
    }

    private static void getExactSingleFileForDownload(PlayerData data, VideoRequest request)
            throws IOException, JSONException {
        // Avoid remuxing stale audio after switching to an already-muxed durl.
        clearDash(data);
        clearDownloadCandidate(data);
        try {
            getVideo(data, true, request);
            if (isExactDownloadVideo(data)) return;
        } catch (SegmentedDownload segmented) {
            throw segmented;
        } catch (JSONException unavailable) {
            // Missing durl cannot provide playable audio+video either.
        }
        clearDownloadCandidate(data);
        data.timeStamp = 0;
        throw new DownloadQualityUnavailable();
    }

    /** Refetches must not treat an earlier MP4 response quality as a new preference. */
    static boolean prepareSingleFileRequest(PlayerData data, boolean download, long now) {
        if (data.videoUrl != null && !data.videoUrl.isEmpty() && data.timeStamp > 0
                && now - data.timeStamp < 600_000) return false;
        if (!download && data.isVideo() && data.actualQn > 0 && data.qn == data.actualQn
                && PlaybackQualityPolicy.valid(data.requestedQn)) {
            data.qn = PlaybackQualityPolicy.effective(data.requestedQn);
        }
        data.timeStamp = 0;
        return true;
    }

    public static void getVideo(PlayerData playerData, boolean download) throws IOException, JSONException {
        getVideo(playerData, download, PlayerApi::fetchVideoPlayUrl);
    }

    public static final class SegmentedDownload extends JSONException {
        private SegmentedDownload() {
            super("暂不支持缓存分段视频");
        }
    }

    /** 只在普通缓存启用续传时调用。返回服务端确认的单文件字节数，0 表示只能整份下载。 */
    public static long getMp4ForDownload(PlayerData data) throws IOException, JSONException {
        return getMp4ForDownload(data, PlayerApi::fetchVideoPlayUrl);
    }

    static long getMp4ForDownload(PlayerData data, VideoRequest request) throws IOException, JSONException {
        // 强制重新取流，不能用预取候选数量推断原始 durl 分段数。
        data.timeStamp = 0;
        PlayUrlData raw = loadVideo(data, true, request);
        verifySingleDownloadDurl(raw, data);
        if (data.actualQn <= 0 || data.actualQn != data.qn || raw.format == null
                || !raw.format.matches("mp4[0-9]*")) return 0;
        return Math.max(0, raw.durl.get(0).size);
    }

    static void getVideo(PlayerData playerData, boolean download, VideoRequest request)
            throws IOException, JSONException {
        if (download) playerData.timeStamp = 0;
        PlayUrlData raw = loadVideo(playerData, download, request);
        if (download) verifySingleDownloadDurl(raw, playerData);
    }

    private static void verifySingleDownloadDurl(PlayUrlData raw, PlayerData data) throws SegmentedDownload {
        if (raw != null && raw.durl != null && raw.durl.size() == 1) return;
        // durl items are ordered media segments, NOT alternate CDN addresses.
        // No downloader may publish just the first segment as a finished video.
        clearDownloadCandidate(data);
        data.timeStamp = 0;
        throw new SegmentedDownload();
    }

    private static PlayUrlData loadVideo(PlayerData playerData, boolean download, VideoRequest request)
            throws IOException, JSONException {
        if (!prepareSingleFileRequest(playerData, download, System.currentTimeMillis())) return null;
        playerData.danmakuUrl = "https://comment.bilibili.com/" + playerData.cid + ".xml";
        boolean html5 = !download && "mtvPlayer".equals(SharedPreferencesUtil.getString("player", ""));
        String url = "https://api.bilibili.com/x/player/wbi/playurl?avid=" + playerData.aid + "&cid=" + playerData.cid + (html5 ? "&high_quality=1" : "") + "&qn=" + playerData.qn + "&fnval=1&fnver=0&platform=" + (html5 ? "html5" : "pc") + "&voice_balance=1&gaia_source=pre-load&isGaiaAvoided=true";
        String json = request.fetch(url).toString();
        ApiResponse<PlayUrlData> resp = GsonUtil.fromJson(json, new com.google.gson.reflect.TypeToken<ApiResponse<PlayUrlData>>(){}.getType());
        if (resp == null || !resp.isSuccess() || resp.data == null) throw new JSONException("获取播放地址失败");
        PlayUrlData data = resp.data;
        playerData.durationMs = data.timelength;  //弹幕分段数按真实时长算（F4）
        if (data.durl == null || data.durl.isEmpty() || data.durl.get(0) == null) throw new JSONException("durl is empty");
        playerData.actualQn = data.quality > 0 ? data.quality : 0;
        if (IjkBackend.supportsDash() && !download && playerData.actualQn > 0) playerData.qn = playerData.actualQn;
        playerData.videoUrls = buildMediaCandidates(data.durl.get(0).url, data.durl.get(0).backup_url);
        playerData.videoUrl = playerData.videoUrls.isEmpty() ? data.durl.get(0).url : playerData.videoUrls.get(0);
        playerData.cidHistory = data.last_play_cid; playerData.progress = PlayerProgressRules.adoptLastPlayTime(data.last_play_cid, playerData.cid, data.last_play_time);
        if (playerData.cidHistory == 0) { playerData.cidHistory = playerData.cid; playerData.progress = 0; }
        //评论时间戳跳转：保留外部指定的起播位置，跳过历史进度
        if (playerData.forceProgressMs > 0) playerData.progress = playerData.forceProgressMs;
        if (data.accept_description != null && data.accept_quality != null) {
            playerData.qnStrList = data.accept_description.toArray(new String[0]);
            int[] qnValueList = new int[data.accept_quality.size()];
            for (int i = 0; i < qnValueList.length; i++) qnValueList[i] = data.accept_quality.get(i);
            playerData.qnValueList = qnValueList;
        }
        // 只有成功取得地址才能命中后续预取缓存。
        if (playerData.videoUrl == null || playerData.videoUrl.isEmpty()) throw new JSONException("empty video URL");
        playerData.timeStamp = System.currentTimeMillis();
        return data;
    }

    /** 分P 列表项（音频队列展开多P 时用） */
    public static class PageInfo {
        public long cid;
        public int page;
        public String part = "";
        public long duration;
    }

    /**
     * 取稿件的分P 列表（{@code x/player/pagelist}）。
     *
     * <p>音频队列里的条目只带收藏夹给的 cid（等于第一P 的 cid），多P 稿件的其余分P
     * 从来没有进过队列——这就是"听歌模式播不了其它分P"的原因。播放某一项时按 aid 拉一次
     * 分P 列表，把其余分P 依次插到它后面即可，队列模型不需要改。
     */
    public static List<PageInfo> getPageList(long aid) throws IOException, JSONException {
        String url = "https://api.bilibili.com/x/player/pagelist?aid=" + aid + "&jsonp=jsonp";
        JSONObject all = NetWorkUtil.getJson(url, NetWorkUtil.webHeaders);
        List<PageInfo> pages = new ArrayList<>();
        if (all == null) return pages;
        org.json.JSONArray array = all.optJSONArray("data");
        if (array == null) return pages;
        for (int i = 0; i < array.length(); i++) {
            JSONObject node = array.optJSONObject(i);
            if (node == null) continue;
            PageInfo info = new PageInfo();
            info.cid = node.optLong("cid", 0);
            info.page = node.optInt("page", i + 1);
            info.part = node.optString("part", "");
            info.duration = node.optLong("duration", 0);
            if (info.cid > 0) pages.add(info);
        }
        return pages;
    }

    /** 外部播放器沿用既有取流方式；离线缓存使用严格的 getBangumiForDownload。 */
    public static void getBangumi(PlayerData data) throws IOException, JSONException {
        getBangumi(data, false, true, NetWorkUtil::getJson);
    }

    /** 缓存不能把分段列表的第一段当成完整剧集，也不需要查询观看历史。 */
    public static void getBangumiForDownload(PlayerData data) throws IOException, JSONException {
        getBangumiForDownload(data, NetWorkUtil::getJson);
    }

    static void getBangumiForDownload(PlayerData data, PgcRequest request)
            throws IOException, JSONException {
        clearDownloadCandidate(data);
        getBangumi(data, false, false, url -> {
            JSONObject response = request.get(url);
            // Cache links must come from a successful response. A denial is not a
            // schema mismatch and must never send the download down the v1 fallback.
            JSONObject result = response == null ? null : response.optJSONObject("result");
            JSONObject info = result == null ? null : result.optJSONObject("video_info");
            if (response == null || !"0".equals(String.valueOf(response.opt("code")))
                    || result == null || (url.startsWith(PGC_PLAYURL_V2) && info == null)
                    || !allowsFullCache(result)
                    || blockedCacheStream(result) || blockedCacheStream(info)
                    || blockedCacheStream(result.optJSONObject("arc"))) {
                throw new JSONException("番剧缓存链接不可用");
            }
            return response;
        }, 0, false, true);
    }

    /** Optional v2 gate: absent for older schemas; when present, require a full episode. */
    private static boolean allowsFullCache(JSONObject result) {
        if (!result.has("play_check")) return true;
        JSONObject check = result.optJSONObject("play_check");
        if (check == null) return false;
        if (check.has("can_play") && !Boolean.TRUE.equals(check.opt("can_play"))) return false;
        if (check.has("play_detail") && !"PLAY_WHOLE".equals(check.opt("play_detail"))) return false;
        return check.isNull("limit_play_reason") || "".equals(check.opt("limit_play_reason"));
    }

    private static boolean blockedCacheStream(JSONObject stream) {
        if (stream == null) return false;
        if (stream.has("code") && !"0".equals(String.valueOf(stream.opt("code")))) return true;
        if (!stream.isNull("not_playable_reason")) return true;
        if (stream.has("allow_download")) {
            String value = String.valueOf(stream.opt("allow_download"));
            if (!"1".equals(value) && !"true".equals(value)) return true;
        }
        for (String flag : new String[]{"is_preview", "is_drm"}) {
            if (!stream.has(flag)) continue;
            String value = String.valueOf(stream.opt(flag));
            if (!"0".equals(value) && !"false".equals(value)) return true;
        }
        return false;
    }

    /** 换清晰度沿用播放器当前位置，不再查询历史，播放失败时强制单文件。 */
    public static void reloadBangumi(PlayerData data, boolean fallback) throws IOException, JSONException {
        getBangumi(data, !fallback && IjkBackend.dashEnabled(), false, NetWorkUtil::getJson);
    }

    /** Same exact manual selection policy for the built-in PGC player. */
    public static void reloadBangumiForManualQuality(PlayerData data, boolean allowUncheckedDecoder)
            throws IOException, JSONException {
        getBangumi(data, IjkBackend.dashEnabled(), false, NetWorkUtil::getJson,
                data.qn, allowUncheckedDecoder);
    }

    interface PgcRequest {
        JSONObject get(String url) throws IOException, JSONException;
    }

    private static PgcPlayUrlData requestBangumiV2(PlayerData data, NetWorkUtil.FormData params,
                                                  boolean dash, PgcRequest request, int manualQuality,
                                                  boolean allowUncheckedDecoder) throws IOException, JSONException {
        params.put("fnval", dash ? 4048 : 1);
        if (dash) params.put("fourk", 1);
        else params.remove("fourk");
        PgcPlayUrlResult response = GsonUtil.fromJson(
                request.get(PGC_PLAYURL_V2 + params).toString(), PgcPlayUrlResult.class);
        PgcPlayUrlData result = response == null ? null : response.result;
        PlayUrlData stream = result == null ? null : result.video_info;
        if (dash && stream != null && stream.dash != null) {
            data.dashData = stream.dash;
            boolean picked = selectPlaybackTracks(data, allowUncheckedDecoder ? manualQuality : 0);
            if (!picked || (manualQuality > 0 && data.actualQn != manualQuality)) {
                boolean rejected = manualQuality > 0 && rejectedByDecoder(data, manualQuality);
                clearDash(data);
                if (manualQuality > 0) {
                    clearDownloadCandidate(data);
                    data.qn = manualQuality;
                }
                if (rejected) throw decoderRejectedQuality(manualQuality);
            }
        }
        return result;
    }

    private static void applyBangumiFileQuality(PlayerData data, PlayUrlData stream) {
        data.actualQn = stream.quality > 0 ? stream.quality : 0;
        if (data.actualQn > 0) data.qn = data.actualQn;
        if (stream.accept_quality != null && !stream.accept_quality.isEmpty()
                && stream.accept_description != null && stream.accept_description.size() == stream.accept_quality.size()
                && !stream.accept_quality.contains(null) && !stream.accept_description.contains(null)) {
            data.qnStrList = stream.accept_description.toArray(new String[0]);
            data.qnValueList = new int[stream.accept_quality.size()];
            for (int i = 0; i < data.qnValueList.length; i++) data.qnValueList[i] = stream.accept_quality.get(i);
            return;
        }
        // 切换时播放器会保留旧列表，必须明确替换，避免继续展示上一条 DASH 流的档位。
        String name = "当前画质";
        for (Map.Entry<String, Integer> entry : PlaybackQualityPolicy.choices(true).entrySet()) {
            if (entry.getValue() == stream.quality) name = entry.getKey();
        }
        data.qnStrList = new String[]{name};
        data.qnValueList = new int[]{data.qn};
    }

    private static boolean hasDurl(PlayUrlData stream) {
        return stream != null && stream.durl != null && !stream.durl.isEmpty()
                && stream.durl.get(0) != null && stream.durl.get(0).url != null
                && !stream.durl.get(0).url.isEmpty();
    }

    // For caching, presence of the segment list decides whether v1 is needed.
    // Validate its *entire* shape and its primary + backup candidates below.
    private static boolean hasPgcFile(PlayUrlData stream, boolean download) {
        return download ? stream != null && stream.durl != null && !stream.durl.isEmpty()
                : hasDurl(stream);
    }

    /**
     * 番剧取流 + 续播位置。
     *
     * <p>取流走 {@code pgc/player/web/v2/playurl}（PiliPlus 同款）：只有 v2 的响应里带
     * {@code play_view_business_info.user_status.watch_progress}，那是"这一集自己的观看进度"；
     * 老 v1 接口的 result 里完全没有这些字段，只能靠季级状态兜底。
     * v2 取不到 durl（服务端返回了业务错误/接口形态变化）时回退 v1：能播，但本轮拿不到集级进度；
     * v2 在网络层失败则直接快速失败——v1 也走同一套网络栈，再试一轮只会把等待翻倍。
     */
    static void getBangumi(PlayerData playerData, boolean dash, boolean resume, PgcRequest request)
            throws IOException, JSONException {
        getBangumi(playerData, dash, resume, request, 0, false);
    }

    static void getBangumi(PlayerData playerData, boolean dash, boolean resume, PgcRequest request,
                           int manualQuality, boolean allowUncheckedDecoder)
            throws IOException, JSONException {
        getBangumi(playerData, dash, resume, request, manualQuality, allowUncheckedDecoder, false);
    }

    private static void getBangumi(PlayerData playerData, boolean dash, boolean resume, PgcRequest request,
                                   int manualQuality, boolean allowUncheckedDecoder, boolean exactDownload)
            throws IOException, JSONException {
        clearDash(playerData);
        playerData.actualQn = 0;
        String session = ToolsUtil.md5(String.valueOf(System.currentTimeMillis() - SystemClock.currentThreadTimeMillis()));
        //season_type 用调用方带来的真实值：硬编码 1 在「国创/电视剧/综艺」等分区会让服务端
        //按错误的剧集类型取流，可能干脆不返回 play_view_business_info.user_status.watch_progress，
        //集级续播的第 1 层会直接失效。没有真实值时仍兜底为 1（番剧），与修复前行为一致
        int realSeasonType = playerData.seasonType != 0 ? playerData.seasonType : 1;
        NetWorkUtil.FormData params = new NetWorkUtil.FormData().setUrlParam(true)
                .put("aid", playerData.aid).put("cid", playerData.cid).put("fnval", 1).put("fnver", 0)
                .put("qn", playerData.qn).put("season_type", realSeasonType)
                .put("session", session).put("platform", "pc");
        //番剧进度是按集(ep_id)保存的，请求必须带上目标集；season_id 用于兜底查季级状态
        if (playerData.epid != 0) params.put("ep_id", playerData.epid);
        if (playerData.seasonId != 0) params.put("season_id", playerData.seasonId);

        PlayUrlData stream = null;
        WatchProgress watchProgress = null;
        //服务端自己认定的集身份：epid 缺失（从历史/搜索进来只有 cid）时也拿得到，用于给进度做身份校验
        long confirmedEpid = 0;
        boolean otherEpisode = false;
        try {
            PgcPlayUrlData v2 = null;
            if (dash) {
                try {
                    v2 = requestBangumiV2(playerData, params, true, request, manualQuality, allowUncheckedDecoder);
                } catch (PlaybackQualityUnavailable unavailable) {
                    throw unavailable;
                } catch (JSONException | RuntimeException unavailable) {
                    clearDash(playerData);
                    Logu.w("player", "番剧 DASH 解析失败，回退 MP4");
                }
            }
            // 优先复用响应自带的 durl。双轨不可用时仍先请求 v2，保留集级进度与片头片尾。
            if (playerData.dashData == null && (v2 == null || !hasDurl(v2.video_info))) {
                v2 = requestBangumiV2(playerData, params, false, request, 0, false);
            }
            if (exactDownload && (v2 == null || v2.video_info == null))
                throw new JSONException("番剧缓存响应格式无效");
            if (v2 != null) {
                stream = v2.video_info;
                PgcBusinessInfo business = v2.play_view_business_info;
                if (business != null) {
                    if (business.episode_info != null) {
                        confirmedEpid = business.episode_info.ep_id;
                        otherEpisode = (playerData.epid > 0 && confirmedEpid > 0 && confirmedEpid != playerData.epid)
                                || (business.episode_info.cid > 0 && business.episode_info.cid != playerData.cid);
                        //响应的流与请求的流必须是同一条，否则说明服务端按别的 cid 回的，
                        //这时它的进度字段不属于本集，直接丢弃（身份与位置必须来自同一条数据）
                        if (business.episode_info.cid != 0 && business.episode_info.cid != playerData.cid) {
                            ProgressDiag.log("服务端进度", "响应 cid=" + business.episode_info.cid
                                    + " 与请求 cid=" + playerData.cid + " 不一致，丢弃进度字段");
                            confirmedEpid = 0;
                        } else if (business.user_status != null) {
                            watchProgress = business.user_status.watch_progress;
                        }
                    } else if (business.user_status != null) {
                        watchProgress = business.user_status.watch_progress;
                    }
                }
            }
        } catch (PlaybackQualityUnavailable unavailable) {
            throw unavailable;
        } catch (IOException e) {
            //网络层失败（超时/断网）时不再回退 v1：getJson 内部自带重试（api_retry_max_times，默认 5 次），
            //v2 已经把重试额度用完，再对 v1 重复一轮只会把"起播失败"的等待翻倍，而结果必然相同
            ProgressDiag.log("番剧取流", "v2 网络异常，快速失败不回退 v1: " + e);
            throw e;
        } catch (Exception e) {
            // Cache requests fail closed on denied, malformed or ambiguous responses.
            if (exactDownload) throw new JSONException("获取番剧缓存地址失败");
            //响应解析失败（服务端返回了非预期结构）才回退 v1：接口形态可能变化，老接口还能撑一阵
            ProgressDiag.log("番剧取流", "v2 响应异常，回退 v1: " + e);
        }
        if (exactDownload && otherEpisode) throw new DownloadQualityUnavailable();
        if (playerData.dashData == null && !hasPgcFile(stream, exactDownload)) {
            ProgressDiag.log("番剧取流", "v2 未取到 durl，回退 v1（本轮无集级进度字段）epid=" + playerData.epid);
            PlayUrlResult v1 = GsonUtil.fromJson(
                    request.get(PGC_PLAYURL_V1 + params).toString(), PlayUrlResult.class);
            if (v1 == null || !hasPgcFile(v1.result, exactDownload))
                throw new JSONException("获取番剧播放地址失败");
            stream = v1.result;
            watchProgress = null;
            confirmedEpid = 0;
            otherEpisode = false;
        }
        if (exactDownload) {
            if (stream.durl.size() != 1) throw new SegmentedDownload();
            if (stream.durl.get(0) == null || (playerData.qn > 0 && stream.quality != playerData.qn))
                throw new DownloadQualityUnavailable();
        }
        //续播解析用的集身份：优先调用方给的 epid，缺失时用服务端回显的 ep_id。
        //顺便补齐 playerData.epid——历史/搜索入口只有 cid，缺了它播放器的心跳上报会整条跳过
        long identityEpid = playerData.epid != 0 ? playerData.epid : confirmedEpid;
        if (playerData.epid == 0 && identityEpid != 0) playerData.epid = identityEpid;

        if (playerData.dashData == null) {
            DurlItem file = stream.durl.get(0);
            playerData.videoUrls = buildMediaCandidates(file.url, file.backup_url);
            if (exactDownload && playerData.videoUrls.isEmpty()) throw new DownloadQualityUnavailable();
            playerData.videoUrl = playerData.videoUrls.isEmpty() ? file.url : playerData.videoUrls.get(0);
            applyBangumiFileQuality(playerData, stream);
        }
        playerData.danmakuUrl = "https://comment.bilibili.com/" + playerData.cid + ".xml";
        playerData.cidHistory = playerData.cid;
        playerData.durationMs = stream.timelength;  //弹幕分段数按真实时长算（F4）
        //片头/片尾片段：随取流响应一起下发，直接交给播放器做跳过判定（派生的展示数据，取不到就是 null）
        playerData.clipInfoList = stream.clip_info_list;
        if (!resume) return;
        ProgressDiag.log("服务端进度", "epid=" + playerData.epid + "/服务端=" + confirmedEpid
                + " v2 watch_progress=" + describeWatchProgress(watchProgress)
                + " timelength=" + stream.timelength);
        long lastProgress = getEpisodeProgressMs(playerData.aid, playerData.cid, identityEpid,
                playerData.seasonId, watchProgress, stream.timelength);
        if (lastProgress > 0)
            Logu.d("history-last", "番剧续播命中 epid=" + playerData.epid + " " + lastProgress + "ms");
        else
            Logu.w("history-last", "番剧未取到本集续播进度，从头播放 epid=" + playerData.epid
                    + " aid=" + playerData.aid + " cid=" + playerData.cid);
        playerData.progress = normalizeProgress(lastProgress, stream.timelength);
        //评论时间戳跳转：番剧链路同样尊重外部指定的起播位置
        if (playerData.forceProgressMs > 0) playerData.progress = playerData.forceProgressMs;
        ProgressDiag.log("开播续播", "「" + playerData.title + "」epid=" + playerData.epid
                + " aid=" + playerData.aid + " cid=" + playerData.cid + " bvid=" + playerData.bvid
                + " sid=" + playerData.seasonId + " subType=" + playerData.seasonType
                + " timelength=" + stream.timelength
                + " 原始=" + lastProgress + "ms → 最终=" + playerData.progress + "ms");
    }

    public static String describeWatchProgress(WatchProgress wp) {
        if (wp == null) return "无（v1 回退或字段缺失）";
        return "{current=" + wp.current_watch_progress + ",last_ep_id=" + wp.last_ep_id + ",last_time=" + wp.last_time + "}";
    }

    /** 只回读 v2 取流接口的 watch_progress（诊断用：确认本集进度有没有真的落库，不参与播放决策）。 */
    public static WatchProgress queryPgcWatchProgress(long aid, long cid, long epid, long seasonId) {
        return queryPgcWatchProgress(aid, cid, epid, seasonId, 0);
    }

    /**
     * 同上，可指定真实 season_type。
     * 回读必须与取流用同一组参数，否则在非番剧分区（国创/电视剧/综艺）上会出现
     * "取流拿得到进度、自检却说没落库"的假阴性。
     */
    public static WatchProgress queryPgcWatchProgress(long aid, long cid, long epid, long seasonId, int seasonType) {
        try {
            String session = ToolsUtil.md5(String.valueOf(System.currentTimeMillis() - SystemClock.currentThreadTimeMillis()));
            NetWorkUtil.FormData params = new NetWorkUtil.FormData().setUrlParam(true)
                    .put("aid", aid).put("cid", cid).put("fnval", 1).put("fnver", 0).put("qn", 32)
                    .put("season_type", seasonType != 0 ? seasonType : 1)
                    .put("session", session).put("platform", "pc");
            if (epid != 0) params.put("ep_id", epid);
            if (seasonId != 0) params.put("season_id", seasonId);
            PgcPlayUrlResult v2 = GsonUtil.fromJson(
                    NetWorkUtil.getJson(PGC_PLAYURL_V2 + params).toString(), PgcPlayUrlResult.class);
            if (v2 == null || v2.result == null || v2.result.play_view_business_info == null
                    || v2.result.play_view_business_info.user_status == null) return null;
            return v2.result.play_view_business_info.user_status.watch_progress;
        } catch (Exception e) {
            ProgressDiag.log("服务端进度", "回读 v2 watch_progress 失败: " + e);
            return null;
        }
    }

    /**
     * 查询稿件/剧集的"上次播放进度"（毫秒，取不到时为 0）。
     * 投稿视频可从 playurl 的 last_play_time 拿到，但番剧的 playurl 不返回该字段，
     * 因此统一走 x/player/wbi/v2（与 {@link #getSubtitleLinks(long, long)} 是同一个接口）。
     *
     * @param allowSeasonScoped true 表示调用方已经独立证明"这一集就是本季最后观看的那一集"，
     *                          此时即使 last_play_cid 对不上（番剧的该字段服务端基本不维护，
     *                          而 last_play_time 其实是按季保存的）也可以采纳——这是不丢续播能力的关键；
     *                          false 时严格配对，避免把别一集/别一分P的位置套上来。
     */
    public static long getLastPlayProgress(long aid, long cid, boolean allowSeasonScoped) {
        try {
            String json = NetWorkUtil.getJson(ConfInfoApi.signWBI("https://api.bilibili.com/x/player/wbi/v2?aid=" + aid + "&cid=" + cid)).toString();
            SubtitleLinkData data = GsonUtil.fromJson(json, SubtitleLinkData.class);
            if (data == null || data.data == null) {
                ProgressDiag.log("wbi/v2", "响应为空或未登录 aid=" + aid + " cid=" + cid);
                return 0;
            }
            long rawLastPlayTime = data.data.last_play_time;
            long lastPlayTime;
            String how;
            if (allowSeasonScoped) {
                //已由季级状态证明"本集就是本季最近观看的那一集"：last_play_time 此刻在语义上就等于本集位置
                lastPlayTime = rawLastPlayTime > 0 ? rawLastPlayTime : 0;
                how = "季级证明后采纳";
            } else {
                lastPlayTime = PlayerProgressRules.adoptLastPlayTime(data.data.last_play_cid, cid, rawLastPlayTime);
                how = lastPlayTime > 0 ? "cid配对采纳" : "cid不配对已丢弃";
            }
            ProgressDiag.log("wbi/v2", "aid=" + aid + " cid=" + cid + " last_play_cid=" + data.data.last_play_cid
                    + " last_play_time=" + rawLastPlayTime + " → " + how + "=" + lastPlayTime);
            if (lastPlayTime <= 0)
                Logu.w("history-last", "未取到本集上次播放进度 aid=" + aid + " cid=" + cid
                        + "（last_play_cid=" + data.data.last_play_cid + " last_play_time=" + rawLastPlayTime + "）");
            else Logu.d("history-last", "aid=" + aid + " cid=" + cid + " last_play_time=" + lastPlayTime);
            return lastPlayTime;
        } catch (Exception e) {
            ProgressDiag.log("wbi/v2", "查询失败: " + e);
            Logu.e("history-last", "获取上次播放进度失败: " + e.getMessage());
            return 0;
        }
    }

    /** 严格配对版本：只有 last_play_cid == cid 才采纳（普通视频/多P视频的既有口径）。 */
    public static long getLastPlayProgress(long aid, long cid) {
        return getLastPlayProgress(aid, cid, false);
    }

    /**
     * 集级续播进度（毫秒，取不到为 0）。番剧每个 episode 有独立 aid/cid，集身份用 epid(集) + cid(流) + aid 表达。
     *
     * <p>口径与 PiliPlus 一致：**不在本地保存任何进度**，读取顺序全部来自服务端的同一条数据
     * （身份与位置写在一起），因此天然不会串集：
     *
     * <ol>
     *   <li>{@code pgc/player/web/v2/playurl} 的 {@code watch_progress.current_watch_progress}——
     *       本次请求这一集自己的续播位置（**毫秒**），直接采用（PiliPlus 就是这么取 {@code lastPlayTime} 的）；</li>
     *   <li>同一个响应里的 {@code last_ep_id}/{@code last_time}：只有 {@code last_ep_id == 本集 epid}
     *       时才拿 {@code last_time}（**毫秒**，注意季级状态接口的同名字段是秒）当本集位置；</li>
     *   <li>季级状态接口 {@code pgc/view/web/season/user/status}（v1 回退或字段缺失时才查）；</li>
     *   <li>观看记录里**这一集自己的**条目（business=pgc 且 cid/epid/oid 全身份命中）。</li>
     * </ol>
     *
     * <p>**番剧绝不回退 {@code x/player/wbi/v2} 的 last_play_time**（v3 之前这么做过，是"跨集串进度"的根因）：
     * 该接口对 PGC 的 last_play_time 是按**季**保存的"本季最近观看位置"，而 last_play_cid 并不可靠
     * ——它不是"真正最后观看的那一集的 cid"，经常就是"最近一次被请求过的 cid"。
     * 于是 `last_play_cid == cid` 的严格配对并不能证明"这个位置属于本集"：
     * 打开一集**从没看过**的新番，cid 配对会通过，而 last_play_time 却是**上一次看的那一集**的位置。
     *
     * <p>四层都证明不了 → 从头播（该集确实没有任何观看记录）。
     *
     * <p>**单位这件事踩过坑，记在这里**：v6 曾按"两个字段相差 1000 倍即换算"做自校准，
     * 结果实测里 {@code current} 与 {@code last_time} 本来就是同一个毫秒值（都是 421000），
     * 被误判成秒再 ×1000，越界丢弃后**每一次续播都变成 0**——表现就是"完全读不到官方客户端已记录的进度"。
     * 现已确认：这两个字段恒为毫秒，不做任何单位猜测（见 {@link WatchProgress}）。
     */
    public static long getEpisodeProgressMs(long aid, long cid, long epid, long seasonId,
                                            WatchProgress watchProgress, long durationMs) {
        ProgressDiag.log("续播查询", "aid=" + aid + " cid=" + cid + " epid=" + epid + " seasonId=" + seasonId
                + " 服务端进度=" + describeWatchProgress(watchProgress));

        //1+2. 服务端按集保存的本集进度 / 同响应的 last_time（配对规则在 PlayerProgressRules）
        PlayerProgressRules.WatchProgressChoice choice = PlayerProgressRules.selectWatchProgress(
                watchProgress != null ? watchProgress.current_watch_progress : 0,
                watchProgress != null ? watchProgress.last_ep_id : 0,
                watchProgress != null ? watchProgress.last_time : 0,
                epid, durationMs);
        long adopted = choice.ms;
        String source = choice.source;
        if (choice.sameValueAsSeason) {
            //仅提示：两者数值相同只是巧合（本集自己看到的位置恰好等于季级那条记录），按集级采用
            ProgressDiag.log("续播结果", "注：本集进度与季级位置数值相同（本集 epid=" + epid
                    + "，季级 last_ep_id=" + watchProgress.last_ep_id + "），仍按集级采用");
        }
        if (choice.overDurationDiscarded) {
            ProgressDiag.log("续播结果", "服务端按集进度 " + watchProgress.current_watch_progress
                    + "ms 超过总时长 " + durationMs + "ms，按从头播放处理");
        }

        //3. v1 回退或字段缺失时才查季级状态接口（多一次请求）
        BangumiApi.SeasonProgress sp = null;
        if (adopted <= 0 && seasonId != 0) {
            sp = BangumiApi.getSeasonProgress(seasonId);
            if (sp.known && sp.lastEpid != 0 && sp.lastEpid == epid && sp.lastProgressMs > 0) {
                adopted = sp.lastProgressMs;
                source = "季级状态接口";
            }
        }
        if (adopted > 0) {
            ProgressDiag.log("续播结果", "采用" + source + ": " + adopted + "ms（epid=" + epid + "）");
            return adopted;
        }

        //4. 观看记录里这一集自己的条目（全身份命中）。
        //
        //   关键修复：不能用「v2 返回了 watch_progress 对象」当作「本集已有记录」。
        //   真机诊断日志（season 1564 整季共享 aid=135433）证实：服务端对这类番剧的
        //   current_watch_progress 语义是「本季最近观看的那一集」，切到别的集后先前那集会被清零——
        //   此时 watch_progress 对象仍然存在（只是 current=0、last_ep_id 指向别的集），
        //   若据此跳过扫描，就把唯一按 epid/cid 分集的观看记录源丢掉了，
        //   表现为「只有最近一集能续播、其它集一律从头播」。
        //
        //   真正的「本集无记录」只在「本集就是本季最近一集、服务端仍说没有位置」时成立。
        //   注意第 1 层因位置越界被丢弃（adopted 归零）时 current 仍 > 0，这里同样不该跳过扫描。
        boolean serverConfirmsNoRecordForThisEp = watchProgress != null
                && PlayerProgressRules.serverConfirmsNoRecord(
                        watchProgress.current_watch_progress, watchProgress.last_ep_id, epid);
        if (serverConfirmsNoRecordForThisEp) {
            ProgressDiag.log("续播结果", "服务端确认本集无记录（本集即最近一集且 current=0），跳过观看记录扫描");
        } else {
            //扫描只在第 1/2/3 层全部未命中时才会走到，页数上限沿用 LOCATE_MAX_PAGES；
            //命中的记录通常就在第一页（刚上报的那条一定在最前），深度扫描只在"很久没看这一集"时发生
            long historyMs = HistoryApi.findEpisodeProgressMs(cid, aid, epid);
            if (historyMs > 0) {
                ProgressDiag.log("续播结果", "采用观看记录: " + historyMs + "ms");
                return historyMs;
            }
        }

        //5. 只有投稿视频才回退 wbi/v2：那种场景 last_play_cid 与 last_play_time 是真正的 aid 级配对数据。
        //   判"是番剧"用 epid 或 seasonId 任一非 0：少数分区条目(花絮/PV)的 epid 可能缺失，
        //   但详情页一定会带上 seasonId，不能因为 epid 缺失就退回会串集的投稿视频口径。
        boolean isPgc = epid != 0 || seasonId != 0;
        ProgressDiag.log("续播结果", "本集无可用续播位置，从头播放（季级 lastEpid="
                + (sp != null ? sp.lastEpid : -1) + " 本集epid=" + epid + " seasonId=" + seasonId + "）"
                + (isPgc ? "；番剧不做 wbi/v2 回退（该接口对 PGC 按季维护，无法证明位置属于本集）" : ""));
        if (isPgc) return 0;

        long wbiMs = getLastPlayProgress(aid, cid, false);
        if (wbiMs > 0) {
            ProgressDiag.log("续播结果", "投稿视频回退 wbi/v2: " + wbiMs + "ms");
            return wbiMs;
        }
        return 0;
    }

    /**
     * last_play_time 官方文档标注为毫秒，但该字段在 x/player/wbi/v2 中未被文档确证。
     * 归一化规则（毫秒/秒自校准、越界丢弃、24 小时上限）在 {@link PlayerProgressRules}，
     * 这里只保留诊断日志：规则本身可独立 JVM 单测，日志不影响返回值。
     */
    private static int normalizeProgress(long raw, long durationMs) {
        int ms = PlayerProgressRules.normalizeProgress(raw, durationMs);
        if (raw > 0 && ms == 0) {
            Logu.e("history-last", "last_play_time 越界/超限已丢弃：" + raw + " / " + durationMs);
        } else if (ms > 0 && ms != raw) {
            Logu.d("history-last", "last_play_time 疑似单位为秒：" + raw);
        }
        return ms;
    }

    public static Intent jumpToPlayer(PlayerData playerData) {
        return jumpToPlayer(playerData, false);
    }

    /**
     * @param forceBuiltInPlayer 强制用内置播放器。
     *
     * <p>第三方源必须强制内置：外部播放器（mtvPlayer/aliangPlayer）拿不到我们解析出来的
     * Referer/UA/Origin，播放请求必然被站点拒绝，用户看到的会是「外部播放器打不开」。
     */
    public static Intent jumpToPlayer(PlayerData playerData, boolean forceBuiltInPlayer) {
        Context context = BiliTerminal.context;
        Intent intent = new Intent();
        String playerChoice = forceBuiltInPlayer
                ? "terminalPlayer"
                : SharedPreferencesUtil.getString("player", "null");
        switch (playerChoice) {
            case "terminalPlayer":
                intent.setClass(context, PlayerActivity.class);
                if (playerData.isLive()) intent.putStringArrayListExtra("liveRoutes", playerData.videoUrls);
                if (IjkBackend.supportsDash() && (playerData.isVideo() || playerData.isBangumi())) {
                    intent.putStringArrayListExtra("videoCandidates", playerData.videoUrls);
                    if (playerData.dashData != null) {
                        intent.putExtra("dashAudio", playerData.audioUrl);
                        intent.putStringArrayListExtra("audioCandidates", playerData.audioUrls);
                        if (playerData.indexedDash != null && IjkBackend.useIndexedDash()) {
                            intent.putExtra(DashPlaybackSelection.EXTRA, playerData.indexedDash.toBundle());
                        }
                    }
                }
                intent.putExtra("url", playerData.videoUrl).putExtra("danmaku", playerData.danmakuUrl).putExtra("title", playerData.title).putExtra("aid", playerData.aid).putExtra("cid", playerData.cid).putExtra("mid", playerData.mid).putExtra("progress", playerData.progress).putExtra("live_mode", playerData.isLive()).putExtra("durationMs", playerData.durationMs);
                //评论时间戳跳转：把强制进度与提示文案带进播放器，起播后跳到指定位置并提示成功
                if (playerData.forceProgressMs > 0) {
                    intent.putExtra("force_progress_ms", playerData.forceProgressMs);
                    intent.putExtra("progress_hint", playerData.progressHint);
                }
                //第三方源：把白名单请求头一起带进播放器；为空时播放器仍走 B 站默认头，行为不变
                if (playerData.extraHeaders != null && !playerData.extraHeaders.isEmpty())
                    intent.putExtra("headers", playerData.extraHeaders);
                if (playerData.isThirdParty()) {
                    intent.putExtra("third_party", true);
                    //第三方弹幕靠「番剧名+集号」匹配，cid 链路拿不到
                    if (playerData.danmakuTitle != null && !playerData.danmakuTitle.isEmpty()) {
                        intent.putExtra("third_danmaku_title", playerData.danmakuTitle);
                        intent.putExtra("third_danmaku_ep", playerData.danmakuEpisode);
                    }
                }
                //番剧维度随播放器携带，播放中才能周期性走心跳接口上报进度（epid=0 即普通视频，无需传 type）
                intent.putExtra("isBangumi", playerData.isBangumi());
                intent.putExtra("epid", playerData.epid).putExtra("seasonId", playerData.seasonId).putExtra("seasonType", playerData.seasonType);
                if (playerData.bvid != null && !playerData.bvid.isEmpty())
                    intent.putExtra("bvid", playerData.bvid);
                //片头/片尾片段随取流结果一起带进播放器。
                //只对内置播放器传：外部播放器有自己的跳过能力，也无从读取本应用的参数
                if (playerData.clipInfoList != null && !playerData.clipInfoList.isEmpty())
                    intent.putParcelableArrayListExtra("clipInfoList",
                            new ArrayList<>(playerData.clipInfoList));
                if (playerData.qnStrList != null && playerData.qnValueList != null) {
                    intent.putExtra("qnStrList", playerData.qnStrList).putExtra("qnValueList", playerData.qnValueList);
                }
                if (playerData.isVideo() || playerData.isBangumi()) {
                    intent.putExtra("currentQuality", playerData.qn)
                            .putExtra("actualQuality", playerData.actualQn)
                            .putExtra("requestedQuality", playerData.requestedQn);
                }
                //静音起播：随本次播放请求传递，播放页只认这一个来源（不再读一次性 SP）
                if (playerData.muteOnStart) intent.putExtra("mute_on_start", true);
                if (playerData.pagenames != null && playerData.cids != null && playerData.pagenames.size() > 1) {
                    intent.putStringArrayListExtra("pagenames", playerData.pagenames);
                    long[] cidArray = new long[playerData.cids.size()]; for (int i = 0; i < playerData.cids.size(); i++) cidArray[i] = playerData.cids.get(i);
                    intent.putExtra("cids", cidArray).putExtra("currentPageIndex", playerData.currentPageIndex);
                }
                break;
            case "mtvPlayer":
                //显式 setClassName 锁定用户在设置里选择的播放器包名，Intent 不会被第三方应用截获；
                //cookie 是 wearbiliPlayer 拉取清晰度/弹幕的既有协作契约（需要 SESSDATA 的只读会话），
                //但会剥离 bili_jct——那是写操作的 CSRF 令牌，播放器只做读操作，没有下发它的理由
                intent.setClassName(context.getString(R.string.player_package_mtv), "com.xinxiangshicheng.wearbiliplayer.cn.player.PlayerActivity");
                intent.setAction(Intent.ACTION_VIEW).putExtra("cookie", cookieForThirdPartyPlayer()).putExtra("mode", playerData.isLocal() ? "2" : "0").putExtra("url", playerData.videoUrl).putExtra("danmaku", playerData.danmakuUrl).putExtra("title", playerData.title).putExtra("live_mode", playerData.isLive());
                break;
            case "aliangPlayer":
                intent.setClassName(context.getString(R.string.player_package_aliang), "com.aliangmaker.media.PlayVideoActivity");
                intent.putExtra("name", playerData.title).putExtra("danmaku", playerData.danmakuUrl).putExtra("live_mode", playerData.isLive());
                if (playerData.isLocal()) {
                    //本地文件必须走 FileProvider 的 content:// 并授予只读：裸文件路径在 scoped storage 下
                    //对方进程读不了，老系统上也不该依赖对方持有存储权限。
                    //自定义下载目录/外置 SD 可能不在 FileProvider 的映射表里（file_paths.xml 已补 /storage/*）；
                    //仍未覆盖时不能让一次点击直接闪退：记录后交给外部播放器自己报错，API<24 再用 file:// 兜底
                    Uri localUri = null;
                    try {
                        localUri = getVideoUri(context, playerData.videoUrl);
                    } catch (IllegalArgumentException e) {
                        Logu.e("player", "FileProvider 无法映射本地文件：" + playerData.videoUrl + " " + e);
                        if (Build.VERSION.SDK_INT < 24) {
                            localUri = Uri.fromFile(new File(playerData.videoUrl));
                        }
                    }
                    if (localUri != null) {
                        intent.setData(localUri);
                        intent.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION);
                    }
                } else {
                    intent.setData(Uri.parse(playerData.videoUrl));
                    Map<String, String> headers = new HashMap<>(); headers.put("Cookie", cookieForThirdPartyPlayer()); headers.put("Referer", "https://www.bilibili.com/");
                    intent.putExtra("cookie", (Serializable) headers).putExtra("agent", NetWorkUtil.USER_AGENT_WEB).putExtra("progress", playerData.progress * 1000L);
                }
                intent.setAction(Intent.ACTION_VIEW);
                break;
            default: intent.setClass(context, SettingPlayerChooseActivity.class); break;
        }
        return intent;
    }

    public static Uri getVideoUri(Context context, String path) {
        return FileProvider.getUriForFile(context, context.getPackageName() + ".FileProvider", new File(path));
    }

    /**
     * 交给第三方播放器的 Cookie：剥离 bili_jct（写操作 CSRF 令牌）后下发。
     * 播放器只调用读接口（playurl/弹幕/心跳），携 bili_jct 的完整 Cookie 等于把
     * "以用户身份执行任意写操作"的能力一并送出；剥离后即使所选播放器被恶意替换，
     * 泄露面也从"完整账号操作权"缩小为"只读会话"。
     */
    private static String cookieForThirdPartyPlayer() {
        String cookies = SharedPreferencesUtil.getString("cookies", "");
        if (cookies == null || cookies.isEmpty()) return "";
        StringBuilder sb = new StringBuilder();
        for (String pair : cookies.split(";")) {
            String item = pair.trim();
            if (item.isEmpty()) continue;
            int eq = item.indexOf('=');
            String key = eq == -1 ? item : item.substring(0, eq).trim();
            if (key.equalsIgnoreCase("bili_jct")) continue;   //写令牌绝不下发
            if (sb.length() > 0) sb.append("; ");
            sb.append(item);
        }
        return sb.toString();
    }

    public static SubtitleLink[] getSubtitleLinks(File folder) {
        File[] files = folder.listFiles((dir, name) -> name.endsWith(".json"));
        SubtitleLink[] links = new SubtitleLink[files != null ? files.length + 1 : 1];
        if (files != null) for (int i = 0; i < files.length; i++) links[i] = new SubtitleLink(i, files[i].getName(), files[i].toString(), false);
        links[links.length - 1] = new SubtitleLink(-1, "不显示字幕", "null", false);
        return links;
    }

    public static SubtitleLink[] getSubtitleLinks(long aid, long cid) throws IOException, JSONException {
        String json = NetWorkUtil.getJson(ConfInfoApi.signWBI("https://api.bilibili.com/x/player/wbi/v2?aid=" + aid + "&cid=" + cid)).toString();
        SubtitleLinkData data = GsonUtil.fromJson(json, SubtitleLinkData.class);
        if (data == null || data.data == null || data.data.subtitle == null || data.data.subtitle.subtitles == null)
            return new SubtitleLink[]{new SubtitleLink(-1, "不显示字幕", "null", false)};
        List<SubtitleItem> subs = data.data.subtitle.subtitles;
        SubtitleLink[] links = new SubtitleLink[subs.size() + 1];
        for (int i = 0; i < subs.size(); i++) {
            SubtitleItem s = subs.get(i);
            links[i] = new SubtitleLink(s.id, s.lan_doc, "https:" + s.subtitle_url, s.type == 1);
        }
        links[subs.size()] = new SubtitleLink(-1, "不显示字幕", "null", false);
        return links;
    }

    public static java.util.List<com.RobinNotBad.BiliClient.model.ViewPoint> getViewPoints(long aid, long cid) throws IOException, JSONException {
        String json = NetWorkUtil.getJson(ConfInfoApi.signWBI("https://api.bilibili.com/x/player/wbi/v2?aid=" + aid + "&cid=" + cid)).toString();
        SubtitleLinkData data = GsonUtil.fromJson(json, SubtitleLinkData.class);
        java.util.List<com.RobinNotBad.BiliClient.model.ViewPoint> viewPoints = new ArrayList<>();
        if (data == null || data.data == null || data.data.view_points == null) return viewPoints;
        for (ViewPointData vp : data.data.view_points) {
            if (vp != null) viewPoints.add(new com.RobinNotBad.BiliClient.model.ViewPoint(vp.content, vp.from, vp.to, vp.type, vp.imgUrl, vp.logoUrl));
        }
        return viewPoints;
    }

    public static long getInteractionGraphVersion(long aid, long cid) throws IOException, JSONException {
        return legacyInteractionGraphVersion(requestInteractionGraph(aid, cid));
    }

    public static final class PlaybackInteractionGraph {
        public final long graphVersion;
        public final boolean confirmedOrdinaryForBatteryAudio;

        private PlaybackInteractionGraph(long graphVersion, boolean confirmedOrdinaryForBatteryAudio) {
            this.graphVersion = graphVersion;
            this.confirmedOrdinaryForBatteryAudio = confirmedOrdinaryForBatteryAudio;
        }
    }

    /** Same request as legacy interaction discovery; fail closed for the optional battery offer. */
    public static PlaybackInteractionGraph getPlaybackInteractionGraph(long aid, long cid)
            throws IOException, JSONException {
        String json = requestInteractionGraph(aid, cid);
        long graphVersion = legacyInteractionGraphVersion(json);
        com.google.gson.JsonObject response = com.google.gson.JsonParser.parseString(json).getAsJsonObject();
        boolean ordinary = BatteryAudioGraphEvidence.classify(response, aid, cid)
                == BatteryAudioGraphEvidence.Kind.ORDINARY;
        return new PlaybackInteractionGraph(graphVersion, graphVersion == 0 && ordinary);
    }

    private static String requestInteractionGraph(long aid, long cid) throws IOException, JSONException {
        return NetWorkUtil.getJson(ConfInfoApi.signWBI(
                "https://api.bilibili.com/x/player/wbi/v2?aid=" + aid + "&cid=" + cid)).toString();
    }

    private static long legacyInteractionGraphVersion(String json) {
        SubtitleLinkData data = GsonUtil.fromJson(json, SubtitleLinkData.class);
        return (data != null && data.data != null && data.data.interaction != null) ? data.data.interaction.graph_version : 0;
    }

    public static Subtitle[] getSubtitle(String url) throws IOException, JSONException {
        String json = NetWorkUtil.getJson(url).toString();
        SubtitleBody body = GsonUtil.fromJson(json, SubtitleBody.class);
        if (body == null || body.body == null) return new Subtitle[0];
        Subtitle[] subtitles = new Subtitle[body.body.size()];
        for (int i = 0; i < body.body.size(); i++) {
            SubtitleEntry e = body.body.get(i);
            subtitles[i] = e != null ? new Subtitle(e.content, e.from, e.to) : new Subtitle("", 0, 0);
        }
        return subtitles;
    }

    public static Subtitle[] getSubtitle(File file) {
        String str = FileUtil.readString(file);
        if (str == null) return null;
        SubtitleBody body = GsonUtil.fromJson(str, SubtitleBody.class);
        if (body == null || body.body == null) return new Subtitle[0];
        Subtitle[] subtitles = new Subtitle[body.body.size()];
        for (int i = 0; i < body.body.size(); i++) {
            SubtitleEntry e = body.body.get(i);
            subtitles[i] = e != null ? new Subtitle(e.content, e.from, e.to) : new Subtitle("", 0, 0);
        }
        return subtitles;
    }

    //高能进度条数据不再走接口：x/player/wbi/v2 的 view_points 元素是"名场面标记"
    //（content/from/to/imgUrl，见 ViewPointData），没有 score 字段，按 score 取值恒为 0，
    //归一化后 maxValue<=0 会让波形一行都不画；旧源 bvc…/pbp/data 已 404。
    //现在改为从本地已解析的弹幕算密度，见 PlayerActivity#loadHighEnergyData。
}
