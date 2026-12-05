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
import com.RobinNotBad.BiliClient.activity.dynamic.DynamicActivity;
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
    /**
     * 通知 id 按类型分开：动态 / 消息 各自覆盖自己的上一条，互不顶掉。
     * 此前固定一个 id，动态通知会把还没看的消息通知顶走。
     */
    private static final int NOTIFY_ID_DYNAMIC = 0x52464D44;   // 'RFMD'
    private static final int NOTIFY_ID_MESSAGE = 0x52464D58;   // 'RFMX'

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
     * 发一条「有新消息」通知，点进来落到消息页。
     *
     * @param title 通知标题
     * @param body  通知正文
     */
    public static void notifyMessage(Context context, String title, String body) {
        notify(context, MessageActivity.class, NOTIFY_ID_MESSAGE, title, body);
    }

    /**
     * 发一条「有新动态」通知，点进来落到动态页。
     *
     * <p>修复前所有通知都写死跳 {@link MessageActivity}：「新动态」点进去落到消息页，
     * 用户还得自己再切一次。
     *
     * @param title 通知标题
     * @param body  通知正文
     */
    public static void notifyDynamic(Context context, String title, String body) {
        notify(context, DynamicActivity.class, NOTIFY_ID_DYNAMIC, title, body);
    }

    /**
     * 统一的发通知实现；开关关闭、系统里禁用通知或任何异常时静默返回。
     *
     * @param target 点击通知要打开的页面
     * @param notifyId 通知 id（同类型覆盖更新，不堆一串）
     */
    private static void notify(Context context, Class<?> target, int notifyId,
                               String title, String body) {
        if (context == null || target == null) return;
        if (!SharedPreferencesUtil.getBoolean(SharedPreferencesUtil.REFIX_NOTIFY_ENABLE, false)) return;
        try {
            NotificationManagerCompat manager = NotificationManagerCompat.from(context);
            //没有通知权限时 notify 会被系统丢掉，提前返回省掉一次无谓的构建
            if (!manager.areNotificationsEnabled()) return;
            ensureChannel(context);

            Intent intent = new Intent(context, target);
            //从通知点进来时清掉栈里旧的同名页面，避免叠出一串同类页
            intent.setFlags(Intent.FLAG_ACTIVITY_CLEAR_TOP | Intent.FLAG_ACTIVITY_SINGLE_TOP);
            int flags = PendingIntent.FLAG_UPDATE_CURRENT;
            //FLAG_IMMUTABLE 是 API 23 才有的常量，低版本只能传 0（minSdk 19）
            if (Build.VERSION.SDK_INT >= 23) flags |= PendingIntent.FLAG_IMMUTABLE;
            //requestCode 用 notifyId 区分，否则不同目标页会复用同一个 PendingIntent
            PendingIntent contentIntent = PendingIntent.getActivity(context, notifyId, intent, flags);

            NotificationCompat.Builder builder = new NotificationCompat.Builder(context, CHANNEL_ID)
                    //小图标必须是单色 alpha 图：用 mipmap/icon（彩色启动图）会渲染成白方块。
                    //P2：改用多密度 PNG（drawable-{m,h,xh,xxh,xxxh}dpi），不再用 vector——
                    //minSdk 19 的 4.4/5.0 通知栏不支持 vector 小图标，会显示成空白
                    .setSmallIcon(R.drawable.ic_stat_notify)
                    .setContentTitle(title == null ? "B 站有新消息" : title)
                    .setContentText(body == null ? "" : body)
                    .setAutoCancel(true)
                    .setContentIntent(contentIntent)
                    .setPriority(NotificationCompat.PRIORITY_DEFAULT)
                    .setWhen(System.currentTimeMillis())
                    .setShowWhen(true);
            manager.notify(notifyId, builder.build());
        } catch (Throwable ignored) {
            //通知属于附加能力，任何机型兼容问题都不应影响消息页
        }
    }
}
