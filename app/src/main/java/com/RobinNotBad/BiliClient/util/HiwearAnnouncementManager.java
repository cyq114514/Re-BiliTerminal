package com.RobinNotBad.BiliClient.util;

import android.app.Activity;

import com.RobinNotBad.BiliClient.api.HiwearAnnouncementApi;
import com.RobinNotBad.BiliClient.model.HiwearAnnouncement;

import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;

/**
 * 公告的自动检查、已读记录与弹窗。
 *
 * <p>与 {@link UpdateManager#autoCheck(Activity)} 同一套节奏：只在推荐页 / 主菜单回到前台时触发，
 * 6 小时节流、失败 30 分钟冷却，都在后台线程静默进行，失败只留日志不打扰用户。
 * 连续获取失败 {@link #MAX_FAILURES} 次后自动关闭「自动检查公告」开关，之后不再请求，
 * 用户可到设置 > 通知与后台重新开启。同一份公告（按 {@link HiwearAnnouncement#readKey()} 去重）
 * 只弹一次；只有弹窗前真正拿到前台 Activity 才写已读，宿主已结束时下次前台还会补弹。
 * 历史公告列表与未读状态共用同一份已读集合。
 */
public final class HiwearAnnouncementManager {
    public static final String KEY_LAST_CHECK_MS = "hiwear_announcement_last_check_ms";
    public static final String KEY_LAST_ATTEMPT_MS = "hiwear_announcement_last_attempt_ms";
    /** 旧版单个已读键，保留用于升级兼容。 */
    public static final String KEY_READ_KEY = "hiwear_announcement_read_key";
    /** 已读公告键集合（换行分隔，见 {@link #encodeKeys(Set)}）。 */
    public static final String KEY_READ_KEYS = "hiwear_announcement_read_keys";
    /** 连续获取失败次数（成功后清零）。 */
    public static final String KEY_FAIL_COUNT = "hiwear_announcement_fail_count";
    /** 连续失败多少次后停止自动请求。 */
    public static final int MAX_FAILURES = 5;
    /** 两次成功检查的最小间隔：6 小时。 */
    public static final long CHECK_INTERVAL_MS = 6 * 60 * 60 * 1000L;
    /** 失败后的重试冷却：30 分钟，避免每次回前台都立刻重试。 */
    public static final long RETRY_INTERVAL_MS = 30 * 60 * 1000L;

    private static final String KEY_SEPARATOR = "\n";

    private static volatile boolean inFlight = false;

    private HiwearAnnouncementManager() {
    }

    /**
     * 是否该发起一次检查（纯函数，便于测试）：在飞、未过成功间隔、未过失败冷却都算“不用查”。
     */
    static boolean shouldCheck(long now, long lastSuccessMs, long lastAttemptMs, boolean inFlight) {
        if (inFlight) return false;
        if (lastSuccessMs > 0 && now - lastSuccessMs < CHECK_INTERVAL_MS) return false;
        if (lastAttemptMs > 0 && now - lastAttemptMs < RETRY_INTERVAL_MS) return false;
        return true;
    }

    /**
     * 拿到公告后是否需要弹窗：空公告、已结束的公告、已经读过的公告都不弹。
     */
    static boolean shouldPrompt(HiwearAnnouncement announcement, String readKey) {
        if (announcement == null || !announcement.hasContent()) return false;
        if (announcement.isEnded()) return false;
        return !announcement.readKey().equals(readKey == null ? "" : readKey);
    }

    /** 按已读集合判断是否需要弹窗（历史列表共用同一口径）。 */
    static boolean shouldPrompt(HiwearAnnouncement announcement, Set<String> readKeys) {
        if (announcement == null || !announcement.hasContent()) return false;
        if (announcement.isEnded()) return false;
        return readKeys == null || !readKeys.contains(announcement.readKey());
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
            if (a != null && !keys.contains(a.readKey())) count++;
        }
        return count;
    }

    /** 自动检查开关（默认开；连续失败 5 次后会被自动关闭，可在设置里重新打开）。 */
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
     * 一次自动检查失败：累加连续失败次数；达到 {@link #MAX_FAILURES} 次后自动关闭自动检查。
     * 用户主动在公告页刷新失败不计入这里。
     */
    public static synchronized void recordFetchFailure() {
        int failures = consecutiveFailures() + 1;
        SharedPreferencesUtil.putInt(KEY_FAIL_COUNT, failures);
        if (failures >= MAX_FAILURES) {
            SharedPreferencesUtil.putBoolean(SharedPreferencesUtil.HIWEAR_ANNOUNCEMENT_AUTO_CHECK, false);
            Logu.e("announcement", "公告连续获取失败 " + failures + " 次，已暂停自动检查");
        }
    }

    public static void autoCheck(final Activity activity) {
        if (activity == null) return;
        if (!autoCheckEnabled()) return;
        if (consecutiveFailures() >= MAX_FAILURES) {
            // 失败到上限时开关已被自动关闭；此处仍为开启说明用户又在设置里手动打开了，重新计数
            SharedPreferencesUtil.putInt(KEY_FAIL_COUNT, 0);
        }
        long now = System.currentTimeMillis();
        if (!shouldCheck(now,
                SharedPreferencesUtil.getLong(KEY_LAST_CHECK_MS, 0L),
                SharedPreferencesUtil.getLong(KEY_LAST_ATTEMPT_MS, 0L),
                inFlight)) {
            return;
        }
        inFlight = true;
        SharedPreferencesUtil.putLong(KEY_LAST_ATTEMPT_MS, now);
        CenterThreadPool.run(() -> {
            try {
                List<HiwearAnnouncement> list = HiwearAnnouncementApi.fetchAnnouncements();
                recordFetchSuccess();
                Set<String> readKeys = readKeys();
                HiwearAnnouncement target = null;
                for (HiwearAnnouncement announcement : list) {
                    if (shouldPrompt(announcement, readKeys)) {
                        target = announcement;
                        break;
                    }
                }
                if (target == null) return;
                final HiwearAnnouncement toShow = target;
                activity.runOnUiThread(() -> {
                    // 宿主已经结束就不弹，也不写已读：下次前台回来还能补上
                    if (activity.isFinishing() || activity.isDestroyed()) return;
                    markRead(toShow);
                    MsgUtil.showDialog(toShow.displayTitle(), toShow.toDetailText());
                });
            } catch (Exception e) {
                recordFetchFailure();
                // 公告检查不打扰用户，但要留日志便于排查网络/接口变化
                Logu.e("announcement", "公告检查失败：" + e + "，连续失败 "
                        + consecutiveFailures() + " 次");
            } finally {
                inFlight = false;
            }
        });
    }
}
