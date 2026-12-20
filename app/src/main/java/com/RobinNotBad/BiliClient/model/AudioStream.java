package com.RobinNotBad.BiliClient.model;

import java.io.Serializable;
import java.util.ArrayList;
import java.util.List;

/**
 * 音频取流结果（{@code web/url} 或 {@code api/.../music-service-c/url}）。
 *
 * <p>链接数小时后过期（{@link #timeout} 秒），每次播放前重新获取，不要长期缓存 {@link #cdns}。
 * 流地址请求需要非空 User-Agent 且 Referer 在 *.bilibili.com 下，否则 403。
 */
public class AudioStream implements Serializable {
    /** 音质代码：-1 试听片段，0 流畅 128K，1 标准 192K，2 高品质 320K，3 无损 FLAC */
    public static final int TYPE_TRIAL = -1;
    public static final int TYPE_128K = 0;
    public static final int TYPE_192K = 1;
    public static final int TYPE_320K = 2;
    public static final int TYPE_FLAC = 3;

    public long sid;
    /** 实际返回的音质代码（未登录/无会员时可能降级，例如请求 3 实际给 1） */
    public int type;
    /** 有效时长（秒），一般 10800 */
    public long timeout;
    /** 文件大小（字节） */
    public long size;
    public String title = "";
    public String cover = "";
    /** 音频流地址候选（优先第一个，失败换下一个） */
    public List<String> cdns = new ArrayList<>();
    /** 可选音质列表（仅 {@code getStream(sid, quality)} 的 API 通道返回） */
    public List<Quality> qualities = new ArrayList<>();

    /** 当前可用音质列表项 */
    public static class Quality implements Serializable {
        /** 音质代码，同 TYPE_* */
        public int type;
        public String desc = "";
        public long size;
        public String bps = "";
        public String tag = "";
        /** 0 不需要会员 / 1 需要会员或音乐包 */
        public int require;
        public String requiredesc = "";
    }

    /** 首个可用流地址；无候选返回空串 */
    public String firstUrl() {
        for (String url : cdns) {
            if (url != null && !url.isEmpty()) return url;
        }
        return "";
    }

    public static String qualityName(int type) {
        switch (type) {
            case TYPE_TRIAL:
                return "试听";
            case TYPE_128K:
                return "流畅 128K";
            case TYPE_192K:
                return "标准 192K";
            case TYPE_320K:
                return "高品质 320K";
            case TYPE_FLAC:
                return "无损 FLAC";
            default:
                return "未知音质(" + type + ")";
        }
    }
}
