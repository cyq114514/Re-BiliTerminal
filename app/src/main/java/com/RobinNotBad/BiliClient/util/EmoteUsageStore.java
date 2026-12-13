package com.RobinNotBad.BiliClient.util;

import org.json.JSONException;
import org.json.JSONObject;

import java.util.ArrayList;
import java.util.Collections;
import java.util.Iterator;
import java.util.List;
import java.util.HashSet;
import java.util.Set;

/**
 * 表情使用统计：记录每个表情（按 name 唯一标识）的使用次数与手动星标。
 * 数据存单个 SP JSON，键 {@code emote_usage}。
 *
 * <p>用途：① 生成「最近使用」表情包（按次数排序取前 N）；② 高频表情自动加星标；
 * ③ 手动星标（长按切换）。
 */
public final class EmoteUsageStore {

    private static final String KEY = "emote_usage";
    /** 达到该次数自动视为高频（加星标）。 */
    public static final int FREQUENT_THRESHOLD = 8;

    private EmoteUsageStore() { }

    /** 记录一次使用：次数 +1。 */
    public static void recordUse(String name) {
        if (name == null || name.isEmpty()) return;
        try {
            JSONObject root = load();
            JSONObject item = root.optJSONObject(name);
            if (item == null) item = new JSONObject();
            item.put("count", item.optInt("count", 0) + 1);
            root.put(name, item);
            save(root);
        } catch (Exception e) {
            Logu.e("表情使用统计失败", String.valueOf(e));
        }
    }

    /** 使用次数。 */
    public static int countOf(String name) {
        try {
            JSONObject item = load().optJSONObject(name);
            return item == null ? 0 : item.optInt("count", 0);
        } catch (Exception e) {
            return 0;
        }
    }

    /** 是否星标：显式 star 字段优先（true=加星/false=显式取消），缺省时高频自动加星。 */
    public static boolean isStarred(String name) {
        if (name == null) return false;
        try {
            JSONObject item = load().optJSONObject(name);
            return starred(item);
        } catch (Exception e) {
            return false;
        }
    }

    public static Set<String> starredNames() {
        JSONObject root = load();
        Set<String> names = new HashSet<>();
        Iterator<String> keys = root.keys();
        while (keys.hasNext()) {
            String name = keys.next();
            if (starred(root.optJSONObject(name))) names.add(name);
        }
        return names;
    }

    private static boolean starred(JSONObject item) {
        return item != null && (item.has("star") ? item.optBoolean("star", false)
                : item.optInt("count", 0) >= FREQUENT_THRESHOLD);
    }

    /** 手动切换星标，返回切换后的状态。显式写入 star 覆盖高频自动判定（可取消自动星）。 */
    public static boolean toggleStar(String name) {
        if (name == null || name.isEmpty()) return false;
        try {
            JSONObject root = load();
            JSONObject item = root.optJSONObject(name);
            if (item == null) item = new JSONObject();
            boolean now = !starred(item);
            item.put("star", now);
            root.put(name, item);
            save(root);
            return now;
        } catch (Exception e) {
            return false;
        }
    }

    /** 按使用次数降序取前 limit 个 name。 */
    public static List<String> recentNames(int limit) {
        List<String> out = new ArrayList<>();
        try {
            JSONObject root = load();
            final List<String> keys = new ArrayList<>();
            Iterator<String> it = root.keys();
            while (it.hasNext()) keys.add(it.next());
            Collections.sort(keys, (a, b) -> Integer.compare(
                    root.optJSONObject(b).optInt("count", 0),
                    root.optJSONObject(a).optInt("count", 0)));
            for (String k : keys) {
                if (out.size() >= limit) break;
                if (root.optJSONObject(k).optInt("count", 0) > 0) out.add(k);
            }
        } catch (Exception e) { /* 空数据 */ }
        return out;
    }

    private static JSONObject load() {
        String s = SharedPreferencesUtil.getString(KEY, "");
        if (s == null || s.isEmpty()) return new JSONObject();
        try {
            return new JSONObject(s);
        } catch (JSONException e) {
            return new JSONObject();
        }
    }

    private static void save(JSONObject root) {
        SharedPreferencesUtil.putString(KEY, root.toString());
    }
}
