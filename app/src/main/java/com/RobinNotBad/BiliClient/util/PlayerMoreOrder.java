package com.RobinNotBad.BiliClient.util;

import android.content.SharedPreferences;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

/** Per-player order of the round More page. IDs are independent of displayed labels. */
public final class PlayerMoreOrder {
    public enum Target {
        AUDIO(SharedPreferencesUtil.PLAYER_AUDIO_MORE_ORDER,
                new String[]{"lyric_page", "queue", "favorite", "quality", "speed", "effect", "gain",
                        "sleep_timer", "lock_screen", "cache_audio", "stop_exit", "close"},
                new String[]{"歌词页", "播放队列", "收藏", "音质", "播放倍速", "听歌音效", "无极调音",
                        "定时关闭", "锁屏模式", "缓存音频", "停止并退出", "关闭页面"}),
        MUSIC(SharedPreferencesUtil.PLAYER_MUSIC_MORE_ORDER,
                new String[]{"lyric_page", "play_mode", "volume", "gain", "close"},
                new String[]{"歌词页", "播放模式", "音量", "无极调音", "关闭播放器"});

        public final String key;
        private final List<String> ids;
        private final List<String> names;

        Target(String key, String[] ids, String[] names) {
            this.key = key;
            this.ids = Collections.unmodifiableList(Arrays.asList(ids));
            this.names = Collections.unmodifiableList(Arrays.asList(names));
        }

        public List<String> defaultIds() { return ids; }

        public String label(String id) {
            int index = ids.indexOf(id);
            return index < 0 ? id : names.get(index);
        }
    }

    private PlayerMoreOrder() { }

    public static String stored(Target target) {
        SharedPreferences prefs = SharedPreferencesUtil.getSharedPreferences();
        if (prefs == null) return "";
        // Do not normalize an invalid stored type on mere entry/read.
        Object value = prefs.getAll().get(target.key);
        return value instanceof String ? (String) value : "";
    }

    public static List<String> ids(Target target, String saved) {
        Set<String> ordered = new LinkedHashSet<>();
        if (saved != null) for (String part : saved.split(",")) {
            String id = part.trim();
            if (target.defaultIds().contains(id)) ordered.add(id);
        }
        ordered.addAll(target.defaultIds());
        return new ArrayList<>(ordered);
    }

    public static String serialize(List<String> ids) {
        StringBuilder result = new StringBuilder();
        for (String id : ids) {
            if (result.length() != 0) result.append(',');
            result.append(id);
        }
        return result.toString();
    }

    public static List<RoundMorePage.Item> apply(Target target, List<RoundMorePage.Item> items) {
        return order(stored(target), items);
    }

    public static List<RoundMorePage.Item> order(String saved, List<RoundMorePage.Item> items) {
        if (saved == null || saved.trim().isEmpty() || items.isEmpty()) return items;
        Map<String, Integer> byId = new LinkedHashMap<>();
        for (int i = 0; i < items.size(); i++) {
            RoundMorePage.Item item = items.get(i);
            if (item != null && !item.id.isEmpty() && !byId.containsKey(item.id))
                byId.put(item.id, i);
        }
        boolean[] used = new boolean[items.size()];
        List<RoundMorePage.Item> ordered = new ArrayList<>(items.size());
        for (String part : saved.split(",")) {
            Integer index = byId.get(part.trim());
            if (index != null && !used[index]) {
                used[index] = true;
                ordered.add(items.get(index));
            }
        }
        // Preserve every actual action, even if a future caller accidentally reuses an ID.
        for (int i = 0; i < items.size(); i++) if (!used[i]) ordered.add(items.get(i));
        return ordered;
    }

    public static int indexOfId(List<RoundMorePage.Item> items, String id, int fallback) {
        for (int i = 0; i < items.size(); i++)
            if (items.get(i) != null && id.equals(items.get(i).id)) return i;
        return fallback;
    }
}
