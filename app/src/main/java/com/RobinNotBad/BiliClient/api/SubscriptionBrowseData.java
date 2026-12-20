package com.RobinNotBad.BiliClient.api;

import org.json.JSONArray;
import org.json.JSONObject;

import java.util.ArrayList;
import java.util.List;

/** Parses only read-only subscription and media identities. No network or account state. */
public final class SubscriptionBrowseData {
    public static final int FOLDER = 11;
    public static final int SEASON = 21;
    public static final int VIDEO = 2;
    public static final int PAGE_SIZE = 20;
    public static final int MAX_PAGES = 40;

    public static final class Item {
        public final long id;
        public final int type;
        public final String title, cover, bvid;
        public final int count;
        public final boolean unavailable;

        Item(long id, int type, String title, String cover, String bvid, int count, boolean unavailable) {
            this.id = id;
            this.type = type;
            this.title = title;
            this.cover = cover;
            this.bvid = bvid;
            this.count = count;
            this.unavailable = unavailable;
        }

        /** Different Bilibili ID namespaces can contain the same numeric ID. */
        public String key() {
            return type + ":" + id;
        }
    }

    public static final class Page {
        public final List<Item> items;
        public final boolean hasMore;

        Page(List<Item> items, boolean hasMore) {
            this.items = items;
            this.hasMore = hasMore;
        }
    }

    private SubscriptionBrowseData() {}

    public static Page parseList(JSONObject data) {
        ArrayList<Item> items = new ArrayList<>();
        JSONArray rows = data.optJSONArray("list");
        if (rows != null) for (int i = 0; i < rows.length(); i++) {
            JSONObject row = rows.optJSONObject(i);
            if (row == null) continue;
            int type = row.optInt("type", 0);
            long id = row.optLong("id", 0);
            if (id <= 0 || (type != FOLDER && type != SEASON)) continue;
            items.add(new Item(id, type, row.optString("title", ""), row.optString("cover", ""),
                    "", Math.max(0, row.optInt("media_count", 0)), row.optInt("state", 0) != 0));
        }
        return new Page(items, data.optBoolean("has_more", false));
    }

    public static Page parseMedia(JSONObject data, int subscriptionType, int page) {
        ArrayList<Item> items = new ArrayList<>();
        JSONArray rows = data.optJSONArray("medias");
        int rawCount = rows == null ? 0 : rows.length();
        for (int i = 0; i < rawCount; i++) {
            JSONObject row = rows.optJSONObject(i);
            if (row == null) continue;
            int expectedType = row.optInt("type", subscriptionType == SEASON ? VIDEO : 0);
            long id = row.optLong("id", 0);
            if (id <= 0 || expectedType != VIDEO) continue;
            items.add(new Item(id, VIDEO, row.optString("title", ""), row.optString("cover", ""),
                    row.optString("bvid", ""), 0, row.optInt("attr", 0) != 0));
        }
        boolean more;
        if (subscriptionType == FOLDER) {
            more = data.optBoolean("has_more", false);
        } else {
            JSONObject info = data.optJSONObject("info");
            int total = info == null ? 0 : info.optInt("media_count", 0);
            more = rawCount > 0 && (total > 0 ? (long) page * PAGE_SIZE < total : rawCount >= PAGE_SIZE);
        }
        return new Page(items, more);
    }

    public static boolean canRequest(int page) {
        return page >= 1 && page <= MAX_PAGES;
    }
}
