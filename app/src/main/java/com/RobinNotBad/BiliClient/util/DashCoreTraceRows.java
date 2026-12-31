package com.RobinNotBad.BiliClient.util;

import java.util.ArrayDeque;
import java.util.Iterator;
import java.util.HashMap;
import java.util.Map;
import java.util.regex.Pattern;

/** Opt-in CSV only. Retain index identity and recent evidence inside the recorder's character budget.
 *  All callers use fixed event names and numeric fields. Owned by the synchronized DashCoreTrace. */
final class DashCoreTraceRows {
    static final int MAX_CHARS = 47_800; // DashCoreDiagnosticsLog caps each section at 48,000.
    private static final int MAX_EVENTS = 1800;
    private static final int MAX_ANCHORS = 16;
    private static final String HEADER = "elapsed_ms,event,track,request,a,b,c\n";
    private static final Pattern EVENT_NAME = Pattern.compile("[a-z][a-z0-9_]{0,47}");
    private final ArrayDeque<Row> rows = new ArrayDeque<>();
    private final Map<String, Row> terminal = new HashMap<>();
    private int chars = HEADER.length(), anchors;
    private long dropped;

    private static final class Row {
        final String text;
        final boolean anchor, important;
        Row(String text, boolean anchor, boolean important) {
            this.text = text;
            this.anchor = anchor;
            this.important = important;
        }
    }

    void add(long elapsed, String name, char track, long request, long a, long b, long c) {
        if (name == null || !EVENT_NAME.matcher(name).matches()
                || (track != '-' && track != 'v' && track != 'a')) {
            dropped++;
            return;
        }
        String line = elapsed + "," + name + "," + track + "," + request + ","
                + a + "," + b + "," + c + "\n";
        boolean pin = anchors < MAX_ANCHORS && ("source".equals(name) || "index_ready".equals(name)
                || "presentation_declared".equals(name) || "index_timing".equals(name)
                || "index_extent".equals(name) || "index_tail".equals(name)
                || "manifest_indexed".equals(name) || "manifest_baseurl_fallback".equals(name));
        boolean important = name.startsWith("native_completion") || name.startsWith("resume_")
                || "interrupted".equals(name) || "closed".equals(name) || "seek_generation".equals(name);
        // Latest terminal group survives even a flood of other important events.
        // Only one row per fixed event is pinned, so repeated resume actions stay bounded.
        if ("native_completion".equals(name)) terminal.clear();
        boolean terminalPart = "native_completion".equals(name)
                || "native_completion_state".equals(name) || "native_completion_generation".equals(name)
                || "native_completion_disposition".equals(name) || "resume_path".equals(name)
                || "resume_seek_rejected".equals(name) || "seek_generation".equals(name)
                || "closed".equals(name);
        while (rows.size() >= MAX_EVENTS || chars + line.length() > MAX_CHARS) {
            if (!evict(false) && !evict(true)) {
                dropped++;
                return;
            }
        }
        if (pin) anchors++;
        Row entry = new Row(line, pin, important);
        rows.addLast(entry);
        if (terminalPart) terminal.put(name, entry);
        chars += line.length();
    }

    private boolean evict(boolean importantAllowed) {
        Iterator<Row> iterator = rows.iterator();
        while (iterator.hasNext()) {
            Row row = iterator.next();
            if (row.anchor || terminal.containsValue(row) || (!importantAllowed && row.important)) continue;
            chars -= row.text.length();
            iterator.remove();
            dropped++;
            return true;
        }
        return false;
    }

    String snapshot() {
        StringBuilder result = new StringBuilder(chars + 32).append(HEADER);
        for (Row row : rows) result.append(row.text);
        return result.append("dropped=").append(dropped).toString();
    }
}
