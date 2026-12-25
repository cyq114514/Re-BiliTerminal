package com.RobinNotBad.BiliClient.util;

import androidx.annotation.NonNull;

import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

import okhttp3.Cookie;
import okhttp3.CookieJar;
import okhttp3.HttpUrl;

/**
 * HiWear 登录会话 Cookie 仓库（只保存 XenForo 的登录相关 Cookie）。
 *
 * <p>ForumCopilot 的 {@code login} 成功后在响应头里下发 {@code xf_user} / {@code xf_session} 等
 * Set-Cookie，之后的附件下载（{@code /attachments/{id}/}）靠这些 Cookie 识别登录态。
 * 这里做成 OkHttp 的 {@link CookieJar}，公告接口与附件下载共用同一份会话，
 * 并把 Cookie 持久化到 SharedPreferences，重启应用后仍然有效。
 *
 * <p>只保留下发名以 {@code xf_} 开头或 {@code tfa_trust} 的 Cookie：
 * 站点 CDN 的追踪 Cookie（{@code acw_tc}、{@code cdn_sec_tc} 等）游客请求也会下发，
 * 若一并存入会把「未登录」误判成「已登录」。
 */
public final class HiwearCookieJar implements CookieJar {
    /** 持久化键：JSON 数组，每个元素是一条 Cookie。 */
    public static final String KEY_COOKIES = "hiwear_login_cookies";

    private static final HiwearCookieJar INSTANCE = new HiwearCookieJar();

    /** SharedPreferences 尚未初始化时（异常启动顺序 / 单测）的兜底内存存储。 */
    private String memoryRaw = "";

    private HiwearCookieJar() {
    }

    public static HiwearCookieJar get() {
        return INSTANCE;
    }

    @Override
    public synchronized void saveFromResponse(@NonNull HttpUrl url, @NonNull List<Cookie> cookies) {
        if (url == null || cookies == null || cookies.isEmpty()) return;
        // 下载器会访问站外直链/网盘：绝不能让第三方响应覆盖或注入 HiWear 会话 Cookie
        if (!isHiwearHost(url.host())) return;
        List<Cookie> stored = load();
        long now = System.currentTimeMillis();
        boolean changed = false;
        for (Cookie incoming : cookies) {
            if (incoming == null || !isAuthCookieName(incoming.name())) continue;
            if (!isHiwearHost(stripLeadingDot(incoming.domain()))) continue;
            // 同 name + domain + path 的 Cookie 由新值替换（同一站点同一路径只有一份会话）
            for (int i = stored.size() - 1; i >= 0; i--) {
                Cookie old = stored.get(i);
                if (old.name().equalsIgnoreCase(incoming.name())
                        && old.domain().equalsIgnoreCase(incoming.domain())
                        && old.path().equals(incoming.path())) {
                    stored.remove(i);
                    changed = true;
                }
            }
            if (incoming.expiresAt() > now) {
                stored.add(incoming);
                changed = true;
            }
        }
        if (changed) persist(stored);
    }

    @NonNull
    @Override
    public synchronized List<Cookie> loadForRequest(@NonNull HttpUrl url) {
        long now = System.currentTimeMillis();
        List<Cookie> stored = load();
        List<Cookie> alive = new ArrayList<>();
        boolean pruned = false;
        for (Cookie cookie : stored) {
            if (cookie.expiresAt() > now) alive.add(cookie);
            else pruned = true;
        }
        if (pruned) persist(alive);
        List<Cookie> matched = new ArrayList<>();
        for (Cookie cookie : alive) {
            if (cookie.matches(url)) matched.add(cookie);
        }
        return matched;
    }

    /**
     * 是否持有有效的 HiWear 登录会话 Cookie。
     *
     * <p>游客响应也可能下发 {@code xf_session}/{@code xf_csrf}，只有 {@code xf_user}
     * 才代表已登录账号，不能用「有任意 xf_ Cookie」来判断。
     */
    public synchronized boolean hasCookies() {
        long now = System.currentTimeMillis();
        for (Cookie cookie : load()) {
            if (cookie.expiresAt() > now && isLoginCookieName(cookie.name())) return true;
        }
        return false;
    }

