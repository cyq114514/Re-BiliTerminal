package com.RobinNotBad.BiliClient.api;

import java.io.ByteArrayOutputStream;
import java.nio.charset.Charset;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.zip.DataFormatException;
import java.util.zip.Inflater;

import okio.ByteString;

/**
 * 酷我歌词响应体解码器：把 {@code newlyric.kuwo.cn} 返回的二进制密文还原成普通 LRC 文本。
 *
 * <p>响应格式为 {@code tp=content} 起头的文本头 + {@code \r\n\r\n} 分隔 + zlib 压缩数据：
 * <ul>
 *   <li>{@code lrcx=1}（逐字歌词）：解压后是 Base64 密文，再按 {@code yeelion} 循环 XOR，
 *       最后按 GB18030 解码；正文每行带 {@code <开始,结束>} 逐字标签。</li>
 *   <li>非逐字：解压后直接是 GB18030 文本。</li>
 * </ul>
 *
 * <p>输出前会把逐字标签收敛成行级 {@code [mm:ss.ccc]} LRC（与项目现有播放器歌词格式一致），
 * 并处理酷我的两个已知特性：头部 {@code [kuwo:八进制]} 偏移标签（用于换算逐字时间），
 * 以及译文行常以「下一句原文开头的时间」标记导致译文晚一句出现的问题（按相邻行对齐）。
 */
public final class KuwoLyricDecoder {

    private static final byte[] XOR_KEY = "yeelion".getBytes(StandardCharsets.US_ASCII);
    private static final Charset GB18030 = Charset.forName("GB18030");
    private static final byte[] MAGIC = "tp=content".getBytes(StandardCharsets.US_ASCII);
    private static final byte[] SEPARATOR = {'\r', '\n', '\r', '\n'};

    private static final Pattern TAG_RE = Pattern.compile(
            "\\[(ver|ti|ar|al|offset|by|kuwo):\\s*(\\S+(?:\\s+\\S+)*)\\s*]");
    private static final Pattern LINE_TIME_RE = Pattern.compile("^\\[([\\d:.]*)]");
    private static final Pattern WORD_TAG_RE = Pattern.compile("<-?\\d+,-?\\d+(?:,-?\\d+)?>");
    private static final Pattern TWO_DIGIT_MS_RE = Pattern.compile("\\.\\d\\d$");

    private KuwoLyricDecoder() {
    }

    /**
     * 解码酷我歌词响应体为 LRC 文本。
     *
     * @param body HTTP 响应原始字节
     * @return LRC 文本；响应不是预期格式/解密失败时返回空字符串
     */
    public static String decodeToLrc(byte[] body) {
        return parseLrc(decodeText(body));
    }

    /**
     * 解码酷我歌词响应体为增强 LRC（ELRC）：有真实逐字时间的行写成
     * {@code [mm:ss.SSS]<mm:ss.SSS>词…<mm:ss.SSS>}，无逐字时间的行保持行级时间标签。
     */
    public static String decodeToElrc(byte[] body) {
        return parseElrc(decodeText(body));
    }

    private static String decodeText(byte[] body) {
        if (body == null || body.length < MAGIC.length) return null;
        for (int i = 0; i < MAGIC.length; i++) {
            if (body[i] != MAGIC[i]) return null;
        }
        int sep = indexOf(body, SEPARATOR, MAGIC.length);
        if (sep < 0) return null;

        String header = new String(body, 0, sep, StandardCharsets.ISO_8859_1);
        boolean lrcx = header.contains("lrcx=1");

        byte[] compressed = new byte[body.length - sep - SEPARATOR.length];
        System.arraycopy(body, sep + SEPARATOR.length, compressed, 0, compressed.length);
        byte[] decompressed = inflate(compressed);
        if (decompressed == null || decompressed.length == 0) return null;

        byte[] textBytes;
        if (lrcx) {
            ByteString cipher = ByteString.decodeBase64(
                    new String(decompressed, StandardCharsets.ISO_8859_1).trim());
            if (cipher == null) return null;
            byte[] cipherBytes = cipher.toByteArray();
            textBytes = new byte[cipherBytes.length];
            for (int i = 0; i < cipherBytes.length; i++) {
                textBytes[i] = (byte) (cipherBytes[i] ^ XOR_KEY[i % XOR_KEY.length]);
            }
        } else {
            textBytes = decompressed;
        }

        return new String(textBytes, GB18030);
    }

