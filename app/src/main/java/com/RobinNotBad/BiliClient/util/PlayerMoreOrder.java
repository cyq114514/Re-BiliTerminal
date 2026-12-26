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
        // 默认展示 12 项（已获维护者批准的默认页），但 A-B 复读与导出 MP3 仍保留在全量候选池与动作列表中，
        // 用户可在排序页保留/调回它们，不会因升级自定义排序而被永久删掉原功能。
        AUDIO(SharedPreferencesUtil.PLAYER_AUDIO_MORE_ORDER,
                new String[]{"lyric_page", "queue", "favorite", "quality", "speed", "effect", "gain",
                        "sleep_timer", "lock_screen", "cache_audio", "stop_exit", "close"},
                new String[]{"lyric_page", "queue", "favorite", "quality", "speed", "effect", "gain",
                        "sleep_timer", "ab_loop", "lock_screen", "cache_audio", "export_mp3",
                        "stop_exit", "close"},
                new String[]{"歌词页", "播放队列", "收藏", "音质", "播放倍速", "听歌音效", "无极调音",
                        "定时关闭", "A-B 复读", "锁屏模式", "缓存音频", "导出 MP3", "停止并退出", "关闭页面"}),
        MUSIC(SharedPreferencesUtil.PLAYER_MUSIC_MORE_ORDER,
                new String[]{"lyric_page", "play_mode", "volume", "gain", "close"},
                new String[]{"lyric_page", "play_mode", "volume", "gain", "close"},
                new String[]{"歌词页", "播放模式", "音量", "无极调音", "关闭播放器"});

        public final String key;
        private final List<String> defaults;
        private final List<String> catalog;
        private final List<String> names;

        Target(String key, String[] defaults, String[] catalog, String[] names) {
            this.key = key;
            this.defaults = Collections.unmodifiableList(Arrays.asList(defaults));
            this.catalog = Collections.unmodifiableList(Arrays.asList(catalog));
            this.names = Collections.unmodifiableList(Arrays.asList(names));
        }

        public List<String> defaultIds() { return defaults; }

        public List<String> catalogIds() { return catalog; }

        public String label(String id) {
            int index = catalog.indexOf(id);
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

    /** Sort page candidate list: all catalog IDs, with saved valid order first and no dropped features. */
    public static List<String> ids(Target target, String saved) {
        Set<String> ordered = new LinkedHashSet<>();
        if (saved != null) for (String part : saved.split(",")) {
            String id = part.trim();
            if (target.catalogIds().contains(id)) ordered.add(id);
        }
        ordered.addAll(target.catalogIds());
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
        return forPlayer(stored(target), items, target.defaultIds());
    }

    /**
     * Player More page projection: empty saved order uses the approved default sequence;
     * non-empty saved order honors the user's arrangement and keeps every actual action reachable.
     * Actions missing from an older saved order are inserted before the trailing exit/close block
     * instead of landing after "关闭页面".
     */
    static List<RoundMorePage.Item> forPlayer(String saved, List<RoundMorePage.Item> items,
                                              List<String> defaultIds) {
        if (items == null || items.isEmpty()) return items;
        if (saved == null || saved.trim().isEmpty()) {
            List<RoundMorePage.Item> projected = new ArrayList<>();
            for (String id : defaultIds) {
                for (int i = 0; i < items.size(); i++) {
                    RoundMorePage.Item item = items.get(i);
                    if (item != null && id.equals(item.id) && !projected.contains(item)) {
                        projected.add(item);
                        break;
                    }
                }
            }
            return projected;
        }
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
        List<RoundMorePage.Item> extra = new ArrayList<>();
        for (int i = 0; i < items.size(); i++) if (!used[i]) extra.add(items.get(i));
        if (!extra.isEmpty()) {
            int insertAt = ordered.size();
            while (insertAt > 0) {
                String lastId = ordered.get(insertAt - 1).id;
                if ("close".equals(lastId) || "stop_exit".equals(lastId)) insertAt--;
                else break;
            }
            ordered.addAll(insertAt, extra);
        }
        return ordered;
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
