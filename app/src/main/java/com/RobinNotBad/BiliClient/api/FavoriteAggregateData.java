package com.RobinNotBad.BiliClient.api;

import org.json.JSONArray;
import org.json.JSONObject;

import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

/** Aggregates only known video IDs from bounded pages in one account's own folders. */
public final class FavoriteAggregateData {
    public static final int FOLDER_CAP = 10;
    public static final int PAGE_SIZE = 20;
    public static final int PAGES_PER_FOLDER = 3;
    public static final int VISIBLE_CAP = 300;

    public static final class Catalog {
        public final List<Long> ids;
        public final boolean limited;
        Catalog(List<Long> ids, boolean limited) {
            this.ids = ids;
            this.limited = limited;
        }
    }

    public static final class Item {
        public final long aid, favoriteTime;
        public final String bvid, title, author, cover;
        public final boolean unavailable;

        Item(long aid, long favoriteTime, String bvid, String title, String author, String cover,
             boolean unavailable) {
            this.aid = aid;
            this.favoriteTime = favoriteTime;
            this.bvid = bvid;
            this.title = title;
            this.author = author;
            this.cover = cover;
            this.unavailable = unavailable;
        }
    }

    public static final class Page {
        public final List<Item> rows;
        public final boolean more;
        Page(List<Item> rows, boolean more) {
            this.rows = rows;
            this.more = more;
        }
    }

    private FavoriteAggregateData() {}

    public static Catalog catalog(JSONObject data) {
        ArrayList<Long> ids = new ArrayList<>();
        Set<Long> seen = new HashSet<>();
        boolean limited = data.optBoolean("has_more", false);
        JSONArray rows = data.optJSONArray("list");
        if (rows != null) for (int i = 0; i < rows.length(); i++) {
            JSONObject row = rows.optJSONObject(i);
            long id = row == null ? 0 : row.optLong("id", 0);
            if (id <= 0 || !seen.add(id)) continue;
            if (ids.size() == FOLDER_CAP) {
                limited = true;
                break;
            }
            ids.add(id);
        }
        return new Catalog(ids, limited);
    }

    public static Page page(JSONObject data) {
        ArrayList<Item> items = new ArrayList<>();
        JSONArray rows = data.optJSONArray("medias");
        if (rows != null) for (int i = 0; i < rows.length() && i < PAGE_SIZE; i++) {
            JSONObject row = rows.optJSONObject(i);
            if (row == null || row.optInt("type", 0) != 2) continue;
            long aid = row.optLong("id", 0);
            if (aid <= 0) continue;
            JSONObject up = row.optJSONObject("upper");
            items.add(new Item(aid, Math.max(0, row.optLong("fav_time", 0)),
                    row.optString("bvid", ""), row.optString("title", ""),
                    up == null ? "" : up.optString("name", ""), row.optString("cover", ""),
                    row.optInt("attr", 0) != 0));
        }
        return new Page(items, data.optBoolean("has_more", false));
    }

    public static void merge(Map<Long, Item> into, Page page) {
        for (Item candidate : page.rows) {
            Item old = into.get(candidate.aid);
            // A playable copy takes precedence; ordering is still the newest known favorite time.
            if (old == null) {
                into.put(candidate.aid, candidate);
                continue;
            }
            Item preferred = old.unavailable != candidate.unavailable
                    ? old.unavailable ? candidate : old
                    : candidate.favoriteTime > old.favoriteTime ? candidate : old;
            long time = Math.max(old.favoriteTime, candidate.favoriteTime);
            if (preferred.favoriteTime != time) {
                preferred = new Item(preferred.aid, time, preferred.bvid, preferred.title,
                        preferred.author, preferred.cover, preferred.unavailable);
            }
            into.put(preferred.aid, preferred);
        }
    }

    public static List<Item> visible(Map<Long, Item> merged) {
        ArrayList<Item> rows = new ArrayList<>(merged.values());
        Collections.sort(rows, new Comparator<Item>() {
            @Override
            public int compare(Item a, Item b) {
                int order = Long.compare(b.favoriteTime, a.favoriteTime);
                return order != 0 ? order : Long.compare(a.aid, b.aid);
            }
        });
        return rows.subList(0, Math.min(VISIBLE_CAP, rows.size()));
    }

    public static int nextPage(int current, boolean more) {
        return more && current >= 1 && current < PAGES_PER_FOLDER ? current + 1 : 0;
    }
}
