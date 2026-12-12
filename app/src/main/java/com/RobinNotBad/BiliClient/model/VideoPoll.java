package com.RobinNotBad.BiliClient.model;

import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;

/** A read-only timed poll from an official Bilibili video command. */
public final class VideoPoll {
    public final long id;
    public final String question;
    public final int startMs;
    public final int durationMs;
    public final List<Option> options;

    private VideoPoll(long id, String question, int startMs, int durationMs, List<Option> options) {
        this.id = id;
        this.question = question;
        this.startMs = startMs;
        this.durationMs = durationMs;
        this.options = Collections.unmodifiableList(options);
    }

    public boolean isVisibleAt(int positionMs) {
        return positionMs >= startMs && (long) positionMs < (long) startMs + durationMs;
    }

    public static VideoPoll fromJson(int startMs, String extra) throws JSONException {
        if (startMs < 0 || extra.length() > 32_768) return null;
        JSONObject json = new JSONObject(extra);
        long id = json.optLong("vote_id", 0);
        String question = json.optString("question", "").trim();
        int duration = json.optInt("duration", 0);
        JSONArray rows = json.optJSONArray("options");
        if (id <= 0 || question.isEmpty() || duration <= 0 || rows == null
                || rows.length() < 2 || rows.length() > 20) return null;
        List<Option> options = new ArrayList<>(rows.length());
        for (int i = 0; i < rows.length(); i++) {
            JSONObject row = rows.optJSONObject(i);
            if (row == null) return null;
            String label = row.optString("desc", "").trim();
            if (label.isEmpty()) return null;
            options.add(new Option(label, Math.max(0L, row.optLong("cnt", 0))));
        }
        return new VideoPoll(id, question, startMs, Math.min(duration, 60_000), options);
    }

    public static final class Option {
        public final String label;
        public final long count;

        private Option(String label, long count) {
            this.label = label;
            this.count = count;
        }
    }
}
