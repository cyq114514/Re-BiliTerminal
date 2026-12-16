package com.RobinNotBad.BiliClient.api;

import com.RobinNotBad.BiliClient.model.VideoCard;
import com.RobinNotBad.BiliClient.util.DmImgParamUtil;
import com.RobinNotBad.BiliClient.util.NetWorkUtil;

import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

import java.io.IOException;
import java.net.URLEncoder;
import java.util.ArrayList;
import java.util.List;

/** Read-only projection of the signed-in user's existing dynamic video feed. */
public final class FollowVideoFeed {
    private FollowVideoFeed() {}

    public static final class Page {
        public final List<VideoCard> cards;
        public final String next;

        private Page(List<VideoCard> cards, String next) {
            this.cards = cards;
            this.next = next;
        }
    }

    public static Page fetch(String after) throws IOException, JSONException {
        String url = "https://api.bilibili.com/x/polymer/web-dynamic/v1/feed/all?type=video"
                + (after == null ? "" : "&offset=" + URLEncoder.encode(after, "UTF-8"))
                + "&features=" + DynamicApi.DYN_FEATURES;
        JSONObject response = NetWorkUtil.getJson(ConfInfoApi.signWBI(DmImgParamUtil.getDmImgParamsUrl(url)));
        return parse(response, after);
    }

    static Page parse(JSONObject root, String after) throws JSONException {
        if (root.optInt("code", -1) != 0) throw new JSONException("关注投稿加载失败");
        JSONObject data = root.getJSONObject("data");
        boolean more = data.optBoolean("has_more") || data.optInt("has_more", 0) == 1;
        String cursor = text(data, "offset");
        List<VideoCard> cards = new ArrayList<>();
        JSONArray entries = data.optJSONArray("items");
        if (entries == null && (!data.has("items") || !data.isNull("items"))) {
            throw new JSONException("关注投稿数据格式异常");
        }
        for (int i = 0; entries != null && i < entries.length(); i++) {
            JSONObject entry = entries.optJSONObject(i);
            if (!"DYNAMIC_TYPE_AV".equals(text(entry, "type"))) continue;
            JSONObject modules = entry.optJSONObject("modules");
            JSONObject dynamic = modules == null ? null : modules.optJSONObject("module_dynamic");
            JSONObject major = dynamic == null ? null : dynamic.optJSONObject("major");
            JSONObject archive = major == null ? null : major.optJSONObject("archive");
            if (archive == null || present(archive, "is_ad") || present(archive, "ad_info")
                    || present(archive, "business_info")) continue;
            String bvid = text(archive, "bvid");
            String title = text(archive, "title");
            if (bvid.isEmpty() || title.isEmpty()) continue;
            JSONObject author = modules.optJSONObject("module_author");
            JSONObject stats = archive.optJSONObject("stat");
            String views = text(stats, "play");
            if (views.isEmpty()) views = text(stats, "view");
            VideoCard card = new VideoCard(title, text(author, "name"), views, text(archive, "cover"),
                    archive.optLong("aid", 0), bvid);
            card.upMid = author == null ? 0 : author.optLong("mid", 0);
            card.duration = parseDuration(text(archive, "duration"));
            if (card.duration == 0) card.duration = parseDuration(text(archive, "duration_text"));
            if (card.duration == 0) card.duration = parseDuration(text(archive, "length"));
            cards.add(card);
        }
        return new Page(cards, more && !cursor.isEmpty() && !cursor.equals(after) ? cursor : null);
    }

    private static String text(JSONObject object, String key) {
        return object == null || object.isNull(key) ? "" : object.optString(key, "").trim();
    }

    private static boolean present(JSONObject object, String key) {
        Object value = object.opt(key);
        if (value == null || value == JSONObject.NULL) return false;
        if (value instanceof Boolean) return (Boolean) value;
        if (value instanceof Number) return ((Number) value).doubleValue() != 0;
        if (value instanceof JSONObject) return ((JSONObject) value).length() != 0;
        if (value instanceof JSONArray) return ((JSONArray) value).length() != 0;
        return !value.toString().trim().isEmpty();
    }

    static int parseDuration(String text) {
        if (!text.matches("[0-9]{1,8}(:[0-9]{1,2}){0,2}")) return 0;
        long seconds = 0;
        String[] parts = text.split(":");
        for (int i = 0; i < parts.length; i++) {
            int part = Integer.parseInt(parts[i]);
            if (i > 0 && part > 59) return 0;
            seconds = seconds * 60 + part;
        }
        return seconds <= Integer.MAX_VALUE ? (int) seconds : 0;
    }
}
