package com.RobinNotBad.BiliClient.service;

import android.annotation.SuppressLint;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.app.Service;
import android.content.Context;
import android.content.Intent;
import android.os.Build;
import android.os.IBinder;

import androidx.annotation.Nullable;
import androidx.core.app.NotificationCompat;

import com.RobinNotBad.BiliClient.R;
import com.RobinNotBad.BiliClient.activity.player.PlayerActivity;
import com.RobinNotBad.BiliClient.util.Logu;

import java.lang.ref.WeakReference;
import java.util.Locale;
import java.util.Timer;
import java.util.TimerTask;

/**
 * 后台音频播放的前台保活服务。
 *
 * 播放器本体仍由 PlayerActivity 持有（设置“后台/熄屏继续播放”打开时，退后台或熄屏不暂停），
 * 本服务只负责两件事：
 * 1. 前台服务提高整个进程的优先级，避免退后台后 Activity 连同播放器被系统回收；
 * 2. 通知栏遥控（播放/暂停、关闭），点正文回到正在播放的任务。
 *
 * 生命周期是单向交接：Activity 退后台（onPause）时 start，回前台（onResume）或销毁（onDestroy）
 * 时 stop。服务里用静态引用读 Activity 的播放状态并每秒刷新通知；
 * 引用为空或页面正在结束时服务自杀，不会挂着一个空壳通知。
 */
public class PlaybackService extends Service {

    public static final String ACTION_TOGGLE = "com.RobinNotBad.BiliClient.action.PLAYBACK_TOGGLE";
    public static final String ACTION_STOP = "com.RobinNotBad.BiliClient.action.PLAYBACK_STOP";

    private static final String CHANNEL_ID = "playback_channel";
    private static final int NOTIFICATION_ID = 1028;    //下载服务占了 1027

    //与 BiliTerminal.context 同一套约定：本服务只在 Activity 主动交接时持有引用，
    //Activity 的 onResume/onDestroy 都会调 stop() 清引用。用弱引用兜底：服务被系统
    //杀掉而没走到 stop() 时，静态强引用会把整个 Activity 连同 View 树钉在内存里
    private static WeakReference<PlayerActivity> sPlayerActivityRef;

    private static PlayerActivity getPlayerActivity() {
        WeakReference<PlayerActivity> ref = sPlayerActivityRef;
        return ref != null ? ref.get() : null;
    }

    private NotificationManager notifyManager;
    private Timer updateTimer;

    /**
     * 点正文回任务的通知点击意图：包级 launch intent 在服务存活期内不会变，
     * 构建一次复用。原先每次 refresh() 都调 getPackageManager().getLaunchIntentForPackage()
     * （binder IPC），而 refresh() 每秒一次
     */
    private volatile PendingIntent contentIntent;   //onCreate（主线程）写，refresh() 可能被 Timer 线程调用
    /**
     * 上一次真正 notify 出去的内容快照：暂停态下 title/进度/按钮都不变，
     * 没必要每秒重建 Builder + 重发通知（Wear OS 上通知就是表盘元素，重渲染更明显）。
     * 只在 Timer 线程读写，无需同步
     */
    private String lastSnapshot;

    /**
     * Activity 退后台时调用；重复调用无害，只是多走一次 onStartCommand 刷新通知。
     *
     * <p>这里优先用 {@code startService} 而不是 {@code startForegroundService}：后者会起系统的
     * 「5 秒内必须 startForeground()」计时，而这个计时<b>从调用那一刻就开始</b>，可 service 的
     * onCreate 还要等主线程调度——onPause 之后的进度上报、播放器收尾一旦拖住主线程，就是
     * {@code RemoteServiceException: Context.startForegroundService() did not then call
     * Service.startForeground()} 直接打死进程（线上 Watch W527 Android 11 一条）。
     * 1.4.2 在 onCreate 里挂占位通知只覆盖了「onCreate 进来了但 startForeground 晚」，
     * 覆盖不了「onCreate 根本没被调度到」。
     *
     * <p>调用点固定在 {@code PlayerActivity.onPause}，此时应用仍在前台可见，Android 8+ 的后台
     * 服务限制不生效。万一某台设备已判后台（{@code IllegalStateException}），退回
     * {@code startForegroundService} 保留原行为；再失败也只是这次没有后台保活通知，不崩。
     */
    public static void start(Context context, PlayerActivity activity) {
        sPlayerActivityRef = new WeakReference<>(activity);
        Intent intent = new Intent(context, PlaybackService.class);
        try {
            context.startService(intent);
            return;
        } catch (Throwable t) {
            Logu.w("playback", "startService 被拒，退回 startForegroundService：" + t);
        }
        if (Build.VERSION.SDK_INT >= 26) {
            try {
                context.startForegroundService(intent);
            } catch (Throwable t) {
                Logu.e("playback", "启动后台播放服务失败：" + t);
            }
        }
    }

