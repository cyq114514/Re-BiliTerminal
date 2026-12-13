package com.RobinNotBad.BiliClient.util;

import org.json.JSONArray;
import org.json.JSONException;

import java.util.ArrayList;
import java.util.List;

/** Reusable phrases entered explicitly by the user, not extracted from any draft or account. */
final class QuickPhraseStore {
    static final int MAX_COUNT = 20;
    static final int MAX_LENGTH = 32;
    private static final String KEY = "composer_quick_phrases";

    private QuickPhraseStore() {}

    static List<String> load() {
        return decode(SharedPreferencesUtil.getString(KEY, ""));
    }

    static void store(List<String> phrases) {
        SharedPreferencesUtil.putString(KEY, new JSONArray(phrases).toString());
    }

    static String normalize(String raw) {
        if (raw == null) return "";
        String entry = raw.trim();
        if (entry.length() > MAX_LENGTH || entry.indexOf('\n') >= 0 || entry.indexOf('\r') >= 0) return "";
        return entry;
    }

    static List<String> decode(String raw) {
        List<String> phrases = new ArrayList<>();
        if (raw == null || raw.isEmpty()) return phrases;
        try {
            JSONArray saved = new JSONArray(raw);
            for (int i = 0; i < saved.length() && phrases.size() < MAX_COUNT; i++) {
                Object item = saved.opt(i);
                if (!(item instanceof String)) continue;
                String phrase = normalize((String) item);
                if (!phrase.isEmpty() && !phrases.contains(phrase)) phrases.add(phrase);
            }
        } catch (JSONException ignored) {
            // Invalid local data is empty. Never print phrase content to logs.
        }
        return phrases;
    }
}
