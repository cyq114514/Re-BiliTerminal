package com.RobinNotBad.BiliClient.util;

/**
 * HiWear 登录状态：会话 Cookie 存在 {@link HiwearCookieJar}，用户名/用户 id 存在偏好设置里，
 * 只在公告页展示与判断是否已登录，不参与 B 站账号体系。
 */
public final class HiwearAuth {
    public static final String KEY_USERNAME = "hiwear_login_username";
    public static final String KEY_USER_ID = "hiwear_login_user_id";
    /** 以下为上次拉到的用户资料缓存（「我的」页离线时也能显示上一次的资料）。 */
    public static final String KEY_ICON_URL = "hiwear_login_icon_url";
    public static final String KEY_DISPLAY_TEXT = "hiwear_login_display_text";
    public static final String KEY_POST_COUNT = "hiwear_login_post_count";
    public static final String KEY_REGISTRATION_TIME = "hiwear_login_registration_time";
    public static final String KEY_TROPHY_POINTS = "hiwear_login_trophy_points";
    /** 是否已经弹过「首次进入公告是否登录 HiWear」的询问（只问一次）。 */
    public static final String KEY_LOGIN_PROMPT_SHOWN = "hiwear_login_prompt_shown";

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

    /** 头像地址（未加载到资料时为空串）。 */
    public static String iconUrl() {
        return SharedPreferencesUtil.getString(KEY_ICON_URL, "");
    }

    /** 用户头衔/等级文案（例如 Lv2、SmartB）。 */
    public static String displayText() {
        return SharedPreferencesUtil.getString(KEY_DISPLAY_TEXT, "");
    }

    public static int postCount() {
        return SharedPreferencesUtil.getInt(KEY_POST_COUNT, 0);
    }

    /** 注册时间（毫秒）；0 表示未知。 */
    public static long registrationTime() {
        return SharedPreferencesUtil.getLong(KEY_REGISTRATION_TIME, 0L);
    }

    public static int trophyPoints() {
        return SharedPreferencesUtil.getInt(KEY_TROPHY_POINTS, 0);
    }

    /** 记住上次拉到的用户资料，供离线展示。 */
    public static void saveProfile(String iconUrl, String displayText, int postCount,
                                   long registrationTime, int trophyPoints) {
        SharedPreferencesUtil.putString(KEY_ICON_URL, iconUrl == null ? "" : iconUrl.trim());
        SharedPreferencesUtil.putString(KEY_DISPLAY_TEXT, displayText == null ? "" : displayText.trim());
        SharedPreferencesUtil.putInt(KEY_POST_COUNT, Math.max(0, postCount));
        SharedPreferencesUtil.putLong(KEY_REGISTRATION_TIME, Math.max(0L, registrationTime));
        SharedPreferencesUtil.putInt(KEY_TROPHY_POINTS, Math.max(0, trophyPoints));
    }

    /** 首次进入公告页是否需要询问登录：只问一次，已登录或已经问过都不再弹。 */
    public static boolean shouldPromptLoginOnFirstVisit() {
        if (isLoggedIn()) return false;
        return !SharedPreferencesUtil.getBoolean(KEY_LOGIN_PROMPT_SHOWN, false);
    }

    /** 记下已经询问过登录，之后进入公告页不再弹窗。 */
    public static void markLoginPromptShown() {
        SharedPreferencesUtil.putBoolean(KEY_LOGIN_PROMPT_SHOWN, true);
    }

    /** 清除本地登录状态（退出登录 / 会话失效），连同资料缓存与点赞状态。 */
    public static void clearSession() {
        HiwearCookieJar.get().clear();
        SharedPreferencesUtil.putString(KEY_USERNAME, "");
        SharedPreferencesUtil.putString(KEY_USER_ID, "");
        SharedPreferencesUtil.putString(KEY_ICON_URL, "");
        SharedPreferencesUtil.putString(KEY_DISPLAY_TEXT, "");
        SharedPreferencesUtil.putInt(KEY_POST_COUNT, 0);
        SharedPreferencesUtil.putLong(KEY_REGISTRATION_TIME, 0L);
        SharedPreferencesUtil.putInt(KEY_TROPHY_POINTS, 0);
        HiwearLikeStore.clear();
    }
}
