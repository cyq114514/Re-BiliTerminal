package com.RobinNotBad.BiliClient.util;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import okhttp3.Cookie;
import okhttp3.HttpUrl;

/** Cookie、CSRF 与刷新令牌属于同一个服务端会话。不要输出其值。 */
public final class WebSession {
    public static final String PASSPORT_HOST = "passport.bilibili.com";
    public final long generation;
    public final long mid;
    public final String cookies;
    public final String token;
    public final String csrf;

    public WebSession(long generation, long mid, String cookies, String token) {
        this.generation = generation;
        this.mid = mid;
        this.cookies = cookies;
        this.token = normalizeToken(token);
        csrf = value(cookieFields(cookies), "bili_jct");
    }

    public boolean matches(WebSession other) {
        return generation == other.generation && mid == other.mid && token.equals(other.token)
                && csrf.equals(other.csrf) && sessionId().equals(other.sessionId());
    }

    private String sessionId() {
        return value(cookieFields(cookies), "SESSDATA");
    }

    public static String normalizeToken(String token) {
        if (token == null) return "";
        String cleaned = token.trim();
        return "null".equalsIgnoreCase(cleaned) ? "" : cleaned;
    }

    private static Map<String, String> cookieFields(String cookies) {
        Map<String, String> values = new LinkedHashMap<>();
        for (String field : cookies.split(";")) {
            int eq = field.indexOf('=');
            if (eq > 0) values.put(field.substring(0, eq).trim(), field.substring(eq + 1).trim());
        }
        return values;
    }

    private static String value(Map<String, String> values, String name) {
        String found = values.get(name);
        return found == null ? "" : found;
    }

    private static String join(Map<String, String> values) {
        StringBuilder text = new StringBuilder();
        for (Map.Entry<String, String> entry : values.entrySet()) {
            if (text.length() != 0) text.append("; ");
            text.append(entry.getKey()).append('=').append(entry.getValue());
        }
        return text.toString();
    }

    /** 只从匹配的 HTTPS Passport 响应提取本次签发的登录凭据。 */
    public static WebSession readIssued(HttpUrl url, List<String> headers, String token,
                                        long expectedMid) {
        String freshToken = normalizeToken(token);
        if (!url.isHttps() || !PASSPORT_HOST.equals(url.host())
                || freshToken.isEmpty()) return null;
        Map<String, String> issued = new LinkedHashMap<>();
        for (String header : headers) {
            Cookie c = Cookie.parse(url, header);
            if (c == null) continue;
            switch (c.name()) {
                case "SESSDATA":
                case "bili_jct":
                case "DedeUserID":
                case "DedeUserID__ckMd5":
                case "sid":
                    issued.put(c.name(), c.expiresAt() > System.currentTimeMillis() ? c.value() : "");
                    break;
                default:
                    break;
            }
        }
        long mid = expectedMid;
        String uid = issued.get("DedeUserID");
        if (uid != null) {
            try {
                mid = Long.parseLong(uid);
            } catch (NumberFormatException e) {
                return null;
            }
        }
        if (mid <= 0 || (expectedMid > 0 && expectedMid != mid)
                || value(issued, "SESSDATA").isEmpty()
                || value(issued, "bili_jct").isEmpty()) return null;
        issued.put("DedeUserID", String.valueOf(mid));
        return new WebSession(0, mid, join(issued), freshToken);
    }

    /** 允许保留当前账号的非认证 Cookie 与未轮换的可选字段，不混用 SESSDATA/CSRF/令牌。 */
    public WebSession mergeInto(String sameAccountCookies) {
        Map<String, String> merged = cookieFields(sameAccountCookies);
        merged.putAll(cookieFields(cookies));
        return new WebSession(generation, mid, join(merged), token);
    }
}
