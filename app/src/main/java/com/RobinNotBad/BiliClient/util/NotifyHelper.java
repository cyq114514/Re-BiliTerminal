package com.RobinNotBad.BiliClient.util;

import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;
import android.os.Build;

import androidx.core.app.NotificationCompat;
import androidx.core.app.NotificationManagerCompat;

import com.RobinNotBad.BiliClient.R;
import com.RobinNotBad.BiliClient.activity.message.MessageActivity;

/**
 * 新消息系统通知栏提醒（默认关，设置 → 通知与后台 → 系统通知提醒）。
 *
 * <p>只在未读数相对上次观察「增长」时发通知，并按账号/类型分别记录基线：
 * <ul>
 *   <li>开关关闭时不读写基线，避免关着开关偷记状态导致之后误报；</li>
 *   <li>首次观察（或切换账号）只建立基线不通知，避免一打开开关/一进消息页就误报；</li>
 *   <li>未读数下降（已读/清空）时基线同步下调，之后真正新增仍能提醒；</li>
 *   <li>互动消息与私信各用一条通知 id 与基线，互不顶掉、互不影响。</li>
 * </ul>
 */
public final class NotifyHelper {

    public static final String CHANNEL_ID = "refix_msg";
    private static final String CHANNEL_NAME = "消息提醒";
    static final String KEY_BASELINE_ACCOUNT = "notify_baseline_account";
    static final String KEY_BASELINE_MESSAGE = "notify_baseline_message";
    static final String KEY_BASELINE_PRIVATE = "notify_baseline_private";
    private static final int NOTIFY_ID_MESSAGE = 0x52464D58;   // 'RFMX'
    private static final int NOTIFY_ID_PRIVATE = 0x52464D50;   // 'RFMP'

    /** 未读来源：互动消息（回复/点赞/@）与私信分开计数与通知。 */
    public enum Kind {
        MESSAGE(KEY_BASELINE_MESSAGE, NOTIFY_ID_MESSAGE, "B 站有新消息", "条新互动消息，点此查看"),
        PRIVATE(KEY_BASELINE_PRIVATE, NOTIFY_ID_PRIVATE, "B 站有新私信", "条未读私信，点此查看");

        final String baselineKey;
        final int notifyId;
        final String title;
        final String bodySuffix;

        Kind(String baselineKey, int notifyId, String title, String bodySuffix) {
            this.baselineKey = baselineKey;
            this.notifyId = notifyId;
            this.title = title;
            this.bodySuffix = bodySuffix;
        }
    }

    private NotifyHelper() {
    }

    /**
     * 观察一次未读数：在开关打开且未读增长时更新基线并发通知。
     *
     * @param context 用于发通知（内部转 applicationContext，不持有 Activity）
     * @param kind    未读来源
     * @param unread  本次成功拉到的未读总数，负数按 0 处理
     */
    public static void onUnreadObserved(Context context, Kind kind, int unread) {
        if (context == null || kind == null) return;
        SharedPreferences prefs = SharedPreferencesUtil.getSharedPreferences();
        if (prefs == null) return;
        boolean enabled = SharedPreferencesUtil.getBoolean(SharedPreferencesUtil.REFIX_NOTIFY_ENABLE, false);
        long account = SharedPreferencesUtil.getLong(SharedPreferencesUtil.mid, 0);
        int count = Math.max(0, unread);
        if (!observeUnread(prefs, account, enabled, kind.baselineKey, count)) return;
        try {
            postNotification(context.getApplicationContext(), kind, count);
        } catch (Throwable ignored) {
            //通知是附加能力，机型兼容/权限问题不能影响消息流程
        }
    }

    /**
     * 基线状态机（纯 SharedPreferences，可单测）：
     * 返回 true 表示本次未读相对基线增长、应发通知；任何一次成功观察都会更新基线。
     * 开关关闭或未登录时直接返回 false 且不写任何状态。
     */
    static synchronized boolean observeUnread(SharedPreferences prefs, long account,
                                              boolean enabled, String baselineKey, int unread) {
        if (prefs == null || baselineKey == null || !enabled || account <= 0) return false;
        int count = Math.max(0, unread);
        long baselineAccount = prefs.getLong(KEY_BASELINE_ACCOUNT, 0);
        if (baselineAccount != account) {
            //新账号/首次启用：重置两类基线，当前观察只建立基线不提醒
            prefs.edit()
                    .putLong(KEY_BASELINE_ACCOUNT, account)
                    .remove(KEY_BASELINE_MESSAGE)
                    .remove(KEY_BASELINE_PRIVATE)
                    .putInt(baselineKey, count)
                    .apply();
            return false;
        }
        int baseline = prefs.getInt(baselineKey, -1);
        if (baseline < 0) {
            prefs.edit().putInt(baselineKey, count).apply();
            return false;
        }
        if (count <= baseline) {
            //已读/清空导致下降：同步下调基线（此前只升不降会在下次真正新增时漏报/误报）
            if (count != baseline) prefs.edit().putInt(baselineKey, count).apply();
            return false;
        }
        prefs.edit().putInt(baselineKey, count).apply();
        return true;
    }

    private static void postNotification(Context context, Kind kind, int unread) {
        NotificationManagerCompat manager = NotificationManagerCompat.from(context);
        if (!manager.areNotificationsEnabled()) return;
        ensureChannel(context);

        Intent intent = new Intent(context, MessageActivity.class);
        intent.setFlags(Intent.FLAG_ACTIVITY_CLEAR_TOP | Intent.FLAG_ACTIVITY_SINGLE_TOP);
        int flags = PendingIntent.FLAG_UPDATE_CURRENT;
        if (Build.VERSION.SDK_INT >= 23) flags |= PendingIntent.FLAG_IMMUTABLE;
        PendingIntent contentIntent = PendingIntent.getActivity(
                context, kind.notifyId, intent, flags);

        NotificationCompat.Builder builder = new NotificationCompat.Builder(context, CHANNEL_ID)
                //多密度单色 PNG：4.4/5.0 通知栏不支持 vector 小图标，彩色启动图会渲染成白方块
                .setSmallIcon(R.drawable.ic_stat_notify)
                .setContentTitle(kind.title)
                .setContentText(unread + kind.bodySuffix)
                .setNumber(unread)
                .setAutoCancel(true)
                .setContentIntent(contentIntent)
                .setPriority(NotificationCompat.PRIORITY_DEFAULT)
                .setWhen(System.currentTimeMillis())
                .setShowWhen(true);
        manager.notify(kind.notifyId, builder.build());
    }

    /** API 26+ 建通知通道；低版本忽略，重复调用幂等。 */
    static void ensureChannel(Context context) {
        if (context == null || Build.VERSION.SDK_INT < 26) return;
        try {
            NotificationManager manager =
                    (NotificationManager) context.getSystemService(Context.NOTIFICATION_SERVICE);
            if (manager == null) return;
            NotificationChannel channel = new NotificationChannel(
                    CHANNEL_ID, CHANNEL_NAME, NotificationManager.IMPORTANCE_DEFAULT);
            manager.createNotificationChannel(channel);
        } catch (Throwable ignored) {
        }
    }
}