    /** 把解码后的酷我歌词原文解析成增强 LRC（ELRC），保留逐字开始与结束时间标签。 */
    static String parseElrc(String raw) {
        if (raw == null || raw.trim().isEmpty()) return "";
        long[] offsets = {1L, 1L};
        List<String> tags = parseTags(raw, offsets);
        ParsedLines parsed = parseLyricLines(raw, offsets[0], offsets[1]);
        alignTranslations(parsed.lines, parsed.timings);

        StringBuilder out = new StringBuilder();
        for (String tag : tags) {
            if (out.length() > 0) out.append('\n');
            out.append(tag);
        }
        for (int i = 0; i < parsed.timings.size(); i++) {
            Timing timing = parsed.timings.get(i);
            if (out.length() > 0) out.append('\n');
            if (!timing.hasWordTiming || timing.words.isEmpty()) {
                out.append('[').append(timing.time).append(']').append(parsed.lines.get(i).text);
                continue;
            }
            out.append('[').append(formatTimestamp(timing.lineStartMs)).append(']');
            for (Word word : timing.words) {
                out.append('<').append(formatTimestamp(word.startMs)).append('>').append(word.text);
            }
            Word last = timing.words.get(timing.words.size() - 1);
            long endMs = last.startMs + Math.max(0L, last.durationMs);
            out.append('<').append(formatTimestamp(endMs)).append('>');
        }
        return out.toString();
    }

    static String formatTimestamp(long ms) {
        long safe = Math.max(0L, ms);
        return String.format(Locale.ROOT, "%02d:%02d.%03d", safe / 60000L, (safe % 60000L) / 1000L, safe % 1000L);
    }

    /** 把解码后的酷我歌词原文解析成行级 LRC（含元数据标签）。 */
    static String parseLrc(String raw) {
        if (raw == null || raw.trim().isEmpty()) return "";
        long[] offsets = {1L, 1L};
        List<String> tags = parseTags(raw, offsets);
        ParsedLines parsed = parseLyricLines(raw, offsets[0], offsets[1]);
        alignTranslations(parsed.lines, parsed.timings);

        StringBuilder out = new StringBuilder();
        for (String tag : tags) {
            if (out.length() > 0) out.append('\n');
            out.append(tag);
        }
        for (Line line : parsed.lines) {
            if (out.length() > 0) out.append('\n');
            out.append('[').append(line.time).append(']').append(line.text);
        }
        return out.toString();
    }

    // ==================== 头部标签 ====================

    private static List<String> parseTags(String raw, long[] offsets) {
        List<String> tags = new ArrayList<>();
        for (String rawLine : raw.split("\n")) {
            String line = rawLine.trim();
            if (line.isEmpty()) continue;
            Matcher m = TAG_RE.matcher(line);
            if (!m.find()) continue;
            String key = m.group(1);
            String value = m.group(2).trim();
            if ("kuwo".equals(key)) {
                // 形如 "075540][..."：取第一个 "][" 之前的部分按八进制解析，前段是分子、末位是分母系数
                int cut = value.indexOf("][");
                String numeric = cut >= 0 ? value.substring(0, cut) : value;
                try {
                    long num = Long.parseLong(numeric, 8);
                    offsets[0] = num / 10;
                    offsets[1] = num % 10;
                } catch (NumberFormatException ignored) {
                }
                if (offsets[0] <= 0) offsets[0] = 1;
                if (offsets[1] <= 0) offsets[1] = 1;
            } else {
                tags.add(line);
            }
        }
        return tags;
    }

