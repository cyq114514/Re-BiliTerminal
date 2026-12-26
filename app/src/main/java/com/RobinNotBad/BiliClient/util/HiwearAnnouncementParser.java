package com.RobinNotBad.BiliClient.util;

import com.RobinNotBad.BiliClient.model.HiwearAnnouncement;

import java.io.UnsupportedEncodingException;
import java.net.URLDecoder;
import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;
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

    /**
     * 按出现顺序匹配链接：BBCode 的 [URL]https://...[/URL]、[URL=https://...]文字[/URL]，
     * 或正文里直接写的裸 http(s) 地址。
     */
    private static final Pattern ANY_URL = Pattern.compile(
            "(?i)\\[url(?:=([^\\]]+))?\\](.*?)\\[/url\\]|https?://[^\\s\\[\\]<>\"']+");
    /** 常见可下载文件后缀。 */
    private static final Pattern FILE_EXT = Pattern.compile(
            "(?i).*\\.(apk|apks|xapk|zip|7z|rar|tar|gz|pdf|txt|md|epub|doc|docx|xls|xlsx|ppt|pptx|"
                    + "jpg|jpeg|png|gif|webp|bmp|mp3|wav|flac|mp4|mkv|webm)$");
    /** 常见网盘/发布页域名：链接本身没有文件后缀，按下载链接处理。 */
    private static final String[] DOWNLOAD_HOSTS = {
            "pan.baidu.com", "lanzou", "123pan.com", "cloud.189.cn", "aliyundrive.com", "alipan.com",
            "drive.google.com", "mega.nz", "objects.githubusercontent.com", "github.com", "gitee.com",
            "bbs.hiwear.net"
    };
    private static final int MAX_LINKS = 8;

    public static HiwearAnnouncement parse(long topicId, String topicTitle, String rawContent, long timestamp) {
        HiwearAnnouncement announcement = new HiwearAnnouncement();
        announcement.topicId = topicId;
        announcement.timestamp = timestamp;

        String normalized = normalize(rawContent);
        String[] lines = normalized.split("\n", -1);
        int start = skipPasteArtifacts(lines);

        List<String> bodyLines = new ArrayList<>();
        boolean titleSeen = false;
        boolean titleMarkerSeen = false;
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
        appendLinkAttachments(announcement, rawContent);
        if (announcement.title.isEmpty()) announcement.title = cleanTopicTitle(topicTitle);
        // 只有同时带「【公告】标题」和「公告编号」的帖子才认作公告，其他帖子（含白名单作者的普通回帖）一律忽略
        announcement.formatValid = titleMarkerSeen
                && announcement.number != null && !announcement.number.isEmpty();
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

    /**
     * 把正文里提取出的链接作为附件追加到公告上（仅保留可下载的文件链接与网盘分享链接），
     * 与已有的 HiWear 楼层附件按下载地址去重。
     */
    static void appendLinkAttachments(HiwearAnnouncement announcement, String rawContent) {
        if (announcement == null || rawContent == null || rawContent.isEmpty()) return;
        Set<String> existing = new LinkedHashSet<>();
        for (HiwearAnnouncement.Attachment attachment : announcement.attachments) {
            if (attachment == null) continue;
            String key = attachment.downloadUrl();
            if (!key.isEmpty()) existing.add(key);
        }
        for (String url : extractUrls(rawContent)) {
            if (existing.contains(url)) continue;
            if (!looksDownloadable(url)) continue;
            HiwearAnnouncement.Attachment attachment = new HiwearAnnouncement.Attachment();
            attachment.isLink = true;
            attachment.url = url;
            attachment.name = linkFileName(url);
            attachment.isImage = hasImageExtension(url);
            announcement.attachments.add(attachment);
            existing.add(url);
            if (announcement.attachments.size() >= MAX_LINKS) break;
        }
    }

    /** 从 BBCode 与裸文本里按出现顺序提取 http(s) 链接（去重、去掉尾部标点）。 */
    static List<String> extractUrls(String rawContent) {
        List<String> result = new ArrayList<>();
        if (rawContent == null) return result;
        Matcher matcher = ANY_URL.matcher(decodeHtmlEntities(rawContent));
        while (matcher.find()) {
            String url = matcher.group();
            if (matcher.group(1) != null || matcher.group(2) != null) {
                String attr = matcher.group(1);
                if (attr != null && !attr.trim().isEmpty()) {
                    url = unbracketAttr(attr);
                } else {
                    url = matcher.group(2);
                }
            }
            addCleanUrl(result, url);
        }
        return result;
    }

    /** [URL="https://..."] 的距离值可能带一层引号，去掉后再校验协议。 */
    private static String unbracketAttr(String attr) {
        String value = attr == null ? "" : attr.trim();
        if (value.length() >= 2) {
            char first = value.charAt(0);
            char last = value.charAt(value.length() - 1);
            if ((first == '"' && last == '"') || (first == '\'' && last == '\'')) {
                value = value.substring(1, value.length() - 1).trim();
            }
        }
        return value;
    }

    private static void addCleanUrl(List<String> result, String candidate) {
        if (candidate == null) return;
        String url = candidate.trim();
        while (url.endsWith(".") || url.endsWith(",") || url.endsWith(";") || url.endsWith("!")
                || url.endsWith("?") || url.endsWith(":")
                || url.endsWith("。") || url.endsWith("，") || url.endsWith("）") || url.endsWith("】")) {
            url = url.substring(0, url.length() - 1);
        }
        //成对括号是 URL 的一部分（如 wiki 链接），只有多出来的右括号才当句子标点裁掉
        while (url.endsWith(")") && countChar(url, ')') > countChar(url, '(')) {
            url = url.substring(0, url.length() - 1);
        }
        if (!url.startsWith("http://") && !url.startsWith("https://")) return;
        if (!result.contains(url)) result.add(url);
    }

    private static int countChar(String text, char target) {
        int count = 0;
        for (int i = 0; i < text.length(); i++) if (text.charAt(i) == target) count++;
        return count;
    }

    /** 是否像可下载链接：常见文件后缀，或命中附件/网盘/代码托管站点。 */
    static boolean looksDownloadable(String url) {
        if (url == null || url.isEmpty()) return false;
        String lower = url.trim().toLowerCase(Locale.ROOT);
        if (!lower.startsWith("http://") && !lower.startsWith("https://")) return false;
        String path = stripQuery(lower);
        if (FILE_EXT.matcher(path).matches()) return true;
        String host = hostOf(lower);
        if (host.isEmpty()) return false;
        for (String allowed : DOWNLOAD_HOSTS) {
            if (!hostMatches(host, allowed)) continue;
            if (allowed.equals("bbs.hiwear.net")) return lower.contains("/attachments/");
            if (allowed.equals("github.com") || allowed.equals("gitee.com")) {
                return lower.contains("/releases/") || FILE_EXT.matcher(path).matches();
            }
            return true;
        }
        return false;
    }

    /**
     * 域名匹配只认精确域名或子域，绝不用 contains 做子串匹配：
     * 否则 github.com.evil.com 之类会被误判成可下载源。
     */
    private static boolean hostMatches(String host, String allowed) {
        if (allowed.equals("lanzou")) {
            //蓝奏云各镜像域：lanzoux.com / lanzoui.com / lanzouw.com ... 只有一级域名
            return host.startsWith("lanzou") && host.endsWith(".com")
                    && host.indexOf('.') == host.length() - 4;
        }
        return host.equals(allowed) || host.endsWith("." + allowed);
    }

    private static boolean hasImageExtension(String url) {
        String path = stripQuery(url.toLowerCase(Locale.ROOT));
        return path.endsWith(".jpg") || path.endsWith(".jpeg") || path.endsWith(".png")
                || path.endsWith(".gif") || path.endsWith(".webp") || path.endsWith(".bmp");
    }

    private static String linkFileName(String url) {
        String path = stripQuery(url);
        int slash = path.lastIndexOf('/');
        String tail = slash >= 0 ? path.substring(slash + 1) : path;
        try {
            tail = URLDecoder.decode(tail, "UTF-8");
        } catch (UnsupportedEncodingException | IllegalArgumentException ignored) {
        }
        if (!tail.isEmpty()) return tail;
        String host = hostOf(url);
        return host.isEmpty() ? url : host + " 链接";
    }

    private static String stripQuery(String url) {
        int cut = url.length();
        int q = url.indexOf('?');
        if (q >= 0) cut = Math.min(cut, q);
        int hash = url.indexOf('#');
        if (hash >= 0) cut = Math.min(cut, hash);
        return url.substring(0, cut);
    }

    /** 取 URL 的纯主机名（小写、去端口）；带 userinfo 或非法字符的链接视为不可信，返回空串。 */
    static String hostOf(String url) {
        if (url == null) return "";
        int scheme = url.indexOf("://");
        String rest = scheme >= 0 ? url.substring(scheme + 3) : url;
        int slash = rest.indexOf('/');
        if (slash >= 0) rest = rest.substring(0, slash);
        int question = rest.indexOf('?');
        if (question >= 0) rest = rest.substring(0, question);
        int hash = rest.indexOf('#');
        if (hash >= 0) rest = rest.substring(0, hash);
        if (rest.indexOf('@') >= 0) return "";
        if (rest.startsWith("[")) {
            int close = rest.indexOf(']');
            if (close <= 1) return "";
            rest = rest.substring(1, close);
        } else {
            int colon = rest.lastIndexOf(':');
            if (colon >= 0) rest = rest.substring(0, colon);
        }
        String host = rest.toLowerCase(Locale.ROOT);
        if (host.isEmpty() || !host.matches("[a-z0-9.-]+")) return "";
        return host;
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
