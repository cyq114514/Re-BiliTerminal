package com.RobinNotBad.BiliClient.model;

import android.database.Cursor;

import com.RobinNotBad.BiliClient.source.model.SourceMedia;
import com.RobinNotBad.BiliClient.util.FileUtil;
import com.RobinNotBad.BiliClient.util.DownloadDestination;
import com.RobinNotBad.BiliClient.util.SharedPreferencesUtil;

import java.io.File;
import java.util.Map;

public class DownloadSection {
    public long id;
    public String type;
    public long aid;
    public long cid;
    public int qn;
    public String url_cover;
    public String title;
    public String child;
    public String name_short;
    public String state;
    public String downloadType; // 下载类型：video / audio_only / video_dash / video_pgc
    public String audioUrl; // 音频流URL
    //番剧（PGC）身份：pgc/player/web/v2/playurl 按 ep_id 定位剧集，
    //season_type 用错分区会让服务端按错误的剧集类型取流，所以三者都要落库。
    public long epid;
    public long seasonId;
    public int seasonType;
    /** 第三方源直链（仅 download_type=third_mp4 有效；B 站条目为空） */
    public String mediaUrl = "";
    /** 第三方源请求头，格式同 {@link SourceMedia#headersForIntent()}：{@code k\u0001v\nk\u0001v} */
    public String mediaHeaders = "";

    public DownloadSection() {
    }

    public DownloadSection(Cursor cursor) {
        id = cursor.getInt(0);
        type = cursor.getString(1);
        state = cursor.getString(2);
        aid = cursor.getLong(3);
        cid = cursor.getLong(4);
        qn = cursor.getInt(5);
        title = cursor.getString(6);
        child = cursor.getString(7);
        url_cover = cursor.getString(8);

        int downloadTypeIndex = cursor.getColumnIndex("download_type");
        if (downloadTypeIndex != -1) {
            downloadType = cursor.getString(downloadTypeIndex);
        }
        if (downloadType == null || downloadType.isEmpty()) {
            downloadType = "video";
        }

        int audioUrlIndex = cursor.getColumnIndex("audio_url");
        if (audioUrlIndex != -1) {
            audioUrl = cursor.getString(audioUrlIndex);
        }
        if (audioUrl == null) {
            audioUrl = "";
        }

        //按列名取而不是按下标：老库是逐级 ALTER 上来的，列顺序不保证；
        //列不存在（老版本进程还没重启）就留 0，UGC 下载完全不受影响。
        int epidIndex = cursor.getColumnIndex("epid");
        if (epidIndex != -1) epid = cursor.getLong(epidIndex);
        int seasonIdIndex = cursor.getColumnIndex("season_id");
        if (seasonIdIndex != -1) seasonId = cursor.getLong(seasonIdIndex);
        int seasonTypeIndex = cursor.getColumnIndex("season_type");
        if (seasonTypeIndex != -1) seasonType = cursor.getInt(seasonTypeIndex);

        //v6 列：同样按列名取，老库（还没 ALTER）读不到就保持空串
        int mediaUrlIndex = cursor.getColumnIndex("media_url");
        if (mediaUrlIndex != -1 && cursor.getString(mediaUrlIndex) != null)
            mediaUrl = cursor.getString(mediaUrlIndex);
        int mediaHeadersIndex = cursor.getColumnIndex("media_headers");
        if (mediaHeadersIndex != -1 && cursor.getString(mediaHeadersIndex) != null)
            mediaHeaders = cursor.getString(mediaHeadersIndex);

        StringBuilder sBuilder = new StringBuilder();
        sBuilder.append(title.substring(0, Math.min(8, title.length())));
        sBuilder.append(title.length() > 7 ? "..." : "");

        if (type.equals("video_multi")) {
            sBuilder.append("-");
            sBuilder.append(child.substring(0, Math.min(8, child.length())));
            sBuilder.append(child.length() > 7 ? "..." : "");
        }

        // 如果是仅音频下载，在名称后添加标识
        if (isAudioOnly()) {
            sBuilder.append("[音频]");
        }

        name_short = sBuilder.toString();

    }

