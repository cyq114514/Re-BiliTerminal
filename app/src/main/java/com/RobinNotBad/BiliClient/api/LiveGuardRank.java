package com.RobinNotBad.BiliClient.api;

import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;

import java.io.IOException;
import java.util.ArrayList;
import java.util.List;
import java.util.TreeMap;

/** Read-only first-page shape from BiliTerminal-RE LiveRankApi (163ebd64, GPLv3). */
public final class LiveGuardRank {
    private static final String ENDPOINT = "https://api.live.bilibili.com/xlive/app-room/v2/guardTab/topListNew";
    static final int PAGE_SIZE = 20;
    private static final int TOTAL_MAX = PAGE_SIZE + 3;

    public static final class Entry {
        public final int rank;
        public final String name;
        public final int days;

        Entry(int rank, String name, int days) {
            this.rank = rank;
            this.name = name;
            this.days = days;
        }
    }

    private LiveGuardRank() {}

    static String firstPageUrl(long room, long anchor) {
        if (room <= 0 || anchor <= 0) throw new IllegalArgumentException("Missing room data");
        return ENDPOINT + "?roomid=" + room + "&ruid=" + anchor + "&page=1&page_size=" + PAGE_SIZE;
    }

    static List<Entry> parse(String response) throws IOException {
        try {
            requireShallowJson(response);
            JsonObject root = object(JsonParser.parseString(response));
            if (number(root, "code", -1) != 0) throw new IOException("Live ranking unavailable");
            JsonObject data = child(root, "data");
            if (data == null) throw new IOException("Missing ranking");
            TreeMap<Integer, Entry> ranks = new TreeMap<>();
            // The official endpoint supplies the first three separately. Preserve first occurrence.
            JsonArray top = readRows(data, "top3");
            JsonArray list = readRows(data, "list");
            if (top == null && list == null) throw new IOException("Missing ranking rows");
            append(ranks, top, 3);
            append(ranks, list, PAGE_SIZE);
            if (ranks.isEmpty() && ((top != null && top.size() > 0) || (list != null && list.size() > 0))) {
                throw new IOException("No recognizable ranking rows");
            }
            return new ArrayList<>(ranks.values());
        } catch (RuntimeException invalid) {
            throw new IOException("Invalid ranking response");
        }
    }

    // Bound nesting before handing an untrusted response to the recursive JSON tree parser.
    private static void requireShallowJson(String text) throws IOException {
        int depth = 0;
        boolean quoted = false;
        boolean escaped = false;
        for (int i = 0; i < text.length(); i++) {
            char c = text.charAt(i);
            if (quoted) {
                if (escaped) escaped = false;
                else if (c == '\\') escaped = true;
                else if (c == '"') quoted = false;
            } else if (c == '"') {
                quoted = true;
            } else if (c == '{' || c == '[') {
                if (++depth > 24) throw new IOException("Invalid ranking nesting");
            } else if (c == '}' || c == ']') {
                if (--depth < 0) throw new IOException("Invalid ranking nesting");
            }
        }
    }

    private static JsonArray readRows(JsonObject data, String key) throws IOException {
        JsonElement value = data.get(key);
        if (value == null || value.isJsonNull()) return null;
        if (!value.isJsonArray()) throw new IOException("Invalid ranking rows");
        return value.getAsJsonArray();
    }

    private static void append(TreeMap<Integer, Entry> ranks, JsonArray rows, int limit) {
        if (rows == null) return;
        for (int i = 0; i < Math.min(limit, rows.size()); i++) {
            JsonObject row = object(rows.get(i));
            int rank = number(row, "rank", 0);
            if (rank <= 0 || rank > TOTAL_MAX || ranks.containsKey(rank)) continue;
            JsonObject user = child(row, "uinfo");
            JsonObject base = child(user, "base");
            JsonElement rawName = base == null ? null : base.get("name");
            if (rawName == null || !rawName.isJsonPrimitive() || !rawName.getAsJsonPrimitive().isString()) continue;
            String name = rawName.getAsString().trim();
            if (name.isEmpty()) continue;
            if (name.length() > 120) name = name.substring(0, 120);
            ranks.put(rank, new Entry(rank, name, Math.max(0, number(row, "accompany", 0))));
        }
    }

    private static JsonObject object(JsonElement value) {
        return value == null || !value.isJsonObject() ? null : value.getAsJsonObject();
    }

    private static JsonObject child(JsonObject parent, String key) {
        return parent == null ? null : object(parent.get(key));
    }

    private static int number(JsonObject parent, String key, int fallback) {
        try {
            JsonElement value = parent == null ? null : parent.get(key);
            return value == null || !value.isJsonPrimitive() ? fallback : Integer.parseInt(value.getAsString());
        } catch (NumberFormatException invalid) {
            return fallback;
        }
    }
}
