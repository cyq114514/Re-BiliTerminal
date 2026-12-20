package com.RobinNotBad.BiliClient.util.music;

import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.List;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * LRC 歌词解析（纯逻辑，JVM 单测可覆盖）。
 *
 * <p>兼容 {@code [mm:ss.xx]}、{@code [mm:ss:xx]}、{@code [mm:ss]}；一行多个时间标签会展开成多条；
 * 忽略 {@code [ar:...]} / {@code [ti:...]} 等元信息行。
 */
public final class LrcParser {

    private static final Pattern TIME_TAG = Pattern.compile("\\[(\\d{1,3}):(\\d{1,2})(?:[.:](\\d{1,3}))?]");

    private LrcParser() {
    }

    public static final class Line {
        public final long timeMs;
        public final String text;

        public Line(long timeMs, String text) {
            this.timeMs = timeMs;
            this.text = text;
        }
    }

    public static List<Line> parse(String lrc) {
        List<Line> lines = new ArrayList<>();
        if (lrc == null || lrc.isEmpty()) return lines;
        String[] rawLines = lrc.split("\\r?\\n");
        for (String raw : rawLines) {
            if (raw == null) continue;
            String line = raw.trim();
            if (line.isEmpty()) continue;
            Matcher m = TIME_TAG.matcher(line);
            List<Long> times = new ArrayList<>();
            int lastEnd = 0;
            while (m.find()) {
                times.add(toMs(m.group(1), m.group(2), m.group(3)));
                lastEnd = m.end();
            }
            if (times.isEmpty()) continue;
            String text = line.substring(lastEnd).trim();
            if (text.isEmpty()) continue;
            for (Long time : times) lines.add(new Line(time, text));
        }
        Collections.sort(lines, new Comparator<Line>() {
            @Override
            public int compare(Line a, Line b) {
                return a.timeMs == b.timeMs ? 0 : (a.timeMs < b.timeMs ? -1 : 1);
            }
        });
        return lines;
    }

    /**
     * 当前播放位置对应的歌词行下标；早于第一句或空歌词返回 -1。
     */
    public static int findLine(List<Line> lines, long positionMs) {
        if (lines == null || lines.isEmpty()) return -1;
        int lo = 0, hi = lines.size() - 1, ans = -1;
        while (lo <= hi) {
            int mid = (lo + hi) >>> 1;
            if (lines.get(mid).timeMs <= positionMs) {
                ans = mid;
                lo = mid + 1;
            } else {
                hi = mid - 1;
            }
        }
        return ans;
    }

    public static String lineAt(List<Line> lines, long positionMs) {
        int idx = findLine(lines, positionMs);
        return idx >= 0 ? lines.get(idx).text : "";
    }

    private static long toMs(String min, String sec, String frac) {
        try {
            long ms = Long.parseLong(min) * 60_000L + Long.parseLong(sec) * 1000L;
            if (frac != null) {
                if (frac.length() == 1) ms += Long.parseLong(frac) * 100L;
                else if (frac.length() == 2) ms += Long.parseLong(frac) * 10L;
                else ms += Long.parseLong(frac.substring(0, 3));
            }
            return ms;
        } catch (Exception e) {
            return 0;
        }
    }
}