    /**Activity 回前台或销毁时调用；服务没在跑也无害。*/
    public static void stop(Context context) {
        sPlayerActivityRef = null;
        context.stopService(new Intent(context, PlaybackService.class));
    }

    @Override
    public void onCreate() {
        super.onCreate();
        notifyManager = (NotificationManager) getSystemService(NOTIFICATION_SERVICE);
        if (Build.VERSION.SDK_INT >= 26) {
            NotificationChannel channel = new NotificationChannel(CHANNEL_ID, "后台播放",
                    NotificationManager.IMPORTANCE_LOW);    //常驻通知用低优先级，不响不打扰
            channel.setShowBadge(false);
            notifyManager.createNotificationChannel(channel);
        }
        //5 秒规则：startForegroundService() 之后必须尽快 startForeground()。
        //原来只在 onStartCommand 里调用，主线程一旦忙（播放页退后台时的进度上报、播放器收尾）
        //就可能超时，系统直接抛 ForegroundServiceDidNotStartInTimeException 把进程打死（线上 1 条）。
        //这里先挂一个不读 Activity 的占位通知，onStartCommand 再用 refresh() 换成真实内容
        try {
            startForeground(NOTIFICATION_ID, buildPlaceholder());
        } catch (Throwable t) {
            Logu.e("playback", "startForeground 失败: " + t);
        }
        //content intent 提前建好（放在 startForeground 之后，不推迟进前台）：
        //refresh() 每秒被 Timer 调用，原先每次都做一次 getLaunchIntentForPackage 的 binder IPC，
        //而包级 launch intent 在服务存活期内不会变，建一次就够
        Intent launch = getPackageManager().getLaunchIntentForPackage(getPackageName());
        if (launch != null) {
            launch.addFlags(Intent.FLAG_ACTIVITY_REORDER_TO_FRONT);
            contentIntent = PendingIntent.getActivity(this, 2, launch,
                    PendingIntent.FLAG_UPDATE_CURRENT);
        }
    }

    /** 占位通知：不读 Activity 引用，onCreate 阶段（主线程可能正忙）也能安全构造。 */
    private android.app.Notification buildPlaceholder() {
        return new NotificationCompat.Builder(this, CHANNEL_ID)
                .setSmallIcon(R.mipmap.icon)
                .setContentTitle("Re：哔哩终端正在播放")
                .setOnlyAlertOnce(true)
                .setOngoing(true)
                .setPriority(NotificationCompat.PRIORITY_LOW)
                .build();
    }

    @SuppressLint("UnspecifiedImmutableFlag")
    @Override
    public int onStartCommand(Intent intent, int flags, int startId) {
        //onStartCommand 必须立刻进前台（5 秒规则），先发一帧再处理动作。
        //系统关机/重启时 PendingIntent.getService 会抛 DeadSystemException，主线程不能把它抛出去；
        //退一步用不碰 PendingIntent 的占位通知，至少满足 5 秒规则
        try {
            startForeground(NOTIFICATION_ID, refresh());
        } catch (Throwable t) {
            Logu.w("playback", "刷新前台通知失败，改用占位通知：" + t);
            try {
                startForeground(NOTIFICATION_ID, buildPlaceholder());
            } catch (Throwable ignored) {
            }
        }

        if (intent != null && ACTION_TOGGLE.equals(intent.getAction())) {
            PlayerActivity activity = getPlayerActivity();
            if (activity != null) activity.serviceTogglePlay();
        } else if (intent != null && ACTION_STOP.equals(intent.getAction())) {
            PlayerActivity activity = getPlayerActivity();
            if (activity != null) {
                //走 Activity 的 finish()：最终进度上报、定时器/播放器清理都由 onDestroy 统一做，
                //服务由 onDestroy 里的 stop() 撤掉，这里不能直接 stopSelf 抢在清理前面
                activity.serviceStopPlayback();
            } else {
                stopSelf();
            }
            return START_NOT_STICKY;
        }

        startUpdateTimer();
        //进程被杀等于播放已断，重启一个没有播放器的服务只会挂空通知，不重启
        return START_NOT_STICKY;
    }

