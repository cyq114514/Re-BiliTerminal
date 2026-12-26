package com.RobinNotBad.BiliClient.util;

import android.content.Context;
import android.content.SharedPreferences;

import org.json.JSONArray;

import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;

/**
 * 音乐搜索历史：独立存储（不与 B 站视频搜索历史混在一起），最多保留 30 条，最新搜索在前、按关键词去重。
 */
public final class MusicSearchHistory {

    public static final int LIMIT = 30;
    private static final String SP_NAME = "music_search_prefs";
    private static final String KEY_HISTORY = "history";

    private MusicSearchHistory() {
    }

    public static List<String> load(Context context) {
        if (context == null) return new ArrayList<>();
        SharedPreferences prefs = context.getApplicationContext()
                .getSharedPreferences(SP_NAME, Context.MODE_PRIVATE);
        return parse(prefs.getString(KEY_HISTORY, "[]"));
    }

    /** 记录一次搜索：非空关键词移到最前，超出上限裁掉最老的；返回最新完整列表。 */
    public static List<String> record(Context context, String keyword) {
        List<String> current = load(context);
        String clean = keyword == null ? "" : keyword.trim();
        if (clean.isEmpty()) return current;
        List<String> next = insertFirst(current, clean);
        save(context, next);
        return next;
    }

    /** 删除单条历史（按关键词精确匹配）；返回最新列表。 */
    public static List<String> remove(Context context, String keyword) {
        List<String> next = new ArrayList<>(load(context));
        if (keyword != null && next.remove(keyword)) save(context, next);
        return next;
    }

    public static void clear(Context context) {
        if (context == null) return;
        context.getApplicationContext().getSharedPreferences(SP_NAME, Context.MODE_PRIVATE)
                .edit().remove(KEY_HISTORY).apply();
    }

    // ==================== 纯逻辑（JVM 单测直接覆盖） ====================

    static List<String> insertFirst(List<String> existing, String keyword) {
        LinkedHashSet<String> set = new LinkedHashSet<>();
        set.add(keyword);
        if (existing != null) {
            for (String item : existing) {
                if (item != null && !item.trim().isEmpty()) set.add(item);
            }
        }
        List<String> out = new ArrayList<>(set);
        while (out.size() > LIMIT) out.remove(out.size() - 1);
        return out;
    }

    static List<String> parse(String json) {
        LinkedHashSet<String> set = new LinkedHashSet<>();
        if (json != null && !json.trim().isEmpty()) {
            try {
                JSONArray array = new JSONArray(json);
                for (int i = 0; i < array.length() && set.size() < LIMIT; i++) {
                    String value = array.optString(i, "");
                    if (value != null && !value.trim().isEmpty()) set.add(value.trim());
                }
            } catch (Throwable ignored) {
                // 存档损坏时保留已成功读到的部分或空列表，不影响搜索
            }
        }
        return new ArrayList<>(set);
    }

    static String encode(List<String> list) {
        JSONArray array = new JSONArray();
        if (list != null) {
            for (String item : list) {
                if (item != null && !item.trim().isEmpty()) array.put(item);
            }
        }
        return array.toString();
    }

    private static void save(Context context, List<String> list) {
        context.getApplicationContext().getSharedPreferences(SP_NAME, Context.MODE_PRIVATE)
                .edit().putString(KEY_HISTORY, encode(list)).apply();
    }
}
