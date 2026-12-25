package com.RobinNotBad.BiliClient.model;

import java.io.Serializable;
import java.util.ArrayList;
import java.util.List;

/**
 * 酷我音乐单曲。
 *
 * <p>由 {@code api/KuwoApi} 从搜索、歌单、歌手、专辑接口归一：酷我没有字符串 mid，
 * 只有数字 rid（{@link #id}）；品质列表来自接口的 {@code N_MINFO}/{@code MINFO} 字段。
 */
public class KuwoSong implements Serializable {
    /** 酷我数字歌曲 ID（rid） */
    public long id;
    public String name = "";
    public String artist = "";
    public String album = "";
    public String albumId = "";
    /** 时长（秒） */
    public int durationSec;
    public String coverUrl = "";
    public List<Quality> qualities = new ArrayList<>();

    /** 一种可用音质（接口 N_MINFO 的一项） */
    public static class Quality implements Serializable {
        /** 码率数字：320 表示 320k mp3，2000 表示无损 flac，20900 表示臻品母带等 */
        public int bitrate;
        /** 格式：mp3 / flac / ogg / aac / mflac / mgg … */
        public String format = "";
        public long sizeBytes;
        /** 展示用标签，如「320K MP3」「无损 FLAC」 */
        public String label = "";

        /** 取流接口使用的品质键：{@code {bitrate}.{format}}（如 320.mp3、2000.flac） */
        public String key() {
            return bitrate + "." + format;
        }
    }
}