    // ==================== 正文解析 ====================

    private static final class Line {
        String time;
        String text;

        Line(String time, String text) {
            this.time = time;
            this.text = text;
        }
    }

    private static final class Word {
        String text;
        long startMs;
        long durationMs;
    }

    private static final class Timing {
        String time;
        long lineStartMs;
        List<Word> words = new ArrayList<>();
        boolean hasWordTiming;
        boolean isTranslation;
        boolean isTimingPlaceholder;
    }

    private static final class ParsedLines {
        final List<Line> lines = new ArrayList<>();
        final List<Timing> timings = new ArrayList<>();
    }

    private static ParsedLines parseLyricLines(String raw, long offset, long offset2) {
        ParsedLines out = new ParsedLines();
        for (String rawLine : raw.split("\n")) {
            String line = rawLine.trim();
            if (line.isEmpty()) continue;
            Matcher timeMatcher = LINE_TIME_RE.matcher(line);
            if (!timeMatcher.find()) continue;

            String timeStr = timeMatcher.group(1);
            String normalized = TWO_DIGIT_MS_RE.matcher(timeStr).find() ? timeStr + "0" : timeStr;
            long lineStartMs = Math.round(timeToSeconds(normalized) * 1000.0);
            String body = line.substring(timeMatcher.end()).trim();

            List<int[]> tagRanges = new ArrayList<>();
            Matcher wordMatcher = WORD_TAG_RE.matcher(body);
            while (wordMatcher.find()) {
                tagRanges.add(new int[]{wordMatcher.start(), wordMatcher.end()});
            }

            Timing timing = new Timing();
            timing.time = normalized;
            timing.lineStartMs = lineStartMs;

            if (tagRanges.isEmpty()) {
                out.lines.add(new Line(normalized, body));
                Word word = new Word();
                word.text = body;
                word.startMs = lineStartMs;
                word.durationMs = 0;
                timing.words.add(word);
                timing.hasWordTiming = false;
                timing.isTimingPlaceholder = false;
                out.timings.add(timing);
                continue;
            }

            StringBuilder plain = new StringBuilder();
            for (int i = 0; i < tagRanges.size(); i++) {
                int[] range = tagRanges.get(i);
                String tag = body.substring(range[0], range[1]);
                String inner = tag.substring(1, tag.length() - 1);
                String[] parts = inner.split(",");
                long x = parseLong(parts.length > 0 ? parts[0] : "0");
                long y = parseLong(parts.length > 1 ? parts[1] : "0");
                int textStart = range[1];
                int textEnd = i + 1 < tagRanges.size() ? tagRanges.get(i + 1)[0] : body.length();
                String wordText = textStart <= textEnd ? body.substring(textStart, textEnd) : "";

                double relativeStart = (x + y) / (2.0 * offset);
                double duration = Math.abs(x - y) / (2.0 * offset2);
                Word word = new Word();
                word.text = wordText;
                word.startMs = lineStartMs + Math.round(relativeStart);
                word.durationMs = Math.round(duration);
                timing.words.add(word);
                plain.append(wordText);
            }

            boolean hasTiming = false;
            for (Word word : timing.words) {
                if (word.startMs != lineStartMs || word.durationMs != 0) {
                    hasTiming = true;
                    break;
                }
            }
            out.lines.add(new Line(normalized, plain.toString()));
            timing.hasWordTiming = hasTiming;
            timing.isTimingPlaceholder = !hasTiming;
            if (!timing.words.isEmpty()) timing.lineStartMs = timing.words.get(0).startMs;
            out.timings.add(timing);
        }

        // 只有与下一条逐字原文同刻的零值空行，才是译文占位：倒序同步移除两种表示
        for (int index = out.lines.size() - 2; index >= 0; index--) {
            if (out.timings.get(index).isTimingPlaceholder
                    && out.lines.get(index).text.trim().isEmpty()
                    && out.timings.get(index + 1).hasWordTiming
                    && timeToSeconds(out.timings.get(index).time)
                    == timeToSeconds(out.timings.get(index + 1).time)) {
                out.lines.remove(index);
                out.timings.remove(index);
            }
        }
        return out;
    }

