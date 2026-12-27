package com.RobinNotBad.BiliClient.util;

import android.app.Activity;
import android.view.View;
import android.view.Window;

import com.RobinNotBad.BiliClient.BuildConfig;
import com.RobinNotBad.BiliClient.api.HiwearAnnouncementApi;
import com.RobinNotBad.BiliClient.model.HiwearAnnouncement;

import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * 公告的自动检查、已读记录与弹窗。
 *
 * <p>与 {@link UpdateManager#autoCheck(Activity)} 同一套节奏：只在推荐页 / 主菜单回到前台时触发，
 * 6 小时节流、失败 30 分钟冷却，都在后台线程静默进行，失败只留日志不打扰用户。
 * 开关默认开启，且只会由用户在设置里主动关闭：获取失败（无论多少次）都不会自动关闭开关，
 * 保证公告能在恢复后第一时间推送。同一份公告（按 {@link HiwearAnnouncement#readKey()} 去重）
 * 只弹一次；只有弹窗前真正拿到前台 Activity 才写已读，宿主已结束时下次前台还会补弹。
 * 分级提醒：重要公告强制弹窗，次要公告只在公告按钮留红点，滚木公告（含其它类型）不提醒。
 * 历史公告列表与未读状态共用同一份已读集合。
 */
public final class HiwearAnnouncementManager {
    public static final String KEY_LAST_CHECK_MS = "hiwear_announcement_last_check_ms";
    public static final String KEY_LAST_ATTEMPT_MS = "hiwear_announcement_last_attempt_ms";
    /** 旧版单个已读键，保留用于升级兼容。 */
    public static final String KEY_READ_KEY = "hiwear_announcement_read_key";
    /** 已读公告键集合（换行分隔，见 {@link #encodeKeys(Set)}）。 */
    public static final String KEY_READ_KEYS = "hiwear_announcement_read_keys";
    /** 连续获取失败次数（成功后清零，仅用于日志诊断，不影响开关）。 */
    public static final String KEY_FAIL_COUNT = "hiwear_announcement_fail_count";
    /** 当前公告列表里需要提醒的「重要/次要公告」键集合；沿用旧键名兼容已有安装。 */
    public static final String KEY_MINOR_KEYS = "hiwear_announcement_minor_keys";
    /** 提醒键对应的「适用版本」范围（换行分隔 key\tscope），读取时按当前版本二次过滤。 */
    public static final String KEY_NOTICE_SCOPES = "hiwear_announcement_notice_scopes";

    private static final String KEY_SEPARATOR = "\n";
    /** 上次成功检查 6 小时内不重复联网（与 UpdateManager 节奏一致）。 */
    static final long AUTO_CHECK_INTERVAL_MS = 6 * 60 * 60 * 1000L;
    /** 失败后的重试冷却：30 分钟后再试，避免每次回前台都立刻联网。 */
    static final long AUTO_CHECK_RETRY_MS = 30 * 60 * 1000L;

    /** 同一时间只允许一个自动检查在跑。 */
    private static volatile boolean autoCheckInFlight = false;
    /** 查到但宿主页当时不在前台（被盖住/进入其它页）：留住等下次前台补弹，且不算已读。 */
    private static volatile HiwearAnnouncement pendingPrompt;

    private HiwearAnnouncementManager() {
    }

    /**
     * 自动弹窗只挑「重要公告」：列表按时间倒序从上往下找第一条未读、未结束的重要公告，
     * 即使它前面夹着更新的次要/滚木公告也照样弹；没有重要公告时返回 null。
     * 次要公告只留红点，滚木公告什么都不提醒。
     */
    static HiwearAnnouncement pickLatestForPrompt(List<HiwearAnnouncement> list, Set<String> readKeys) {
        if (list == null || list.isEmpty()) return null;
        for (HiwearAnnouncement item : list) {
            if (item == null || !item.formatValid) continue;
            if (shouldPrompt(item, readKeys)) return item;
        }
        return null;
    }

    /**
     * 是否需要弹窗：必须是有内容、未结束、未读的「重要公告」。
     * 次要公告即使未读也只走红点，滚木公告和其他类型一律不弹。
     */
    static boolean shouldPrompt(HiwearAnnouncement announcement, String readKey) {
        if (announcement == null || !announcement.hasContent()) return false;
        if (!HiwearAnnouncementScope.matchesInstalledVersion(announcement)) return false;
        if (announcement.isEnded()) return false;
        if (!announcement.isImportant()) return false;
        return !announcement.readKey().equals(readKey == null ? "" : readKey);
    }

    /** 按已读集合判断是否需要弹窗（历史列表共用同一口径）。 */
    static boolean shouldPrompt(HiwearAnnouncement announcement, Set<String> readKeys) {
        if (announcement == null || !announcement.hasContent()) return false;
        if (!HiwearAnnouncementScope.matchesInstalledVersion(announcement)) return false;
        if (announcement.isEnded()) return false;
        if (!announcement.isImportant()) return false;
        return readKeys == null || !readKeys.contains(announcement.readKey());
    }

    /**
     * 每次拿到公告列表后同步提醒键集合。重要/次要且适用于当前版本的公告计入红点；
     * 滚木、已结束、空内容和不适用当前版本的公告均不提醒。
     */
    public static synchronized void syncMinorNotices(List<HiwearAnnouncement> list) {
        Set<String> keys = new LinkedHashSet<>();
        Map<String, String> scopes = new LinkedHashMap<>();
        if (list != null) {
            for (HiwearAnnouncement item : list) {
                if (isBadgeEligible(item)) {
                    String key = item.readKey();
                    keys.add(key);
                    scopes.put(key, item.scope == null ? "" : item.scope);
                }
            }
        }
        SharedPreferencesUtil.putString(KEY_MINOR_KEYS, encodeKeys(keys));
        SharedPreferencesUtil.putString(KEY_NOTICE_SCOPES, encodeScopes(scopes));
    }

    /** 红点只统计需要已读状态的重要/次要公告。 */
    public static boolean isBadgeEligible(HiwearAnnouncement item) {
        return item != null && item.formatValid && item.hasContent() && !item.isEnded()
                && !item.isRoll() && HiwearAnnouncementScope.matchesInstalledVersion(item);
    }

    /** 公告入口的红点/数字提醒数：未读的重要公告与次要公告之和。 */
    public static int unreadNoticeCount() {
        Set<String> noticeKeys = decodeKeys(SharedPreferencesUtil.getString(KEY_MINOR_KEYS, ""));
        if (noticeKeys.isEmpty()) return 0;
        Map<String, String> scopes = decodeScopes(
                SharedPreferencesUtil.getString(KEY_NOTICE_SCOPES, ""));
        Set<String> read = readKeys();
        int count = 0;
        for (String key : noticeKeys) {
            String scope = scopes.get(key);
            // 升级到新版本后，旧版本同步下来的键若不再适用当前版本则不再计入红点。
            if (scope != null && !HiwearAnnouncementScope.matches(scope, BuildConfig.VERSION_NAME)) {
                continue;
            }
            if (!read.contains(key)) count++;
        }
        return count;
    }

    /** 保留原调用入口；现在同时涵盖重要与次要公告。 */
    public static boolean hasUnreadMinorNotice() {
        return unreadNoticeCount() > 0;
    }

    /** 菜单红点需要在已读集合或次要公告集合变化时刷新。 */
    public static boolean affectsBadge(String key) {
        return KEY_READ_KEYS.equals(key) || KEY_READ_KEY.equals(key)
                || KEY_MINOR_KEYS.equals(key) || KEY_NOTICE_SCOPES.equals(key);
    }

    static String encodeKeys(Set<String> keys) {
        if (keys == null || keys.isEmpty()) return "";
        StringBuilder sb = new StringBuilder();
        for (String key : keys) {
            if (key == null || key.isEmpty()) continue;
            if (sb.length() > 0) sb.append(KEY_SEPARATOR);
            sb.append(key);
        }
        return sb.toString();
    }

    static String encodeScopes(Map<String, String> scopes) {
        if (scopes == null || scopes.isEmpty()) return "";
        StringBuilder sb = new StringBuilder();
        for (Map.Entry<String, String> entry : scopes.entrySet()) {
            String key = entry.getKey();
            if (key == null || key.isEmpty()) continue;
            if (sb.length() > 0) sb.append(KEY_SEPARATOR);
            sb.append(key).append('\t').append(escapeScope(entry.getValue()));
        }
        return sb.toString();
    }

    static Map<String, String> decodeScopes(String stored) {
        Map<String, String> scopes = new LinkedHashMap<>();
        if (stored == null || stored.isEmpty()) return scopes;
        for (String line : stored.split(KEY_SEPARATOR)) {
            int tab = line.indexOf('\t');
            if (tab <= 0) continue;
            String key = line.substring(0, tab).trim();
            if (!key.isEmpty()) scopes.put(key, unescapeScope(line.substring(tab + 1)));
        }
        return scopes;
    }

    private static String escapeScope(String scope) {
        if (scope == null) return "";
        return scope.replace("\\", "\\\\").replace("\n", "\\n").replace("\r", "\\r")
                .replace("\t", "\\t");
    }

    private static String unescapeScope(String escaped) {
        if (escaped == null || escaped.isEmpty()) return "";
        StringBuilder out = new StringBuilder(escaped.length());
        for (int i = 0; i < escaped.length(); i++) {
            char c = escaped.charAt(i);
            if (c == '\\' && i + 1 < escaped.length()) {
                char next = escaped.charAt(++i);
                if (next == 'n') out.append('\n');
                else if (next == 'r') out.append('\r');
                else if (next == 't') out.append('\t');
                else out.append(next);
            } else {
                out.append(c);
            }
        }
        return out.toString();
    }

    static Set<String> decodeKeys(String stored) {
        Set<String> keys = new LinkedHashSet<>();
        if (stored == null || stored.isEmpty()) return keys;
        for (String key : stored.split(KEY_SEPARATOR)) {
            String trimmed = key.trim();
            if (!trimmed.isEmpty()) keys.add(trimmed);
        }
        return keys;
    }

    /** 已读公告键集合（含旧版单键迁移）。 */
    public static synchronized Set<String> readKeys() {
        Set<String> keys = decodeKeys(SharedPreferencesUtil.getString(KEY_READ_KEYS, ""));
        String legacy = SharedPreferencesUtil.getString(KEY_READ_KEY, "");
        if (legacy != null && !legacy.isEmpty()) keys.add(legacy);
        return keys;
    }

    /** 该公告是否已读。 */
    public static boolean isRead(HiwearAnnouncement announcement) {
        return announcement != null && readKeys().contains(announcement.readKey());
    }

    /** 标记一条公告已读；滚木公告不显示已读状态，也不写入已读集合。 */
    public static void markReadIfEligible(HiwearAnnouncement announcement) {
        if (isBadgeEligible(announcement)) markRead(announcement);
    }

    /** 标记一条公告已读。 */
    public static void markRead(HiwearAnnouncement announcement) {
        if (announcement == null) return;
        markReadKey(announcement.readKey());
    }

    /** 标记一个公告键已读（列表和弹窗共用）。 */
    public static synchronized void markReadKey(String key) {
        if (key == null || key.isEmpty()) return;
        Set<String> keys = readKeys();
        if (!keys.add(key)) return;
        SharedPreferencesUtil.putString(KEY_READ_KEYS, encodeKeys(keys));
        //同步维护旧键，避免降级装回旧版本时重复弹窗
        SharedPreferencesUtil.putString(KEY_READ_KEY, key);
    }

    /** 列表里还未读的公告数量。 */
    public static int unreadCount(List<HiwearAnnouncement> list) {
        if (list == null || list.isEmpty()) return 0;
        Set<String> keys = readKeys();
        int count = 0;
        for (HiwearAnnouncement a : list) {
            if (isBadgeEligible(a) && !keys.contains(a.readKey())) count++;
        }
        return count;
    }

    /** 自动检查开关（默认开；只会由用户在设置里主动关闭，任何失败都不会自动关闭）。 */
    public static boolean autoCheckEnabled() {
        return SharedPreferencesUtil.getBoolean(SharedPreferencesUtil.HIWEAR_ANNOUNCEMENT_AUTO_CHECK, true);
    }

    /** 当前连续获取失败次数。 */
    public static int consecutiveFailures() {
        return SharedPreferencesUtil.getInt(KEY_FAIL_COUNT, 0);
    }

    /** 一次公告获取成功：清零连续失败计数并记录成功时间。 */
    public static synchronized void recordFetchSuccess() {
        SharedPreferencesUtil.putInt(KEY_FAIL_COUNT, 0);
        SharedPreferencesUtil.putLong(KEY_LAST_CHECK_MS, System.currentTimeMillis());
    }

    /**
     * 一次自动检查失败：累加连续失败次数仅用于日志诊断。
     * 不会关闭自动检查开关（公告必须能第一时间通知，开关只由用户主动关闭）。
     * 用户主动在公告页刷新失败不计入这里。
     */
    public static synchronized void recordFetchFailure() {
        SharedPreferencesUtil.putInt(KEY_FAIL_COUNT, consecutiveFailures() + 1);
    }

    public static void autoCheck(final Activity activity) {
        if (activity == null) return;
        if (!autoCheckEnabled()) return;
        // 上次已查到但宿主不在前台：先补弹（不重新联网），弹完本次不检查
        if (tryShowPending(activity)) return;

        long now = System.currentTimeMillis();
        long lastSuccess = SharedPreferencesUtil.getLong(KEY_LAST_CHECK_MS, 0L);
        long lastAttempt = SharedPreferencesUtil.getLong(KEY_LAST_ATTEMPT_MS, 0L);
        if (!shouldCheck(true, autoCheckInFlight, now, lastSuccess, lastAttempt)) return;
        synchronized (HiwearAnnouncementManager.class) {
            if (autoCheckInFlight) return;
            autoCheckInFlight = true;
        }
        SharedPreferencesUtil.putLong(KEY_LAST_ATTEMPT_MS, now);
        CenterThreadPool.run(() -> {
            try {
                List<HiwearAnnouncement> list = HiwearAnnouncementScope.filterInstalled(
                        HiwearAnnouncementApi.fetchAnnouncements());
                recordFetchSuccess();
                syncMinorNotices(list);
                HiwearAnnouncement target = pickLatestForPrompt(list, readKeys());
                if (target == null) return;
                final HiwearAnnouncement toShow = target;
                activity.runOnUiThread(() -> {
                    // 宿主已经结束或已不在前台：不弹、不写已读，留住下次前台补弹
                    if (!isHostForeground(activity)) {
                        pendingPrompt = toShow;
                        return;
                    }
                    if (!launchDialog(toShow)) pendingPrompt = toShow;
                });
            } catch (Exception e) {
                if (HiwearAnnouncementApi.isBusyError(e)) {
                    // 另一个公告请求（用户下拉刷新/手动页）正在飞行：不算失败，不触发冷却
                    Logu.d("announcement", "公告检查跳过：已有请求正在进行");
                    return;
                }
                recordFetchFailure();
                // 公告检查不打扰用户，但要留日志便于排查网络/接口变化
                Logu.e("announcement", "公告检查失败：" + e + "，连续失败 "
                        + consecutiveFailures() + " 次");
            } finally {
                autoCheckInFlight = false;
            }
        });
    }

    /**
     * 自动检查节流判定（与 UpdateManager 同一口径，抽成纯函数便于单测）。
     * 成功 6 小时内不重复；失败（或无成功记录）后 30 分钟内不重试。
     */
    static boolean shouldCheck(boolean enabled, boolean inFlight, long now,
                               long lastSuccessMs, long lastAttemptMs) {
        if (!enabled || inFlight) return false;
        if (lastSuccessMs > now) return true;   //系统时间回拨：当作需要检查
        if (lastAttemptMs > 0 && lastAttemptMs <= now && now - lastAttemptMs < AUTO_CHECK_RETRY_MS) {
            return false;
        }
        return lastSuccessMs <= 0 || now - lastSuccessMs >= AUTO_CHECK_INTERVAL_MS;
    }

    /** 有待补弹公告时：宿主在前台才真正弹，否则保留到下一次前台，不误写已读。 */
    private static boolean tryShowPending(final Activity activity) {
        HiwearAnnouncement pending = pendingPrompt;
        if (pending == null) return false;
        if (!pending.formatValid || !shouldPrompt(pending, readKeys())) {
            pendingPrompt = null;
            return false;
        }
        if (activity.isFinishing() || activity.isDestroyed()) return true;
        if (launchDialog(pending)) {
            pendingPrompt = null;
            return true;
        }
        return false;
    }

    /** 宿主页是否仍在前台可见：已结束/已销毁或窗口进入不可见（已切走/被盖住）都不算。 */
    private static boolean isHostForeground(Activity activity) {
        if (activity.isFinishing() || activity.isDestroyed()) return false;
        Window window = activity.getWindow();
        if (window == null) return false;
        View decor = window.getDecorView();
        return decor != null && decor.getWindowVisibility() == View.VISIBLE;
    }

    /** 启动公告弹窗；只在弹窗真正可见后（DialogActivity.onStart）才写已读。 */
    private static boolean launchDialog(HiwearAnnouncement announcement) {
        try {
            MsgUtil.showDialog(announcement);
            return true;
        } catch (Exception e) {
            Logu.e("announcement", "公告弹窗启动失败：" + e);
            return false;
        }
    }
}
