package com.RobinNotBad.BiliClient.util;

import java.net.URLDecoder;
import java.util.Arrays;
import java.util.Comparator;
import java.util.HashSet;
import java.util.Locale;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * 日志/HTTP 脱敏的唯一真相。
 *
 * <p>移植参考：BiliTerminal-RE（GPL-3.0）的 {@code util/LogSanitizer.kt} 与
 * {@code util/NetWorkUtil.java} 的敏感参数清单；本项目因无 Kotlin，用 Java 重写并保持同一语义。
 *
 * <p>为什么要在入缓冲/落盘/导出/上报之前统一脱敏：内存日志环、{@code app-log.txt}、
 * 诊断导出与崩溃报告都可能被用户主动分享出去，而其中可能夹着可直接冒用身份的凭证
 * （SESSDATA / bili_jct / access_key / Authorization ...）。事后补救等于凭证已经进过内存快照。
 *
 * <p>本类**不依赖任何 android.* 类**，可在纯 JVM 单测里运行（见 LogSanitizerTest）。
 */
public final class LogSanitizer {

    /** 敏感值占位符（与 NetWorkUtil 旧 maskSensitiveData 约定一致）。 */
    public static final String MASK_SENSITIVE = "***";

    /** 噪音值占位符（WBI 指纹等无排障价值又极长的参数）。 */
    public static final String MASK_NOISE = "…";

    /** 查询串 / 表单 / Cookie / JSON 里必须打码的键（统一小写匹配）。 */
    public static final String[] SENSITIVE_QUERY_KEYS = {
            "access_key", "access_token", "refresh_token", "oauth_token", "auth_code", "auth_key",
            "appkey", "csrf", "bili_jct", "refresh_csrf", "sessdata", "dedeuserid",
            "bili_ticket", "buvid3", "buvid4", "b_nut",
            "token", "sign", "signature", "sig", "upsig", "uparams", "w_rid", "wbi_sign",
            "password", "passwd", "pwd", "username", "tel", "phone", "mobile", "email",
            "cookie", "set-cookie", "authorization", "proxy-authorization", "x-csrf-token"
    };

    /** 响应头/请求头里整行都要隐藏值的头名。 */
    public static final String[] SENSITIVE_HEADER_NAMES = {
            "Cookie", "Set-Cookie", "Authorization", "Proxy-Authorization", "X-Csrf-Token"
    };

    /** 查询串里的噪音参数：值替换为 {@link #MASK_NOISE}，但保留键名。 */
    public static final String[] NOISE_QUERY_KEYS = {
            "dm_img_list", "dm_img_inter", "dm_img_str", "dm_cover_img_str"
    };

    /** URL 进追踪行的最大长度，兜住未知超长参数。 */
    public static final int MAX_URL_CHARS = 600;

    private static final Set<String> SENSITIVE_LOWER;
    private static final Set<String> NOISE_LOWER;

    private static final Pattern KV_PATTERN;
    private static final Pattern ENCODED_KV_PATTERN;
    private static final Pattern JSON_PATTERN;
    private static final Pattern HEADER_PATTERN;
    private static final Pattern BEARER_PATTERN;
    private static final Pattern PHONE_PATTERN;
    private static final Pattern USERINFO_PATTERN;

