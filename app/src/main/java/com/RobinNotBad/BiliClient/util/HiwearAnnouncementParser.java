package com.RobinNotBad.BiliClient.util;

import com.RobinNotBad.BiliClient.model.HiwearAnnouncement;

import java.util.ArrayList;
import java.util.List;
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

        String normalized = normalize(rawContent);
        String[] lines = normalized.split("\n", -1);
        int start = skipPasteArtifacts(lines);

        List<String> bodyLines = new ArrayList<>();
        boolean titleSeen = false;
        for (int i = start; i < lines.length; i++) {
            String line = stripBbCode(lines[i]).trim();
            if (line.isEmpty()) {
                bodyLines.add("");
                continue;
            }
            if (!titleSeen) {
                Matcher titleMatcher = TITLE_LINE.matcher(line);
                if (titleMatcher.matches()) {
                    announcement.title = titleMatcher.group(1).trim();
                    titleSeen = true;
                    continue;
                }
                titleSeen = true;
            }
            Matcher bracket = BRACKET_FIELD.matcher(line);
            if (bracket.matches()) {
                applyField(announcement, bracket.group(1), bracket.group(2));
                continue;
            }
            Matcher colon = COLON_FIELD.matcher(line);
            if (colon.matches()) {
                applyField(announcement, colon.group(1), colon.group(2));
                continue;
            }
            bodyLines.add(line);
        }

        announcement.body = joinBody(bodyLines);
        if (announcement.title.isEmpty()) announcement.title = cleanTopicTitle(topicTitle);
        return announcement;
    }

    private static void applyField(HiwearAnnouncement announcement, String name, String value) {
        String v = value == null ? "" : value.trim();
        switch (name) {
            case "公告类型":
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
        return text;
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