    // ==================== 译文行对齐 ====================

    /**
     * 酷我把译文放在原文之后，却常用下一句原文的时间标记译文行。
     * 以「有实际逐字时间的原文 + 零值逐字占位译文 + 下一原文同刻」配对，
     * 把译文行的时间改回上一句原文的时间（保留行顺序）。
     */
    private static void alignTranslations(List<Line> lines, List<Timing> timings) {
        boolean timed = false;
        for (Timing timing : timings) {
            if (timing.hasWordTiming) {
                timed = true;
                break;
            }
        }
        boolean plainLayout = !timed && isShiftedPlainBilingualBlock(lines);
        boolean aligned = false;

        for (int index = 1; index < lines.size(); index++) {
            int previous = index - 1;
            if (lines.get(index).text.trim().isEmpty() || timings.get(index).hasWordTiming) continue;

            Boolean originalKind = textKind(lines.get(previous).text);
            Boolean currentKind = textKind(lines.get(index).text);
            boolean bilingualPair = originalKind != null && currentKind != null
                    && currentKind.equals(!originalKind);

            boolean candidate = timed
                    ? timings.get(previous).hasWordTiming && timings.get(index).isTimingPlaceholder
                    : plainLayout && bilingualPair;
            if (!candidate) continue;

            double time = timeToSeconds(timings.get(index).time);
            double previousTime = timeToSeconds(timings.get(previous).time);
            if (time == previousTime && timed) {
                timings.get(index).isTranslation = bilingualPair;
                continue;
            }
            if (time <= previousTime) continue;

            boolean boundary;
            if (index + 1 < lines.size()) {
                double nextTime = timeToSeconds(timings.get(index + 1).time);
                boolean nextIsEmpty = lines.get(index + 1).text.trim().isEmpty();
                boolean nextMatches = timed
                        ? timings.get(index + 1).hasWordTiming
                        : textKind(lines.get(index + 1).text) != null
                        && textKind(lines.get(index + 1).text).equals(originalKind);
                boundary = time == nextTime && (nextIsEmpty || nextMatches);
            } else {
                boundary = aligned && (timings.get(index).isTimingPlaceholder || bilingualPair);
            }
            if (!boundary) continue;

            lines.get(index).time = lines.get(previous).time;
            timings.get(index).time = timings.get(previous).time;
            timings.get(index).lineStartMs = timings.get(previous).lineStartMs;
            timings.get(index).isTranslation = true;
            for (Word word : timings.get(index).words) {
                word.startMs = timings.get(index).lineStartMs;
            }
            aligned = true;
        }
    }

    /**
     * 普通 LRC 没有逐字结构可用于区分原文与译文，必须整体满足：
     * 原文/译文成对交替、译文时间等于下一句原文时间、末尾有空行作为边界。
     */
    private static boolean isShiftedPlainBilingualBlock(List<Line> lines) {
        if (lines.size() < 5 || lines.size() % 2 == 0) return false;
        if (!lines.get(lines.size() - 1).text.trim().isEmpty()) return false;
        Boolean originalKind = textKind(lines.get(0).text);
        if (originalKind == null) return false;
        for (int pairIndex = 0; pairIndex < (lines.size() - 1) / 2; pairIndex++) {
            Line original = lines.get(pairIndex * 2);
            Line translation = lines.get(pairIndex * 2 + 1);
            Line nextOriginal = lines.get((pairIndex + 1) * 2);
            Boolean firstKind = textKind(original.text);
            Boolean secondKind = textKind(translation.text);
            if (firstKind == null || !firstKind.equals(originalKind)) return false;
            if (secondKind == null || !secondKind.equals(!originalKind)) return false;
            if (!(timeToSeconds(original.time) < timeToSeconds(translation.time))) return false;
            if (timeToSeconds(translation.time) != timeToSeconds(nextOriginal.time)) return false;
        }
        return true;
    }