    static {
        SENSITIVE_LOWER = new HashSet<>();
        for (String key : SENSITIVE_QUERY_KEYS) SENSITIVE_LOWER.add(key.toLowerCase(Locale.ROOT));
        NOISE_LOWER = new HashSet<>();
        for (String key : NOISE_QUERY_KEYS) NOISE_LOWER.add(key.toLowerCase(Locale.ROOT));

        // 长键名先匹配，避免 refresh_token 被 token 抢先截断
        String[] all = new String[SENSITIVE_QUERY_KEYS.length + NOISE_QUERY_KEYS.length];
        System.arraycopy(SENSITIVE_QUERY_KEYS, 0, all, 0, SENSITIVE_QUERY_KEYS.length);
        System.arraycopy(NOISE_QUERY_KEYS, 0, all, SENSITIVE_QUERY_KEYS.length, NOISE_QUERY_KEYS.length);
        Arrays.sort(all, new Comparator<String>() {
            @Override
            public int compare(String a, String b) {
                return b.length() - a.length();
            }
        });
        StringBuilder keys = new StringBuilder();
        for (int i = 0; i < all.length; i++) {
            if (i > 0) keys.append('|');
            keys.append(Pattern.quote(all[i]));
        }
        String alternation = keys.toString();

        // 只用编号捕获组：命名捕获组与 Matcher.group(String) 在 Android 上要 API 26+，minSdk 19 不能用
        KV_PATTERN = Pattern.compile(
                "(?i)(?<![A-Za-z0-9_])(" + alternation + ")=(\"(?:[^\"\\\\]|\\\\.)*\"|[^&;,\\s}]*)");
        ENCODED_KV_PATTERN = Pattern.compile(
                "(?i)(?<![A-Za-z0-9_])(" + alternation + ")%3D([^&;\\s]*)");
        JSON_PATTERN = Pattern.compile(
                "\"(" + alternation + ")\"\\s*:\\s*(\"(?:[^\"\\\\]|\\\\.)*\"|[^,}\\s]+)",
                Pattern.CASE_INSENSITIVE);
        HEADER_PATTERN = Pattern.compile(
                "(?im)(^|[\\s,;{\\[])(Cookie|Set-Cookie|Authorization|Proxy-Authorization|X-Csrf-Token)(\\s*):[^\\r\\n]*");
        BEARER_PATTERN = Pattern.compile(
                "(?i)\\b(Bearer|Basic)\\s+[A-Za-z0-9._~+/=-]{8,}");
        PHONE_PATTERN = Pattern.compile("(?<!\\d)1[3-9]\\d{9}(?!\\d)");
        USERINFO_PATTERN = Pattern.compile("^([a-zA-Z][a-zA-Z0-9+.-]*://)([^/@]+@)");
    }

    private LogSanitizer() {
    }

    /** 任意文本脱敏：敏感键打码为 {@code ***}，噪音键打码为 {@code …}，键名保留。 */
    public static String sanitize(String text) {
        if (text == null) return "";
        if (text.length() < 4) return text;
        String lower = text.toLowerCase(Locale.ROOT);
        String out = text;
        if (containsAnyKey(lower)) {
            out = maskKeyedForms(out);
        }
        if (lower.contains("cookie") || lower.contains("authorization") || lower.contains("bearer")
                || lower.contains("basic") || lower.contains("x-csrf-token")) {
            out = maskHeadersAndTokens(out);
        }
        // 裸 11 位手机号（可能被用户填进反馈文本又带进日志）
        if (out.length() >= 11 && out.indexOf('1') >= 0) {
            out = maskPhones(out);
        }
        return out;
    }

    /**
     * 仅对 URL 做脱敏（保留 host/path，query 按清单打码，去掉 userinfo，限制长度）。
     * 不抛异常：URL 畸形时尽量返回可读片段。
     */
    public static String maskUrl(String url) {
        if (url == null) return "";
        String out = url;
        try {
            Matcher userinfo = USERINFO_PATTERN.matcher(out);
            if (userinfo.find()) {
                out = userinfo.replaceFirst("$1" + Matcher.quoteReplacement(MASK_SENSITIVE + "@"));
            }
            int hash = out.indexOf('#');
            String fragment = "";
            if (hash >= 0) {
                fragment = out.substring(hash);
                out = out.substring(0, hash);
            }
            int query = out.indexOf('?');
            if (query >= 0) {
                String base = out.substring(0, query);
                String queryString = out.substring(query + 1);
                StringBuilder rebuilt = new StringBuilder(queryString.length() + 16);
                int start = 0;
                while (start <= queryString.length()) {
                    int amp = queryString.indexOf('&', start);
                    int end = amp < 0 ? queryString.length() : amp;
                    String pair = queryString.substring(start, end);
                    if (rebuilt.length() > 0) rebuilt.append('&');
                    rebuilt.append(maskQueryPair(pair));
                    if (amp < 0) break;
                    start = amp + 1;
                }
                out = base + '?' + rebuilt;
            }
            out = sanitize(out) + sanitize(fragment);
        } catch (Throwable ignored) {
            // 脱敏绝不能因为畸形 URL 失败；退回整串 sanitize
            out = sanitize(url);
        }
        if (out.length() > MAX_URL_CHARS) {
            out = out.substring(0, MAX_URL_CHARS) + "…";
        }
        return out;
    }

