package com.RobinNotBad.BiliClient.model;

import org.json.JSONArray;
import org.json.JSONObject;

import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;

/** Same representation, two JSON spellings. Preserve each signed URL unchanged. */
final class DashStreamUrls {
    private DashStreamUrls() {}

    static String base(JSONObject json) {
        String primary = json.isNull("baseUrl") ? "" : json.optString("baseUrl", "");
        return primary.isEmpty() ? json.optString("base_url", "") : primary;
    }

    static List<String> backups(JSONObject json) {
        Set<String> ordered = new LinkedHashSet<>();
        append(json.optJSONArray("backupUrl"), ordered);
        append(json.optJSONArray("backup_url"), ordered);
        return new ArrayList<>(ordered);
    }

    private static void append(JSONArray array, Set<String> ordered) {
        if (array == null) return;
        for (int i = 0; i < array.length(); i++) {
            // Keep the original optString parsing contract; PlayerApi still owns URL validation.
            ordered.add(array.optString(i));
        }
    }
}
