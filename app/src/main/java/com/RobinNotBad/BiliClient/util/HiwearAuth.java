package com.RobinNotBad.BiliClient.util;

import org.json.JSONException;
import org.json.JSONObject;

/**
 * HiWear 登录状态：会话 Cookie 存在 {@link HiwearCookieJar}，当前登录的用户名/用户 id
 * 存在 {@code no_backup/hiwear/identity-v1}（不写 SharedPreferences、不参与备份与导出，
 * 见 {@link HiwearPrivateStore}）。头像/头衔等展示资料只是缓存，留在偏好设置里供离线展示。
 * 只在公告页展示与判断是否已登录，不参与 B 站账号体系。
 */
public final class HiwearAuth {
    /** 旧版 SharedPreferences 键：只在升级迁移时读取一次。 */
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

    static final String FILE_NAME = "identity-v1";

    /** 内存缓存：null 表示尚未读取；空串表示未登录。 */
    private static volatile String cachedUsername;
    private static volatile String cachedUserId;

    private HiwearAuth() {
    }

    /** 是否已登录 HiWear：既要有有效会话 Cookie，也要有登录成功后记下的用户名（两步验证未完成不算）。 */
    public static boolean isLoggedIn() {
        return !username().isEmpty() && HiwearCookieJar.get().hasCookies();
    }

    /** 当前登录的用户名（未登录时为空串）。 */
    public static String username() {
        loadIdentity();
        return cachedUsername == null ? "" : cachedUsername;
    }

    /** 当前登录的用户 id（未登录时为空串）。 */
    public static String userId() {
        loadIdentity();
        return cachedUserId == null ? "" : cachedUserId;
    }

    /** 登录成功后记住展示用的用户名/用户 id（Cookie 由 CookieJar 暂存）。 */
    public static synchronized void saveSession(String username, String userId) {
        String name = username == null ? "" : username.trim();
        String id = userId == null ? "" : userId.trim();
        cachedUsername = name;
        cachedUserId = id;
        //点赞状态属于账号态：换账号登录不能沿用上一位账号的覆盖值
        HiwearLikeStore.clear();
        persistIdentity(name, id);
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
    public static synchronized void clearSession() {
        HiwearCookieJar.get().clear();
        cachedUsername = "";
        cachedUserId = "";
        if (HiwearPrivateStore.privateDir(null) != null) {
            HiwearPrivateStore.write(null, FILE_NAME, "");
            clearLegacyKeys();
        } else if (SharedPreferencesUtil.sharedPreferences != null) {
            SharedPreferencesUtil.putString(KEY_USERNAME, "");
            SharedPreferencesUtil.putString(KEY_USER_ID, "");
        }
        SharedPreferencesUtil.putString(KEY_ICON_URL, "");
        SharedPreferencesUtil.putString(KEY_DISPLAY_TEXT, "");
        SharedPreferencesUtil.putInt(KEY_POST_COUNT, 0);
        SharedPreferencesUtil.putLong(KEY_REGISTRATION_TIME, 0L);
        SharedPreferencesUtil.putInt(KEY_TROPHY_POINTS, 0);
        HiwearLikeStore.clear();
    }

    /** 读取身份信息；首次读取时把旧版 SharedPreferences 里的用户名/用户 id 迁移到 no_backup 文件。 */
    private static synchronized void loadIdentity() {
        if (cachedUsername != null && cachedUserId != null) return;
        boolean canStore = HiwearPrivateStore.privateDir(null) != null;
        String raw = canStore ? HiwearPrivateStore.read(null, FILE_NAME) : "";
        String name = "";
        String id = "";
        boolean migrated = false;
        if (!raw.isEmpty()) {
            try {
                JSONObject json = new JSONObject(raw);
                name = json.optString("username", "").trim();
                id = json.optString("userId", "").trim();
            } catch (JSONException ignored) {
                name = "";
                id = "";
            }
        }
        if (name.isEmpty() && SharedPreferencesUtil.sharedPreferences != null) {
            String legacyName = SharedPreferencesUtil.getString(KEY_USERNAME, "");
            String legacyId = SharedPreferencesUtil.getString(KEY_USER_ID, "");
            if (legacyName != null && !legacyName.isEmpty()) {
                name = legacyName.trim();
                id = legacyId == null ? "" : legacyId.trim();
                migrated = true;
            }
        }
        if (migrated && canStore) {
            if (persistIdentityRaw(name, id)) clearLegacyKeys();
        }
        cachedUsername = name;
        cachedUserId = id;
    }

    /** 仅测试用：丢弃内存缓存，模拟重启后从 no_backup 文件重新读取。 */
    static synchronized void resetCacheForTests() {
        cachedUsername = null;
        cachedUserId = null;
    }

    private static void persistIdentity(String name, String id) {
        if (HiwearPrivateStore.privateDir(null) != null) {
            persistIdentityRaw(name, id);
            clearLegacyKeys();
        } else if (SharedPreferencesUtil.sharedPreferences != null) {
            // 极端情况下拿不到 no_backup 目录：退回 SharedPreferences，至少能用
            SharedPreferencesUtil.putString(KEY_USERNAME, name);
            SharedPreferencesUtil.putString(KEY_USER_ID, id);
        }
    }

    private static boolean persistIdentityRaw(String name, String id) {
        if (name.isEmpty()) return HiwearPrivateStore.write(null, FILE_NAME, "");
        try {
            String raw = new JSONObject().put("username", name).put("userId", id).toString();
            return HiwearPrivateStore.write(null, FILE_NAME, raw);
        } catch (JSONException e) {
            return false;
        }
    }

    private static void clearLegacyKeys() {
        if (SharedPreferencesUtil.sharedPreferences == null) return;
        SharedPreferencesUtil.removeValue(KEY_USERNAME);
        SharedPreferencesUtil.removeValue(KEY_USER_ID);
    }
}