    /** 判断头名是否属于必须整行隐藏值的敏感头。 */
    public static boolean isSensitiveHeaderName(String name) {
        if (name == null) return false;
        for (String header : SENSITIVE_HEADER_NAMES) {
            if (header.equalsIgnoreCase(name)) return true;
        }
        return false;
    }

    private static String maskQueryPair(String pair) {
        int eq = pair.indexOf('=');
        if (eq < 0) return pair;
        String rawKey = pair.substring(0, eq);
        String key = decodeKey(rawKey).toLowerCase(Locale.ROOT);
        if (SENSITIVE_LOWER.contains(key)) return rawKey + "=" + MASK_SENSITIVE;
        if (NOISE_LOWER.contains(key)) return rawKey + "=" + MASK_NOISE;
        return pair;
    }

    private static String decodeKey(String rawKey) {
        try {
            return URLDecoder.decode(rawKey, "UTF-8");
        } catch (Throwable ignored) {
            return rawKey;
        }
    }

    private static boolean containsAnyKey(String lowerText) {
        for (String key : SENSITIVE_QUERY_KEYS) {
            if (lowerText.contains(key)) return true;
        }
        for (String key : NOISE_QUERY_KEYS) {
            if (lowerText.contains(key)) return true;
        }
        return false;
    }

    private static String maskKeyedForms(String text) {
        String out = rewriteJson(text);
        out = rewriteKv(out, KV_PATTERN, "=");
        out = rewriteKv(out, ENCODED_KV_PATTERN, "%3D");
        return out;
    }

    private static String rewriteKv(String text, Pattern pattern, String separator) {
        Matcher matcher = pattern.matcher(text);
        if (!matcher.find()) return text;
        StringBuilder sb = new StringBuilder(text.length() + 16);
        int last = 0;
        do {
            sb.append(text, last, matcher.start());
            String key = matcher.group(1);
            sb.append(key).append(separator).append(maskFor(key));
            last = matcher.end();
        } while (matcher.find());
        sb.append(text, last, text.length());
        return sb.toString();
    }

    private static String rewriteJson(String text) {
        Matcher matcher = JSON_PATTERN.matcher(text);
        if (!matcher.find()) return text;
        StringBuilder sb = new StringBuilder(text.length() + 16);
        int last = 0;
        do {
            sb.append(text, last, matcher.start());
            String key = matcher.group(1);
            sb.append('"').append(key).append("\":\"").append(maskFor(key)).append('"');
            last = matcher.end();
        } while (matcher.find());
        sb.append(text, last, text.length());
        return sb.toString();
    }

    private static String maskHeadersAndTokens(String text) {
        Matcher headers = HEADER_PATTERN.matcher(text);
        if (headers.find()) {
            StringBuilder sb = new StringBuilder(text.length() + 16);
            int last = 0;
            do {
                sb.append(text, last, headers.start());
                sb.append(headers.group(1)).append(headers.group(2)).append(headers.group(3))
                        .append(": ").append(MASK_SENSITIVE);
                last = headers.end();
            } while (headers.find());
            sb.append(text, last, text.length());
            text = sb.toString();
        }
        Matcher bearer = BEARER_PATTERN.matcher(text);
        if (bearer.find()) {
            StringBuilder sb = new StringBuilder(text.length());
            int last = 0;
            do {
                sb.append(text, last, bearer.start());
                sb.append(bearer.group(1)).append(' ').append(MASK_SENSITIVE);
                last = bearer.end();
            } while (bearer.find());
            sb.append(text, last, text.length());
            text = sb.toString();
        }
        return text;
    }

    private static String maskPhones(String text) {
        Matcher matcher = PHONE_PATTERN.matcher(text);
        if (!matcher.find()) return text;
        StringBuilder sb = new StringBuilder(text.length());
        int last = 0;
        do {
            sb.append(text, last, matcher.start());
            sb.append(MASK_SENSITIVE);
            last = matcher.end();
        } while (matcher.find());
        sb.append(text, last, text.length());
        return sb.toString();
    }

    private static String maskFor(String key) {
        return SENSITIVE_LOWER.contains(key.toLowerCase(Locale.ROOT)) ? MASK_SENSITIVE : MASK_NOISE;
    }
}