    private void startUpdateTimer() {
        if (updateTimer != null) return;
        updateTimer = new Timer();
        updateTimer.schedule(new TimerTask() {
            @Override
            public void run() {
                try {
                    PlayerActivity activity = getPlayerActivity();
                    if (activity == null || activity.isFinishing() || activity.serviceGone()) {
                        this.cancel();
                        stopSelf();
                        return;
                    }
                    notifyIfChanged();
                } catch (Throwable t) {
                    //系统关机/重启时 system_server 已经死了，refresh() 里的
                    //PendingIntent.getService 会抛 RuntimeException: android.os.DeadSystemException
                    //（线上 GLL-AL00 / Android 10）。Timer 线程的未捕获异常会直接杀进程；
                    //此刻服务已经没有继续存在的意义，停掉更新即可
                    Logu.w("playback", "刷新后台播放通知失败，停止更新：" + t);
                    this.cancel();
                    try {
                        stopSelf();
                    } catch (Throwable ignored) {
                    }
                }
            }
        }, 1000, 1000);
    }

    /**
     * 内容有变化才重建并重发通知。
     *
     * <p>暂停（或缓冲卡住）时 title / 进度 / 按钮全都不变，原先每秒照样 new Builder + 2 个
     * PendingIntent + notify()，后台挂一小时就是 3600 次无意义重渲染。这里先取一份内容快照
     * 比较，没变化直接返回；播放中进度每秒前进，快照必然变化，观感与原来完全一致。
     */
    private void notifyIfChanged() {
        String snapshot = notifySnapshot();
        if (snapshot.equals(lastSnapshot)) return;
        lastSnapshot = snapshot;
        notifyManager.notify(NOTIFICATION_ID, refresh());
    }

    /** 通知内容快照（只读 Activity 的轻量 getter，不构造任何对象树） */
    private String notifySnapshot() {
        PlayerActivity activity = getPlayerActivity();
        if (activity == null) return "";
        return activity.serviceIsPlaying()
                + "|" + activity.serviceTitle()
                + "|" + activity.servicePositionMs()
                + "|" + activity.serviceDurationMs();
    }

    @SuppressLint("UnspecifiedImmutableFlag")
    private android.app.Notification refresh() {
        //每次新建 Builder：本方法会被主线程（onStartCommand）与 Timer 线程并发调用，
        //复用成员 Builder 时两线程交错 setContentTitle/clearActions/addAction 会产出内容撕裂的通知
        NotificationCompat.Builder builder = new NotificationCompat.Builder(this, CHANNEL_ID)
                .setSmallIcon(R.mipmap.icon)
                .setOnlyAlertOnce(true)
                .setOngoing(true)
                .setPriority(NotificationCompat.PRIORITY_LOW);

        PlayerActivity activity = getPlayerActivity();
        boolean playing = activity != null && activity.serviceIsPlaying();
        String title = activity != null ? activity.serviceTitle() : "";

        builder.setContentTitle(title.isEmpty() ? "Re：哔哩终端正在播放" : title);
        if (activity != null) {
            int pos = activity.servicePositionMs();
            int all = activity.serviceDurationMs();
            builder.setContentText(formatTime(pos) + (all > 0 ? " / " + formatTime(all) : ""));
            if (all > 0) builder.setProgress(all, Math.min(Math.max(pos, 0), all), false);
            else builder.setProgress(0, 0, false);
        } else {
            builder.setContentText("");
            builder.setProgress(0, 0, false);
        }

        builder.clearActions();
        builder.addAction(playing ? R.drawable.btn_player_pause : R.drawable.btn_player_play,
                playing ? "暂停" : "播放",
                PendingIntent.getService(this, 0,
                        new Intent(this, PlaybackService.class).setAction(ACTION_TOGGLE),
                        PendingIntent.FLAG_UPDATE_CURRENT));
        builder.addAction(0, "关闭",
                PendingIntent.getService(this, 1,
                        new Intent(this, PlaybackService.class).setAction(ACTION_STOP),
                        PendingIntent.FLAG_UPDATE_CURRENT));

        //点正文把现有任务调回前台（REORDER_TO_FRONT 不新建实例，PlayerActivity 的 onResume 会停掉服务）
        //意图在 onCreate 已建好并缓存，这里不再做 binder IPC
        if (contentIntent != null) {
            builder.setContentIntent(contentIntent);
        }
        return builder.build();
    }

    private static String formatTime(int ms) {
        int totalSec = Math.max(ms, 0) / 1000;
        return String.format(Locale.US, "%d:%02d", totalSec / 60, totalSec % 60);
    }

    @Override
    public void onTaskRemoved(Intent rootIntent) {
        //从最近任务划掉时页面即将销毁，onDestroy 会做最终上报并停服务；这里兜底补一次上报
        PlayerActivity activity = getPlayerActivity();
        if (activity != null) activity.serviceReportNow();
        super.onTaskRemoved(rootIntent);
    }

    @Override
    public void onDestroy() {
        if (updateTimer != null) {
            updateTimer.cancel();
            updateTimer = null;
        }
        sPlayerActivityRef = null;
        super.onDestroy();
    }

    @Nullable
    @Override
    public IBinder onBind(Intent intent) {
        return null;
    }
}
