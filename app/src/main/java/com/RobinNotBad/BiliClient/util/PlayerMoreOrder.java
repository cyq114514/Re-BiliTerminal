package com.RobinNotBad.BiliClient.util;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * 播放器「更多」菜单的排序：把用户在设置里拖好的顺序应用到实际菜单项。
 *
 * <p>顺序以功能 id 串保存在 {@link SharedPreferencesUtil} 的独立键里（音频播放器与音乐播放器各一份）。
 * 读取时：已保存且仍存在的项按保存顺序排在前面，未列出的项（含新版本新增项、空 id 项）按默认顺序补在末尾。
 * 这样旧版本保存的顺序遇到新增菜单项不会把它们丢掉。
 */
public final class PlayerMoreOrder {

    public static final String TARGET_AUDIO = "audio";
    public static final String TARGET_MUSIC = "music";

    // 音频播放器（AudioPlayerActivity）「更多」各项 id
    public static final String AUDIO_LYRIC = "lyric_page";
    public static final String AUDIO_QUEUE = "queue";
    public static final String AUDIO_SPEED = "speed";
    public static final String AUDIO_EFFECT = "effect";
    public static final String AUDIO_GAIN = "gain";
    public static final String AUDIO_TIMER = "sleep_timer";
    public static final String AUDIO_AB = "ab_loop";
    public static final String AUDIO_LOCK = "lock_screen";
    public static final String AUDIO_EXPORT = "export_mp3";
    public static final String AUDIO_STOP = "stop_exit";
    public static final String AUDIO_CLOSE = "close";

    public static final String[] AUDIO_IDS = {
            AUDIO_LYRIC, AUDIO_QUEUE, AUDIO_SPEED, AUDIO_EFFECT, AUDIO_GAIN,
            AUDIO_TIMER, AUDIO_AB, AUDIO_LOCK, AUDIO_EXPORT, AUDIO_STOP, AUDIO_CLOSE
    };

    public static final String[] AUDIO_NAMES = {
            "歌词页", "播放队列", "播放倍速", "听歌音效", "无极调音",
            "定时关闭", "A-B 复读", "锁屏模式", "导出 MP3", "停止并退出", "关闭页面"
    };

    // 音乐播放器（MusicPlayerActivity）「更多」各项 id
    public static final String MUSIC_LYRIC = "lyric_page";
    public static final String MUSIC_PLAY_MODE = "play_mode";
    public static final String MUSIC_VOLUME = "volume";
    public static final String MUSIC_GAIN = "gain";
    public static final String MUSIC_CLOSE = "close";

    public static final String[] MUSIC_IDS = {
            MUSIC_LYRIC, MUSIC_PLAY_MODE, MUSIC_VOLUME, MUSIC_GAIN, MUSIC_CLOSE
    };

    public static final String[] MUSIC_NAMES = {
            "歌词页", "播放模式", "音量", "无极调音", "关闭播放器"
    };

    private PlayerMoreOrder() {
    }

    /** 该播放器对应的顺序存储键；未知 target 回退到音频播放器 */
    public static String keyFor(String target) {
        return TARGET_MUSIC.equals(target)
                ? SharedPreferencesUtil.PLAYER_MUSIC_MORE_ORDER
                : SharedPreferencesUtil.PLAYER_AUDIO_MORE_ORDER;
    }

    public static String[] idsFor(String target) {
        return TARGET_MUSIC.equals(target) ? MUSIC_IDS : AUDIO_IDS;
    }

    public static String[] namesFor(String target) {
        return TARGET_MUSIC.equals(target) ? MUSIC_NAMES : AUDIO_NAMES;
    }

    /** 按已保存的顺序串重排菜单项（读 SP 版本） */
    public static List<RoundMorePage.Item> apply(String target, List<RoundMorePage.Item> items) {
        return order(SharedPreferencesUtil.getString(keyFor(target), ""), items);
    }

    /**
     * 按已保存的顺序串重排菜单项（纯函数，便于单测）。
     *
     * <p>未设置/空串时原样返回；id 重复或已失效的项跳过；空 id 项（未参与排序的自定义入口）排在最后。
     */
    public static List<RoundMorePage.Item> order(String savedOrder, List<RoundMorePage.Item> items) {
        if (items == null || items.isEmpty()) return items == null ? new ArrayList<>() : items;
        if (savedOrder == null || savedOrder.trim().isEmpty()) return items;
        Map<String, RoundMorePage.Item> byId = new LinkedHashMap<>();
        for (RoundMorePage.Item item : items) {
            if (item == null || item.id.isEmpty() || byId.containsKey(item.id)) continue;
            byId.put(item.id, item);
        }
        if (byId.isEmpty()) return items;
        List<RoundMorePage.Item> ordered = new ArrayList<>(items.size());
        Set<String> used = new HashSet<>();
        for (String part : savedOrder.split(",")) {
            String id = part.trim();
            RoundMorePage.Item item = byId.get(id);
            if (item == null || !used.add(id)) continue;
            ordered.add(item);
        }
        // 新版本新增/未保存顺序的项按原顺序补在后面，保证不丢项
        for (RoundMorePage.Item item : items) {
            if (item == null) continue;
            if (item.id.isEmpty()) continue;
            if (used.add(item.id)) ordered.add(item);
        }
        for (RoundMorePage.Item item : items) {
            if (item != null && item.id.isEmpty()) ordered.add(item);
        }
        return ordered;
    }

    /** 按 id 找菜单项下标，找不到返回 fallback（用于「更多」打开时默认聚焦哪一项） */
    public static int indexOfId(List<RoundMorePage.Item> items, String id, int fallback) {
        if (items == null || id == null) return fallback;
        for (int i = 0; i < items.size(); i++) {
            RoundMorePage.Item item = items.get(i);
            if (item != null && id.equals(item.id)) return i;
        }
        return fallback;
    }
}
