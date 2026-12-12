package com.RobinNotBad.BiliClient.adapter.message;

import android.content.Context;
import android.text.SpannableStringBuilder;

import com.RobinNotBad.BiliClient.util.EmoteUtil;

import org.json.JSONArray;
import org.json.JSONObject;

import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

/** 会话内表情索引。只扫描消息里实际出现的前缀，不把整批表情逐一交给 Glide。 */
final class PrivateMsgEmotes {
    static final class Entry {
        final String text;
        final String url;
        final int size;
        final int order;

        Entry(String text, String url, int size, int order) {
            this.text = text;
            this.url = url;
            this.size = size;
            this.order = order;
        }
    }

    // 网络线程合并元数据并一次性发布新快照；主线程匹配时不等待写入锁。
    private volatile Map<Character, List<Entry>> byFirstChar = Collections.emptyMap();
    private int nextOrder;

    synchronized void merge(JSONArray emotes) {
        if (emotes == null || emotes.length() == 0) return;
        Map<Character, List<Entry>> updated = null;
        Set<Character> copied = new LinkedHashSet<>();
        for (int i = 0; i < emotes.length(); i++) {
            JSONObject obj = emotes.optJSONObject(i);
            if (obj == null || !(obj.opt("text") instanceof String) || !(obj.opt("url") instanceof String)) continue;
            String text = obj.optString("text", "");
            String url = obj.optString("url", "");
            int size = obj.optInt("size", 0);
            if (text.isEmpty() || url.isEmpty() || size <= 0) continue;
            char first = text.charAt(0);
            List<Entry> entries = (updated == null ? byFirstChar : updated).get(first);
            boolean duplicate = false;
            if (entries != null) {
                for (Entry existing : entries) {
                    if (size == existing.size && text.equals(existing.text) && url.equals(existing.url)) {
                        duplicate = true;
                        break;
                    }
                }
            }
            if (duplicate) continue;
            if (updated == null) updated = new HashMap<>(byFirstChar);
            if (copied.add(first)) {
                entries = entries == null ? new ArrayList<>() : new ArrayList<>(entries);
                updated.put(first, entries);
            }
            entries.add(new Entry(text, url, size, nextOrder++));
        }
        if (updated != null) byFirstChar = updated;
    }

    List<Entry> match(String message) {
        Map<Character, List<Entry>> index = byFirstChar;
        if (index.isEmpty() || message.isEmpty()) return Collections.emptyList();
        Set<Entry> matches = null;
        for (int pos = 0; pos < message.length(); pos++) {
            List<Entry> entries = index.get(message.charAt(pos));
            if (entries == null) continue;
            for (Entry entry : entries) {
                if (!message.startsWith(entry.text, pos)) continue;
                if (matches == null) matches = new LinkedHashSet<>();
                matches.add(entry);
            }
        }
        if (matches == null) return Collections.emptyList();
        ArrayList<Entry> result = new ArrayList<>(matches);
        // 保持服务端顺序；同名但不同资源/尺寸的元数据不得错误合并。
        Collections.sort(result, (a, b) -> Integer.compare(a.order, b.order));
        return result;
    }

    static SpannableStringBuilder render(String message, List<Entry> matches, Context context) {
        SpannableStringBuilder result = new SpannableStringBuilder(message);
        EmoteUtil.beginBatch();
        try {
            for (Entry entry : matches) {
                EmoteUtil.replaceSingle(result, entry.text, entry.url, entry.size, 1f, context);
            }
        } finally {
            EmoteUtil.endBatch();
        }
        return result;
    }
}
