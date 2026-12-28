package com.RobinNotBad.BiliClient.util;

import com.RobinNotBad.BiliClient.model.HiwearAnnouncement;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * 解析 HiWear 公告帖的首帖正文（BBCode 原文）为 {@link HiwearAnnouncement}。
 *
 * <p>约定的格式（字段行可在任意位置，缺哪个都行）：
 * <pre>
 * 【公告】标题
 *
 * 【公告类型】版本更新
 * 【发布时间】2026-12-24
 * 【发布人】Qcumber100
 * 【适用版本】全部版本 / 1.5.2 及以上
 * 【公告状态】有效
 *
 * 正文……
 *
 * 公告编号：20261224-01
 * 最后更新：2026-12-24
 * </pre>
 *
 * <p>方括号里的字段名兼容全角/半角冒号、前后空白；正文里的 BBCode 标签会被剥掉，
 * 只留可读文本。未知的方括号内容按原样保留，避免误伤正文里的「[图片]」等写法。
 */
public final class HiwearAnnouncementParser {
    private HiwearAnnouncementParser() {
    }

    /** 字段名行：【公告类型】值，或【公告类型】：值。 */
    private static final Pattern BRACKET_FIELD = Pattern.compile(
            "^【\\s*(公告类型|发布时间|发布人|适用版本|公告状态)\\s*】\\s*[:：]?\\s*(.*)$");
    /** 正文首行的标题行：【公告】标题。 */
    private static final Pattern TITLE_LINE = Pattern.compile("^【\\s*公告\\s*】\\s*(.*)$");
    /** 尾部 / 任意位置的「公告编号：xxx」「最后更新：xxx」，冒号全半角均可。 */
    private static final Pattern COLON_FIELD = Pattern.compile(
            "^(公告编号|最后更新|公告类型|发布时间|发布人|适用版本|公告状态)\\s*[:：]\\s*(.*)$");

    /** 已知 BBCode 标签（不成对出现也照剥）。 */
    private static final Pattern BBCODE_TAG = Pattern.compile(
            "(?i)\\[/?(?:b|i|u|s|color|size|font|center|left|right|quote|list|code|indent|spoiler|hr|url|img|media|attach|highlight)(?:=[^\\]]*)?\\]");
    private static final Pattern BBCODE_IMG = Pattern.compile("(?i)\\[img(?:=[^\\]]*)?].*?\\[/img\\]");


    public static HiwearAnnouncement parse(long topicId, String topicTitle, String rawContent, long timestamp) {
        HiwearAnnouncement announcement = new HiwearAnnouncement();
        announcement.topicId = topicId;
        announcement.timestamp = timestamp;

        // API rejects oversize posts before parsing; also defend direct callers.
        if (rawContent == null || rawContent.length() > 8192) return announcement;
        String normalized = normalize(rawContent);
        String[] lines = normalized.split("\n", -1);
        int start = skipPasteArtifacts(lines);

        List<String> bodyLines = new ArrayList<>();
        boolean titleSeen = false;
        boolean titleMarkerSeen = false;
        boolean scopeSeen = false;
        for (int i = start; i < lines.length; i++) {
            String stripped = stripBbCode(lines[i]);
            // Use a separate candidate only to identify the field. Invisible
            // formatting must neither erase a restriction nor rewrite prose.
            if (stripped.indexOf('适') >= 0) {
                StringBuilder field = new StringBuilder(stripped.length());
                boolean malformed = false;
                for (int j = 0; j < stripped.length();) {
                    int c = stripped.codePointAt(j);
                    j += Character.charCount(c);
                    if (Character.getType(c) == Character.FORMAT ||
                            (Character.isISOControl(c) && c != '\t') || c == 0x2028 || c == 0x2029) {
                        malformed = true;
                        continue;
                    }
                    field.appendCodePoint(Character.isSpaceChar(c) ? ' ' : c);
                }
                String candidate = field.toString().trim();
                boolean bracketed = candidate.startsWith("【")
                        && candidate.substring(1).trim().startsWith("适用版本")
                        && BRACKET_FIELD.matcher(candidate).matches();
                if (bracketed || (candidate.startsWith("适用版本") && COLON_FIELD.matcher(candidate).matches())) {
                    if (malformed) return announcement;
                    stripped = candidate;
                }
            }
            String line = stripped.trim();
            if (line.isEmpty()) {
                bodyLines.add("");
                continue;
            }
            if (!titleSeen) {
                Matcher titleMatcher = TITLE_LINE.matcher(line);
                if (titleMatcher.matches()) {
                    announcement.title = titleMatcher.group(1).trim();
                    titleSeen = true;
                    titleMarkerSeen = true;
                    continue;
                }
                //标题行前面的字段行不阻断标题识别（模板允许字段任意排列）；
                //一旦出现真正的正文行，后面的【公告】就不再当标题，避免正文被误吞
                if (!BRACKET_FIELD.matcher(line).matches() && !COLON_FIELD.matcher(line).matches()) {
                    titleSeen = true;
                }
            }
            Matcher bracket = BRACKET_FIELD.matcher(line);
            if (bracket.matches()) {
                if ("适用版本".equals(bracket.group(1))) {
                    if (scopeSeen || bracket.group(2).trim().isEmpty()) return announcement;
                    scopeSeen = true;
                }
                applyField(announcement, bracket.group(1), bracket.group(2));
                continue;
            }
            Matcher colon = COLON_FIELD.matcher(line);
            if (colon.matches()) {
                if ("适用版本".equals(colon.group(1))) {
                    if (scopeSeen || colon.group(2).trim().isEmpty()) return announcement;
                    scopeSeen = true;
                }
                applyField(announcement, colon.group(1), colon.group(2));
                continue;
            }
            bodyLines.add(line);
        }

        announcement.body = joinBody(bodyLines);
        if (announcement.title.isEmpty()) announcement.title = cleanTopicTitle(topicTitle);
        // 只有同时带「【公告】标题」和「公告编号」的帖子才认作公告，其他帖子（含白名单作者的普通回帖）一律忽略
        announcement.formatValid = titleMarkerSeen
                && announcement.number != null && !announcement.number.isEmpty()
                && !announcement.title.isEmpty() && announcement.number.length() <= 128;
        return announcement;
    }

