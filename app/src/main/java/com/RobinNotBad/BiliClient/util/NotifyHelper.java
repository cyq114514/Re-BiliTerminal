package com.RobinNotBad.BiliClient.util;

import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.content.Context;
import android.content.Intent;
import android.os.Build;

import androidx.core.app.NotificationCompat;
import androidx.core.app.NotificationManagerCompat;

import com.RobinNotBad.BiliClient.R;
import com.RobinNotBad.BiliClient.activity.message.MessageActivity;

/**
 * 消息提醒的系统通知出口（1.4.5，#20）。
 *
 * <p>只负责「发一条普通通知」，不判断前台/后台：项目里没有现成的前台判定，
 * 为了这个开关引入生命周期依赖不划算，调用方（消息页）自己决定何时调用。
 * 通知权限/开关的检查都放在这里，调用方漏判也不会打扰用户。
 */
public final class NotifyHelper {

    /** 消息提醒专用通道（API 26+；低版本忽略通道参数） */
    public static final String CHANNEL_ID = "refix_msg";
    private static final String CHANNEL_NAME = "消息提醒";
    /** 固定通知 id：同一条提醒覆盖更新，不在通知栏堆一串 */
    private static final int NOTIFY_ID = 0x52464D58;

    private NotifyHelper() {
    }

    /** API 26+ 建通道；低版本无需通道，直接返回。重复调用是幂等的。 */
    public static void ensureChannel(Context context) {
        if (context == null || Build.VERSION.SDK_INT < 26) return;
        try {
            NotificationManager manager =
                    (NotificationManager) context.getSystemService(Context.NOTIFICATION_SERVICE);
            if (manager == null) return;
            NotificationChannel channel = new NotificationChannel(
                    CHANNEL_ID, CHANNEL_NAME, NotificationManager.IMPORTANCE_DEFAULT);
            manager.createNotificationChannel(channel);
        } catch (Throwable ignored) {
            //建通道失败最多是通知不出来，不能让消息页崩掉
        }
    }

    /**
     * 发一条「有新消息」通知；开关关闭、系统里禁用通知或任何异常时静默返回。
     *
     * @param title 通知标题
     * @param body  通知正文
     */
    public static void notifyMessage(Context context, String title, String body) {
        if (context == null) return;
        if (!SharedPreferencesUtil.getBoolean(SharedPreferencesUtil.REFIX_NOTIFY_ENABLE, false)) return;
        try {
            NotificationManagerCompat manager = NotificationManagerCompat.from(context);
            //没有通知权限时 notify 会被系统丢掉，提前返回省掉一次无谓的构建
            if (!manager.areNotificationsEnabled()) return;
            ensureChannel(context);

            Intent intent = new Intent(context, MessageActivity.class);
            //从通知点进来时清掉栈里旧的同名页面，避免叠出一串消息页
            intent.setFlags(Intent.FLAG_ACTIVITY_CLEAR_TOP | Intent.FLAG_ACTIVITY_SINGLE_TOP);
            int flags = PendingIntent.FLAG_UPDATE_CURRENT;
            //FLAG_IMMUTABLE 是 API 23 才有的常量，低版本只能传 0（minSdk 19）
            if (Build.VERSION.SDK_INT >= 23) flags |= PendingIntent.FLAG_IMMUTABLE;
            PendingIntent contentIntent = PendingIntent.getActivity(context, 0, intent, flags);

            NotificationCompat.Builder builder = new NotificationCompat.Builder(context, CHANNEL_ID)
                    .setSmallIcon(R.mipmap.icon)
                    .setContentTitle(title == null ? "B 站有新消息" : title)
                    .setContentText(body == null ? "" : body)
                    .setAutoCancel(true)
                    .setContentIntent(contentIntent)
                    .setPriority(NotificationCompat.PRIORITY_DEFAULT)
                    .setWhen(System.currentTimeMillis())
                    .setShowWhen(true);
            manager.notify(NOTIFY_ID, builder.build());
        } catch (Throwable ignored) {
            //通知属于附加能力，任何机型兼容问题都不应影响消息页
        }
    }
}
