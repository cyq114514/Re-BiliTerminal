package com.RobinNotBad.BiliClient.util;

/**
 * HiWear 登录状态：会话 Cookie 存在 {@link HiwearCookieJar}，用户名/用户 id 存在偏好设置里，
 * 只在公告页展示与判断是否已登录，不参与 B 站账号体系。
 */
public final class HiwearAuth {
    public static final String KEY_USERNAME = "hiwear_login_username";
    public static final String KEY_USER_ID = "hiwear_login_user_id";

    private HiwearAuth() {
    }

    /** 是否已登录 HiWear：既要有有效会话 Cookie，也要有登录成功后记下的用户名（两步验证未完成不算）。 */
    public static boolean isLoggedIn() {
        return !username().isEmpty() && HiwearCookieJar.get().hasCookies();
    }

    /** 当前登录的用户名（未登录时为空串）。 */
    public static String username() {
        return SharedPreferencesUtil.getString(KEY_USERNAME, "");
    }

    /** 当前登录的用户 id（未登录时为空串）。 */
    public static String userId() {
        return SharedPreferencesUtil.getString(KEY_USER_ID, "");
    }

    /** 登录成功后记住展示用的用户名/用户 id（Cookie 由 CookieJar 暂存）。 */
    public static void saveSession(String username, String userId) {
        SharedPreferencesUtil.putString(KEY_USERNAME, username == null ? "" : username.trim());
        SharedPreferencesUtil.putString(KEY_USER_ID, userId == null ? "" : userId.trim());
    }

    /** 清除本地登录状态（退出登录 / 会话失效）。 */
    public static void clearSession() {
        HiwearCookieJar.get().clear();
        SharedPreferencesUtil.putString(KEY_USERNAME, "");
        SharedPreferencesUtil.putString(KEY_USER_ID, "");
    }
}