    private static void applyField(HiwearAnnouncement announcement, String name, String value) {
        String v = value == null ? "" : value.trim();
        switch (name) {
            case "公告类型":
                announcement.ambiguousTier |= announcement.typeSeen;
                announcement.typeSeen = true;
                announcement.type = v;
                break;
            case "发布时间":
                announcement.publishTime = v;
                break;
            case "发布人":
                announcement.author = v;
                break;
            case "适用版本":
                announcement.scope = v;
                break;
            case "公告状态":
                announcement.ambiguousTier |= announcement.statusSeen;
                announcement.statusSeen = true;
                announcement.status = v;
                break;
            case "公告编号":
                announcement.number = v;
                break;
            case "最后更新":
                announcement.updatedAt = v;
                break;
            default:
                break;
        }
    }

    /**
     * 跳过开头混进来的粘贴残留：有人从代码块复制正文时会带上语言标记行（{@code text}）。
     * 只认这几个明确标记，避免吞掉正常内容。
     */
    private static int skipPasteArtifacts(String[] lines) {
        int i = 0;
        while (i < lines.length) {
            String trimmed = lines[i].trim();
            if (trimmed.isEmpty()) {
                i++;
                continue;
            }
            if (trimmed.equalsIgnoreCase("text") || trimmed.equalsIgnoreCase("plaintext")
                    || trimmed.equalsIgnoreCase("plain text")) {
                i++;
                continue;
            }
            break;
        }
        return i;
    }

    private static String normalize(String raw) {
        if (raw == null) return "";
        String text = raw.replace("\r\n", "\n").replace('\r', '\n');
        if (!text.isEmpty() && text.charAt(0) == '\uFEFF') text = text.substring(1);
        return decodeHtmlEntities(text);
    }

    /**
     * 解码论坛原始 BBCode 里常见的 HTML 实体（&amp; 等）。
     * 不处理的话正文会把实体原样显示，链接查询串里的 &amp; 还会导致下载地址错误。
     */
    static String decodeHtmlEntities(String text) {
        if (text == null || text.indexOf('&') < 0) return text;
        StringBuilder out = new StringBuilder(text.length());
        for (int i = 0; i < text.length(); i++) {
            char c = text.charAt(i);
            if (c != '&') {
                out.append(c);
                continue;
            }
            int semi = text.indexOf(';', i + 1);
            if (semi < 0 || semi - i > 10) {
                out.append(c);
                continue;
            }
            String name = text.substring(i + 1, semi);
            String replacement = null;
            String lower = name.toLowerCase(Locale.ROOT);
            if ("amp".equals(lower)) replacement = "&";
            else if ("lt".equals(lower)) replacement = "<";
            else if ("gt".equals(lower)) replacement = ">";
            else if ("quot".equals(lower)) replacement = "\"";
            else if ("apos".equals(lower)) replacement = "'";
            else if ("nbsp".equals(lower)) replacement = " ";
            else if (lower.startsWith("#x")) {
                try {
                    int cp = Integer.parseInt(lower.substring(2), 16);
                    if (cp > 0 && cp <= 0xFFFF) replacement = String.valueOf((char) cp);
                } catch (NumberFormatException ignored) {
                }
            } else if (lower.startsWith("#")) {
                try {
                    int cp = Integer.parseInt(lower.substring(1));
                    if (cp > 0 && cp <= 0xFFFF) replacement = String.valueOf((char) cp);
                } catch (NumberFormatException ignored) {
                }
            }
            if (replacement != null) {
                out.append(replacement);
                i = semi;
            } else {
                out.append(c);
            }
        }
        return out.toString();
    }

    private static String joinBody(List<String> lines) {
        int from = 0;
        int to = lines.size();
        while (from < to && lines.get(from).isEmpty()) from++;
        while (to > from && lines.get(to - 1).isEmpty()) to--;
        StringBuilder sb = new StringBuilder();
        boolean previousBlank = false;
        for (int i = from; i < to; i++) {
            String line = lines.get(i);
            if (line.isEmpty()) {
                if (previousBlank) continue;
                previousBlank = true;
            } else {
                previousBlank = false;
            }
            if (sb.length() > 0) sb.append('\n');
            sb.append(line);
        }
        return sb.toString();
    }

    /** 剥掉 BBCode 标签，换成可读文本。 */
    static String stripBbCode(String text) {
        if (text == null) return "";
        String out = BBCODE_IMG.matcher(text).replaceAll("[图片]");
        out = BBCODE_TAG.matcher(out).replaceAll("");
        return out.replace("[*]", "· ");
    }

    /** 帖子标题常带「Re：」「回复：」前缀，正文里没写标题时退回干净一点的帖子标题。 */
    private static String cleanTopicTitle(String topicTitle) {
        if (topicTitle == null) return "";
        String t = topicTitle.trim();
        t = t.replaceFirst("(?i)^(re|回复)\\s*[:：]\\s*", "");
        return t.trim();
    }
}
