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
 * 这里做成 OkHttp 的 {@link CookieJar}，公告接口与附件下载共用同一份会话。
 *
 * <p>隐私与安全边界（吸收自上游实现）：
 * <ul>
 *   <li>Cookie 持久化到 {@code no_backup/hiwear/session-v1}（见 {@link HiwearPrivateStore}），
 *       不写 SharedPreferences、不参与系统备份与设置导出；旧版本留在 SharedPreferences 的
 *       {@link #KEY_COOKIES} 会在首次读取时迁移并删除。</li>
 *   <li>只认 {@code https://bbs.hiwear.net:443} 同源请求：站外下载链接、网盘、GitHub
 *       永远拿不到 HiWear 会话；响应只接受这一来源，防止第三方注入 / 覆盖 Cookie。</li>
 *   <li>Cookie 只保留 XenForo 登录相关名称（{@code xf_user}/{@code xf_session}/{@code xf_csrf}/
 *       {@code tfa_trust}/{@code xf_tfa_trust}），单条不超过 4096 字符、总数不超过 16 条；
 *       站点 CDN 的追踪 Cookie（{@code acw_tc}、{@code cdn_sec_tc} 等）一律丢弃，
 *       避免把「未登录」误判成「已登录」。</li>
 * </ul>
 */
public final class HiwearCookieJar implements CookieJar {
    /** 旧版 SharedPreferences 持久化键：只在升级迁移时读取一次。 */
    public static final String KEY_COOKIES = "hiwear_login_cookies";
    /** no_backup 目录下的会话文件名（与上游目录布局一致）。 */
    static final String FILE_NAME = "session-v1";

    private static final String HOST = "bbs.hiwear.net";
    private static final int MAX_COOKIES = 16;
    private static final int MAX_COOKIE_CHARS = 4096;

    private static final HiwearCookieJar INSTANCE = new HiwearCookieJar();

    /** 内存缓存：SharedPreferences 未初始化或文件不可写时的兜底也靠它。 */
    private String rawCache;

    private HiwearCookieJar() {
    }

    public static HiwearCookieJar get() {
        return INSTANCE;
    }

    @Override
    public synchronized void saveFromResponse(@NonNull HttpUrl url, @NonNull List<Cookie> cookies) {
        if (url == null || cookies == null || cookies.isEmpty()) return;
        // 只接受 bbs.hiwear.net 同源响应：站外下载源 / 网盘返回的 Cookie 一律忽略
        if (!isOrigin(url)) return;
        List<Cookie> stored = load();
        long now = System.currentTimeMillis();
        boolean changed = false;
        for (Cookie incoming : cookies) {
            if (incoming == null || !isAuthCookieName(incoming.name())) continue;
            if (!allowedDomain(incoming)) continue;
            boolean oversize = incoming.toString().length() > MAX_COOKIE_CHARS;
            // 同 name + domain + path 的 Cookie 由新值替换（同一站点同一路径只有一份会话）；
            // 服务端用空值/Max-Age=0 删除 Cookie 时也要先移除旧值。
            for (int i = stored.size() - 1; i >= 0; i--) {
                Cookie old = stored.get(i);
                if (old.name().equalsIgnoreCase(incoming.name())
                        && old.domain().equalsIgnoreCase(incoming.domain())
                        && old.path().equals(incoming.path())) {
                    stored.remove(i);
                    changed = true;
                }
            }
            if (!incoming.value().isEmpty() && !oversize
                    && incoming.expiresAt() > now && stored.size() < MAX_COOKIES) {
                stored.add(incoming);
                changed = true;
            }
        }
        if (changed) persist(stored);
    }

    @NonNull
    @Override
    public synchronized List<Cookie> loadForRequest(@NonNull HttpUrl url) {
        if (!isOrigin(url)) return new ArrayList<>();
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

    /** 仅接受 https://bbs.hiwear.net:443 且不带 userinfo 的同源地址。 */
    static boolean isOrigin(HttpUrl url) {
        return url != null && url.isHttps() && url.port() == 443 && HOST.equals(url.host())
                && url.username().isEmpty() && url.password().isEmpty();
    }

    /** Cookie 域只能落在 bbs.hiwear.net（host-only）或 hiwear.net 父域上。 */
    private static boolean allowedDomain(Cookie cookie) {
        if (cookie == null) return false;
        String domain = stripLeadingDot(cookie.domain()).toLowerCase(Locale.ROOT);
        if (cookie.hostOnly()) return HOST.equals(domain);
        return HOST.equals(domain) || "hiwear.net".equals(domain);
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
        return lower.equals("xf_user") || lower.equals("xf_session") || lower.equals("xf_csrf")
                || lower.equals("tfa_trust") || lower.equals("xf_tfa_trust");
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
                    if (name.isEmpty() || domain.isEmpty() || !isAuthCookieName(name)) continue;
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

    /** 仅测试用：丢弃内存缓存，模拟重启后从 no_backup 文件重新读取。 */
    synchronized void resetCacheForTests() {
        rawCache = null;
    }

    private List<Cookie> load() {
        return decodeCookies(loadRaw());
    }

    /** 读取会话原文；首次读取时把旧版 SharedPreferences 里的 Cookie 迁移到 no_backup 文件。 */
    private String loadRaw() {
        if (rawCache != null) return rawCache;
        String raw = "";
        boolean canStore = HiwearPrivateStore.privateDir(null) != null;
        if (canStore) raw = HiwearPrivateStore.read(null, FILE_NAME);
        boolean noCookies = raw.isEmpty() || "[]".equals(raw.trim());
        if (noCookies && SharedPreferencesUtil.sharedPreferences != null) {
            String legacy = SharedPreferencesUtil.getString(KEY_COOKIES, "");
            if (legacy != null && !legacy.isEmpty()) {
                raw = legacy;
                if (canStore && HiwearPrivateStore.write(null, FILE_NAME, legacy)) {
                    // 迁移成功后才清掉旧 SharedPreferences 键，避免旧安装丢失登录态
                    SharedPreferencesUtil.removeValue(KEY_COOKIES);
                }
            }
        }
        rawCache = raw;
        return rawCache;
    }

    private void persist(List<Cookie> cookies) {
        String raw = encodeCookies(cookies);
        rawCache = raw;
        if (HiwearPrivateStore.privateDir(null) != null) {
            if (HiwearPrivateStore.write(null, FILE_NAME, raw)
                    && SharedPreferencesUtil.sharedPreferences != null) {
                SharedPreferencesUtil.removeValue(KEY_COOKIES);
            }
        } else if (SharedPreferencesUtil.sharedPreferences != null) {
            // 极端情况下拿不到 no_backup 目录（异常启动顺序）：退回 SharedPreferences，至少能用
            SharedPreferencesUtil.putString(KEY_COOKIES, raw);
        }
    }
}