    public File getPath() {
        if ("video_single".equals(type) || "video_multi".equals(type)) {
            return DownloadDestination.media(FileUtil.getVideoDownloadPath(), title, child, aid, cid,
                    epid, isAudioOnly(), isThirdCache() ? mediaUrl : "");
        }
        return FileUtil.getPicturePath();
    }

    /**
     * 是否是仅音频下载（视频仅音频，或 B 站 au 音频条目走同一缓存方案）
     */
    public boolean isAudioOnly() {
        return "audio_only".equals(downloadType) || "au_audio".equals(downloadType);
    }

    /** B 站 au 音频条目缓存（没有 cid，取流走 AudioApi.getStream(aid)） */
    public boolean isAuAudio() {
        return "au_audio".equals(downloadType);
    }

    /** 是否第三方源直链缓存（单文件，如 mp4；不取 B 站流，地址与请求头随任务落库） */
    public boolean isThirdDirect() {
        return "third_mp4".equals(downloadType);
    }

    /** 是否第三方源 HLS 缓存（m3u8 分片，由 HlsDownloader 下载并拼接） */
    public boolean isThirdHls() {
        return "third_hls".equals(downloadType);
    }

    /** 第三方源缓存（直链或 HLS）：两者都不取 B 站流 */
    public boolean isThirdCache() {
        return isThirdDirect() || isThirdHls();
    }

    /**
     * 缓存封面落盘位置。
     *
     * <p>「缓存」页按「作品目录/cover.png」取封面（LocalListActivity.scan），而第三方单集的
     * 媒体目录多一层「作品/集」；封面若跟着媒体目录走，视频能列出来但卡片永远是占位图。
     * 所以第三方单集把封面提到作品目录；B 站单集/多集与无集名的第三方条目维持原目录。
     *
     * @param mediaDir 该条目的媒体目录（video.mp4 / audio.m4a 所在目录）
     */
    public File coverFile(File mediaDir) {
        if (isThirdCache() && "video_single".equals(type)
                && title != null && !title.isEmpty()
                && child != null && !child.isEmpty()) {
            File workDir = mediaDir.getParentFile();
            if (workDir != null) return new File(workDir, "cover.png");
        }
        return new File(mediaDir, "cover.png");
    }

    /** 第三方源请求头；老库/损坏数据返回空 Map，下载时回退默认头 */
    public Map<String, String> mediaHeaderMap() {
        return SourceMedia.headersFromIntent(mediaHeaders);
    }

    /**
     * 从集名里解析集号，供第三方弹幕匹配用。
     *
     * <p>第三方条目没有 cid/ep 号，只有 {@code child}（如「第01话」「12」「HD中字」）。
     * 取第一段 1~4 位数字作为集号；解析不出（剧场版「HD中字」等）返回 0，调用方按第 1 集处理。
     */
    public int episodeNumber() {
        if (child == null) return 0;
        int value = 0;
        int digits = 0;
        for (int i = 0; i < child.length() && digits < 4; i++) {
            char c = child.charAt(i);
            if (c >= '0' && c <= '9') {
                value = value * 10 + (c - '0');
                digits++;
            } else if (digits > 0) {
                break;
            }
        }
        return value;
    }

    public PlayerData toPlayerData() {
        PlayerData data = new PlayerData();
        //番剧下载条目必须带番剧身份，否则 DownloadService 会走 UGC 的 x/player/playurl
        if ("video_pgc".equals(downloadType)) {
            data.type = PlayerData.TYPE_BANGUMI;
            data.epid = epid;
            data.seasonId = seasonId;
            data.seasonType = seasonType;
        }
        data.aid = aid;
        data.cid = cid;
        data.title = title;
        data.qn = qn;
        data.mid = SharedPreferencesUtil.getLong("mid", 0);
        return data;
    }
}
