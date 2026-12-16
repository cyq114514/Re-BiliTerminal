package com.RobinNotBad.BiliClient.api;

import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;

import java.io.IOException;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

/** Public note response policy; endpoint/field references from BiliTerminal-RE NoteApi (163ebd64, GPLv3). */
public final class PublicVideoNotes {
    static final int PAGE_SIZE = 20;
    static final int MAX_PAGE = 50;
    private static final String HOST = "https://api.bilibili.com";
    private static final int MAX_CONTENT = 128 * 1024;

    public static final class Entry {
        public final long cvid;
        public final String title;
        public final String summary;

        Entry(long cvid, String title, String summary) {
            this.cvid = cvid;
            this.title = title;
            this.summary = summary;
        }
    }

    public static final class Page {
        public final boolean disabled;
        public final boolean hasMore;
        public final List<Entry> entries;

        Page(boolean disabled, boolean hasMore, List<Entry> entries) {
            this.disabled = disabled;
            this.hasMore = hasMore;
            this.entries = entries;
        }
    }

    private PublicVideoNotes() {}

    static String listUrl(long aid, int page) {
        if (aid <= 0 || page < 1 || page > MAX_PAGE) throw new IllegalArgumentException("Invalid public note page");
        return HOST + "/x/note/publish/list/archive?oid=" + aid + "&oid_type=0&ps=" + PAGE_SIZE + "&pn=" + page;
    }

    static String detailUrl(long cvid) {
        if (cvid <= 0) throw new IllegalArgumentException("Invalid public note");
        return HOST + "/x/note/publish/info?cvid=" + cvid;
    }

    static Page parseList(String response, int requestedPage) throws IOException {
        JsonObject data = responseData(response);
        List<Entry> entries = new ArrayList<>();
        JsonElement enabled = data.get("show_public_note");
        if (enabled != null && enabled.isJsonPrimitive()
                && "false".equalsIgnoreCase(enabled.getAsString())) return new Page(true, false, entries);
        JsonElement list = data.get("list");
        if ((list == null && enabled == null)
                || (list != null && !list.isJsonNull() && !list.isJsonArray())) {
            throw new IOException("Invalid public notes list");
        }
        Set<Long> known = new HashSet<>();
        if (list != null && list.isJsonArray()) {
            JsonArray array = list.getAsJsonArray();
            for (int i = 0; i < Math.min(array.size(), PAGE_SIZE); i++) {
                JsonObject item = object(array.get(i));
                long cvid = number(item, "cvid", 0);
                if (cvid <= 0 || !known.add(cvid)) continue;
                entries.add(new Entry(cvid, bounded(item, "title", 160), bounded(item, "summary", 320)));
            }
        }
        JsonObject page = object(data.get("page"));
        long count = number(page, "total", 0);
        long size = number(page, "size", 0);
        long current = number(page, "num", 0);
        boolean hasMore = requestedPage >= 1 && requestedPage < MAX_PAGE
                && current == requestedPage && size > 0 && size <= PAGE_SIZE && current * size < count;
        return new Page(false, hasMore, entries);
    }

    /** Return the existing note parser's minimum required fields, after verifying public identity. */
    static String detailData(String response, long expectedAid, long expectedCvid) throws IOException {
        JsonObject data = responseData(response);
        JsonObject arc = object(data.get("arc"));
        long aid = number(arc, "oid", 0);
        long cvid = number(data, "cvid", expectedCvid);
        if (expectedAid <= 0 || expectedCvid <= 0 || cvid != expectedCvid
                || (aid > 0 && aid != expectedAid)) throw new IOException("Public note identity mismatch");
        String content = text(data, "content");
        if (content.length() > MAX_CONTENT) throw new IOException("Public note too large");
        requireShallowJson(content);
        JsonObject safe = new JsonObject();
        safe.addProperty("title", bounded(data, "title", 160));
        safe.addProperty("summary", bounded(data, "summary", 320));
        safe.addProperty("content", content);
        if (aid > 0) {
            JsonObject verifiedArc = new JsonObject();
            verifiedArc.addProperty("oid", aid);
            safe.add("arc", verifiedArc);
        }
        return safe.toString();
    }

    /** No fallback to the wrong episode. A zero-second note uses 1ms because 0 is unset on the existing player wire. */
    public static int timestampMs(long expectedAid, long noteAid, long cid, long seconds,
                                  List<Long> pageCids) {
        if (expectedAid <= 0 || noteAid != expectedAid || cid <= 0 || seconds < 0
                || seconds > Integer.MAX_VALUE / 1000L || pageCids == null || !pageCids.contains(cid)) return -1;
        return (int) Math.max(1, seconds * 1000L);
    }

    private static JsonObject responseData(String raw) throws IOException {
        try {
            requireShallowJson(raw);
            JsonObject root = object(JsonParser.parseString(raw));
            if (number(root, "code", -1) != 0) throw new IOException("Public notes unavailable");
            JsonObject data = object(root.get("data"));
            if (data == null) throw new IOException("Missing public note data");
            return data;
        } catch (RuntimeException invalid) {
            throw new IOException("Unreadable public notes");
        }
    }

    // Bound recursive parser nesting without mistaking quoted JSON text for structure.
    private static void requireShallowJson(String raw) throws IOException {
        boolean quoted = false;
        boolean escaped = false;
        int depth = 0;
        for (int i = 0; i < raw.length(); i++) {
            char ch = raw.charAt(i);
            if (quoted) {
                if (escaped) escaped = false;
                else if (ch == '\\') escaped = true;
                else if (ch == '"') quoted = false;
            } else if (ch == '"') quoted = true;
            else if ((ch == '{' || ch == '[') && ++depth > 24) throw new IOException("Deep public note");
            else if ((ch == '}' || ch == ']') && --depth < 0) throw new IOException("Invalid public note");
        }
    }

    private static JsonObject object(JsonElement item) {
        return item == null || !item.isJsonObject() ? null : item.getAsJsonObject();
    }

    private static String text(JsonObject parent, String key) {
        JsonElement value = parent == null ? null : parent.get(key);
        return value == null || !value.isJsonPrimitive() ? "" : value.getAsString();
    }

    private static String bounded(JsonObject parent, String key, int limit) {
        String value = text(parent, key);
        return value.length() <= limit ? value : value.substring(0, limit);
    }

    private static long number(JsonObject parent, String key, long fallback) {
        try { return Long.parseLong(text(parent, key)); }
        catch (NumberFormatException ignored) { return fallback; }
    }
}