    /** 真正代表账号已登录的 Cookie 名（仅 xf_user）。 */
    static boolean isLoginCookieName(String name) {
        return name != null && "xf_user".equalsIgnoreCase(name.trim());
    }

    /** Cookie 域必须是 hiwear.net 本身或其子域。 */
    static boolean isHiwearHost(String host) {
        if (host == null) return false;
        String lower = host.toLowerCase(Locale.ROOT);
        return lower.equals("hiwear.net") || lower.endsWith(".hiwear.net");
    }

    private static String stripLeadingDot(String domain) {
        if (domain == null) return "";
        return domain.startsWith(".") ? domain.substring(1) : domain;
    }

    /** 清空本地会话 Cookie（退出登录）。 */
    public synchronized void clear() {
        persist(new ArrayList<>());
    }

    /** 仅 XenForo 登录相关 Cookie 需要持久化，CDN 的游客 Cookie 一律丢弃。 */
    static boolean isAuthCookieName(String name) {
        if (name == null) return false;
        String lower = name.toLowerCase(Locale.ROOT);
        return lower.startsWith("xf_") || lower.equals("tfa_trust");
    }

    /** 序列化为 JSON 字符串（便于单测与持久化）。 */
    static String encodeCookies(List<Cookie> cookies) {
        JSONArray array = new JSONArray();
        if (cookies != null) {
            for (Cookie cookie : cookies) {
                if (cookie == null) continue;
                try {
                    JSONObject item = new JSONObject();
                    item.put("name", cookie.name());
                    item.put("value", cookie.value());
                    item.put("domain", cookie.domain());
                    item.put("path", cookie.path());
                    item.put("expiresAt", cookie.expiresAt());
                    item.put("hostOnly", cookie.hostOnly());
                    item.put("secure", cookie.secure());
                    item.put("httpOnly", cookie.httpOnly());
                    array.put(item);
                } catch (JSONException ignored) {
                }
            }
        }
        return array.toString();
    }

    /** 从 JSON 恢复 Cookie；坏数据跳过，不抛异常。 */
    static List<Cookie> decodeCookies(String raw) {
        List<Cookie> result = new ArrayList<>();
        if (raw == null || raw.isEmpty()) return result;
        try {
            JSONArray array = new JSONArray(raw);
            for (int i = 0; i < array.length(); i++) {
                JSONObject item = array.optJSONObject(i);
                if (item == null) continue;
                try {
                    String name = item.optString("name", "");
                    String domain = item.optString("domain", "");
                    if (name.isEmpty() || domain.isEmpty()) continue;
                    Cookie.Builder builder = new Cookie.Builder()
                            .name(name)
                            .value(item.optString("value", ""))
                            .path(item.optString("path", "/"))
                            .expiresAt(item.optLong("expiresAt", 0L));
                    if (item.optBoolean("hostOnly", true)) builder.hostOnlyDomain(domain);
                    else builder.domain(domain);
                    if (item.optBoolean("secure", false)) builder.secure();
                    if (item.optBoolean("httpOnly", false)) builder.httpOnly();
                    result.add(builder.build());
                } catch (Exception ignored) {
                }
            }
        } catch (Exception ignored) {
        }
        return result;
    }

    private List<Cookie> load() {
        String raw = SharedPreferencesUtil.sharedPreferences != null
                ? SharedPreferencesUtil.getString(KEY_COOKIES, "")
                : memoryRaw;
        return decodeCookies(raw);
    }

    private void persist(List<Cookie> cookies) {
        String raw = encodeCookies(cookies);
        if (SharedPreferencesUtil.sharedPreferences != null) {
            SharedPreferencesUtil.putString(KEY_COOKIES, raw);
        } else {
            memoryRaw = raw;
        }
    }
}
