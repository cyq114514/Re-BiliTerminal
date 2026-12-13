package com.RobinNotBad.BiliClient.util;

import org.json.JSONObject;

/** Extracts the representations the Opus service provides without changing whitespace in code. */
public final class ArticleCodeContent {
    private ArticleCodeContent() {}

    public static String imageUrl(JSONObject code) {
        JSONObject image = code != null ? code.optJSONObject("pic") : null;
        String url = readString(image, "url").trim();
        if (url.startsWith("//")) return "https:" + url;
        if (url.startsWith("https://") || url.startsWith("http://")) return url;
        return "";
    }

    public static String plainText(JSONObject code) {
        String text = readString(code, "text");
        if (text.isEmpty()) text = readString(code, "words");
        if (text.isEmpty()) text = readString(code, "content");
        return text;
    }

    public static String formula(JSONObject node) {
        return readString(node != null ? node.optJSONObject("formula") : null, "latex_content");
    }

    private static String readString(JSONObject object, String key) {
        if (object == null) return "";
        Object value = object.opt(key);
        return value instanceof String ? (String) value : "";
    }
}
