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
    private static final Pattern WORD_TIME_TAG = Pattern.compile("<(\\d{1,3}):(\\d{1,2})(?:[.:](\\d{1,3}))?>");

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

    /** 一个逐字（或词）片段的时间范围与原文本 */
    public static final class WordSpan {
        public final long startMs;
        public final long endMs;
        public final String text;

        public WordSpan(long startMs, long endMs, String text) {
            this.startMs = startMs;
            this.endMs = Math.max(startMs, endMs);
            this.text = text == null ? "" : text;
        }
    }

    /** ELRC 解析后的一行：行时间 + 纯文本 + 逐字时间片段 */
    public static final class WordLine {
        public final long timeMs;
        public final String text;
        public final List<WordSpan> words;
        public final boolean hasWordTiming;

        public WordLine(long timeMs, String text, List<WordSpan> words, boolean hasWordTiming) {
            this.timeMs = timeMs;
            this.text = text == null ? "" : text;
            this.words = words == null ? new ArrayList<>() : words;
            this.hasWordTiming = hasWordTiming && !this.words.isEmpty();
        }
    }

    /**
     * 解析增强 LRC（ELRC）：{@code [mm:ss.SSS]<mm:ss.SSS>词1<mm:ss.SSS>词2<mm:ss.SSS>}。
     * 每个 {@code <时间>} 是其后文本的开始时刻，下一个 {@code <时间>} 是它的结束时刻
     * （末尾的 {@code <时间>} 只是结束标记，不产生空词）。无 {@code <时间>} 的行退化为整行歌词。
     */
    public static List<WordLine> parseElrc(String elrc) {
        List<WordLine> lines = new ArrayList<>();
        if (elrc == null || elrc.isEmpty()) return lines;
        for (String raw : elrc.split("\\r?\\n")) {
            if (raw == null) continue;
            String line = raw.trim();
            if (line.isEmpty()) continue;
            Matcher headMatcher = TIME_TAG.matcher(line);
            List<Long> lineTimes = new ArrayList<>();
            int lastEnd = 0;
            while (headMatcher.find()) {
                lineTimes.add(toMs(headMatcher.group(1), headMatcher.group(2), headMatcher.group(3)));
                lastEnd = headMatcher.end();
            }
            if (lineTimes.isEmpty()) continue;
            String body = line.substring(lastEnd).trim();

            Matcher wm = WORD_TIME_TAG.matcher(body);
            List<Long> tagMs = new ArrayList<>();
            List<Integer> tagStart = new ArrayList<>();
            List<Integer> tagEnd = new ArrayList<>();
            while (wm.find()) {
                tagMs.add(toMs(wm.group(1), wm.group(2), wm.group(3)));
                tagStart.add(wm.start());
                tagEnd.add(wm.end());
            }
            if (tagMs.isEmpty()) {
                if (body.isEmpty()) continue;
                for (Long t : lineTimes) {
                    lines.add(new WordLine(t, body, new ArrayList<>(), false));
                }
                continue;
            }

            StringBuilder plain = new StringBuilder();
            List<WordSpan> words = new ArrayList<>();
            boolean positiveDuration = false;
            for (int i = 0; i < tagMs.size(); i++) {
                int from = tagEnd.get(i);
                int to = (i + 1 < tagStart.size()) ? tagStart.get(i + 1) : body.length();
                String seg = from <= to ? body.substring(from, to) : "";
                plain.append(seg);
                if (seg.isEmpty()) continue; // 末尾结束标签（或相邻空标签）不生成词
                long start = tagMs.get(i);
                long end = (i + 1 < tagMs.size()) ? tagMs.get(i + 1) : start;
                if (end > start) positiveDuration = true;
                words.add(new WordSpan(start, end, seg));
            }
            String text = plain.toString();
            if (text.trim().isEmpty()) continue;
            boolean distinctStart = false;
            for (int i = 1; i < words.size(); i++) {
                if (words.get(i).startMs != words.get(0).startMs) {
                    distinctStart = true;
                    break;
                }
            }
            boolean hasTiming = positiveDuration || distinctStart;
            long timeMs = lineTimes.get(0);
            for (Long t : lineTimes) {
                lines.add(new WordLine(t, text, words, hasTiming));
            }
        }
        Collections.sort(lines, new Comparator<WordLine>() {
            @Override
            public int compare(WordLine a, WordLine b) {
                return a.timeMs == b.timeMs ? 0 : (a.timeMs < b.timeMs ? -1 : 1);
            }
        });
        return lines;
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
