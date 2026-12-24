package com.RobinNotBad.BiliClient.util;

import android.app.Activity;

import com.RobinNotBad.BiliClient.api.HiwearAnnouncementApi;
import com.RobinNotBad.BiliClient.model.HiwearAnnouncement;

/**
 * 公告的自动检查与弹窗。
 *
 * <p>与 {@link UpdateManager#autoCheck(Activity)} 同一套节奏：只在推荐页 / 主菜单回到前台时触发，
 * 6 小时节流、失败 30 分钟冷却，都在后台线程静默进行，失败只留日志不打扰用户。
 * 同一份公告（按 {@link HiwearAnnouncement#readKey()} 去重）只弹一次；
 * 只有弹窗前真正拿到前台 Activity 才写已读，宿主已结束时下次前台还会补弹。
 */
public final class HiwearAnnouncementManager {
    public static final String KEY_LAST_CHECK_MS = "hiwear_announcement_last_check_ms";
    public static final String KEY_LAST_ATTEMPT_MS = "hiwear_announcement_last_attempt_ms";
    public static final String KEY_READ_KEY = "hiwear_announcement_read_key";
    /** 两次成功检查的最小间隔：6 小时。 */
    public static final long CHECK_INTERVAL_MS = 6 * 60 * 60 * 1000L;
    /** 失败后的重试冷却：30 分钟，避免每次回前台都立刻重试。 */
    public static final long RETRY_INTERVAL_MS = 30 * 60 * 1000L;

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

    public static void autoCheck(final Activity activity) {
        if (activity == null) return;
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
                HiwearAnnouncement announcement = HiwearAnnouncementApi.fetchLatest();
                SharedPreferencesUtil.putLong(KEY_LAST_CHECK_MS, System.currentTimeMillis());
                if (!shouldPrompt(announcement, SharedPreferencesUtil.getString(KEY_READ_KEY, ""))) return;
                activity.runOnUiThread(() -> {
                    // 宿主已经结束就不弹，也不写已读：下次前台回来还能补上
                    if (activity.isFinishing() || activity.isDestroyed()) return;
                    SharedPreferencesUtil.putString(KEY_READ_KEY, announcement.readKey());
                    MsgUtil.showDialog(announcement.displayTitle(), announcement.toDetailText());
                });
            } catch (Exception e) {
                // 公告检查不打扰用户，但要留日志便于排查网络/接口变化
                Logu.e("announcement", "公告检查失败：" + e);
            } finally {
                inFlight = false;
            }
        });
    }
}