    /** 只区分「纯汉字」与「纯拉丁字母」文本；混合/其他返回 null，不参与普通双语行判断。 */
    private static Boolean textKind(String text) {
        if (text == null) return null;
        boolean han = false;
        boolean latin = false;
        for (int i = 0; i < text.length(); i++) {
            char ch = text.charAt(i);
            if ((ch >= '\u3400' && ch <= '\u4dbf') || (ch >= '\u4e00' && ch <= '\u9fff')) {
                han = true;
            } else if (Character.isLetterOrDigit(ch) && ch < 128) {
                latin = true;
            }
        }
        if (han && !latin) return Boolean.TRUE;
        if (!han && latin) return Boolean.FALSE;
        return null;
    }

    // ==================== 工具函数 ====================

    /** 把 {@code mm:ss.SSS}（或 {@code mm:ss}）时间串转为秒。 */
    static double timeToSeconds(String time) {
        if (time == null) return 0.0;
        int colon = time.indexOf(':');
        if (colon < 0) return 0.0;
        // 与上游一致：只接受恰好两段 mm:ss[.fff]
        if (time.indexOf(':', colon + 1) >= 0) return 0.0;
        double minutes = parseDouble(time.substring(0, colon));
        String secondsPart = time.substring(colon + 1);
        double seconds;
        double millis = 0.0;
        int dot = secondsPart.indexOf('.');
        if (dot < 0) {
            seconds = parseDouble(secondsPart);
        } else {
            seconds = parseDouble(secondsPart.substring(0, dot));
            String fraction = secondsPart.substring(dot + 1);
            if (fraction.length() > 3) fraction = fraction.substring(0, 3);
            StringBuilder padded = new StringBuilder(fraction);
            while (padded.length() < 3) padded.append('0');
            millis = parseDouble(padded.toString());
        }
        return minutes * 60.0 + seconds + millis / 1000.0;
    }

    private static double parseDouble(String value) {
        if (value == null || value.isEmpty()) return 0.0;
        try {
            return Double.parseDouble(value);
        } catch (NumberFormatException e) {
            return 0.0;
        }
    }

    private static long parseLong(String value) {
        if (value == null || value.isEmpty()) return 0L;
        try {
            return Long.parseLong(value.trim());
        } catch (NumberFormatException e) {
            return 0L;
        }
    }

    private static byte[] inflate(byte[] compressed) {
        Inflater inflater = new Inflater();
        try {
            inflater.setInput(compressed);
            ByteArrayOutputStream out = new ByteArrayOutputStream(Math.max(256, compressed.length * 3));
            byte[] buffer = new byte[8192];
            while (!inflater.finished()) {
                int count = inflater.inflate(buffer);
                if (count > 0) {
                    out.write(buffer, 0, count);
                } else if (inflater.needsInput() || inflater.needsDictionary()) {
                    break;
                } else {
                    // 没有进展也没有结束：数据损坏，避免死循环
                    return null;
                }
            }
            return out.toByteArray();
        } catch (DataFormatException e) {
            return null;
        } finally {
            inflater.end();
        }
    }

    private static int indexOf(byte[] data, byte[] pattern, int from) {
        outer:
        for (int i = from; i <= data.length - pattern.length; i++) {
            for (int j = 0; j < pattern.length; j++) {
                if (data[i + j] != pattern[j]) continue outer;
            }
            return i;
        }
        return -1;
    }
}
