package com.RobinNotBad.BiliClient.util;

import android.content.Context;
import android.content.SharedPreferences;
import android.os.Build;

import org.json.JSONObject;

import java.util.ArrayDeque;

/**
 * 播放会话哨兵：把"点播放就闪退、却不产生任何崩溃记录"的隐形崩溃变成可见数据。
 *
 * <p>原理：进入播放页时排队写入会话标记，后续按顺序更新阶段和前后台状态，正常销毁时清除。
 * 磁盘操作在后台串行执行，进程若在某笔写入前终止，本地记录可能只保留到上一阶段。
 * 若下次启动时标记仍在，说明上个播放会话没有正常结束：原生崩溃、
 * 被系统低内存回收、被强杀都属于这一类，它们都不会进 Java 的崩溃 handler，
 * 所以在此之前控制台里永远看不到（真实案例：米兔4 每次播放必崩、三条日志零记录）。
 *
 * <p><b>只留本地，不上传。</b>哨兵能看到的信息仅止于"播放页没正常收尾"，
 * 分不清 native 崩溃、被系统回收还是被强杀——这三类在数据上完全同形，拿去做归因只会误导。
 * 因此它只走 logcat + {@link CrashUploader#saveLocal} 本地留档，不进待发队列、不上传；
 * 线上只收有明确 Java 堆栈的崩溃（{@link CrashFilter} 里对哨兵也拦了一道）。
 */
public final class PlayerSentinel {

    private static final String KEY_ACTIVE = "play_sentinel_active";
    private static final String KEY_STAGE = "play_sentinel_stage";
    private static final String KEY_TRAIL = "play_sentinel_trail";
    private static final String KEY_START = "play_sentinel_start";
    private static final String KEY_STREAK = "play_sentinel_streak";
    /** 上次会话结束时页面是否在后台：后台被系统回收属于正常，不应算「播放异常退出」 */
    private static final String KEY_BACKGROUNDED = "play_sentinel_backgrounded";


    /** 轨迹上限，够看清最后几步即可，避免偏好文件无限膨胀 */
    private static final int MAX_TRAIL = 400;

    private static final ArrayDeque<Runnable> DISK_QUEUE = new ArrayDeque<>();
    private static boolean draining;
    private static boolean active;
    private static boolean inBackground;

    private PlayerSentinel() {
    }

    /** 状态转换与入队使用同一把锁，落盘期间不持有这把锁。 */
    private static synchronized void enqueueDisk(Runnable operation) {
        DISK_QUEUE.addLast(operation);
        if (!draining) {
            draining = true;
            CenterThreadPool.run(PlayerSentinel::drainDiskQueue);
        }
    }

    private static void drainDiskQueue() {
        for (;;) {
            Runnable operation;
            synchronized (PlayerSentinel.class) {
                operation = DISK_QUEUE.pollFirst();
                if (operation == null) {
                    draining = false;
                    return;
                }
            }
            try {
                operation.run();
            } catch (Exception e) {
                Logu.e("player_sentinel", "写入播放诊断状态失败: " + e);
            }
        }
    }

    private static SharedPreferences sp() {
        return SharedPreferencesUtil.getSharedPreferences();
    }

    public static synchronized void begin(String firstStage) {
        String stage = firstStage == null || firstStage.isEmpty() ? "进入播放页" : firstStage;
        long startedAt = System.currentTimeMillis();
        active = true;
        inBackground = false;
        LoadStageTracker.get().reset(stage);
        enqueueDisk(() -> sp().edit()
                .putBoolean(KEY_ACTIVE, true)
                .putBoolean(KEY_BACKGROUNDED, false)
                .putLong(KEY_START, startedAt)
                .putString(KEY_STAGE, stage)
                .putString(KEY_TRAIL, stage)
                .commit());
    }

    public static void begin() {
        begin("进入播放页");
    }

    public static synchronized void beginOrContinue(String stage) {
        if (active) stage(stage);
        else begin(stage);
    }

    public static synchronized void stage(String stage) {
        if (!active) return;
        LoadStageTracker.get().stage(stage);
        CrashUploader.setCurrentPage("播放链路:" + stage);
        enqueueDisk(() -> {
            SharedPreferences sp = sp();
            String trail = sp.getString(KEY_TRAIL, "");
            if (trail.length() > MAX_TRAIL) trail = trail.substring(trail.length() - MAX_TRAIL);
            sp.edit().putString(KEY_STAGE, stage).putString(KEY_TRAIL, trail + "→" + stage).commit();
        });
    }

    /** 退到后台后被系统回收通常不属于播放故障。 */
    public static synchronized void markBackgrounded(boolean backgrounded) {
        if (!active || inBackground == backgrounded) return;
        inBackground = backgrounded;
        enqueueDisk(() -> sp().edit().putBoolean(KEY_BACKGROUNDED, backgrounded).commit());
    }

    public static synchronized void finish() {
        active = false;
        enqueueDisk(() -> clearMarker(sp(), 0));
    }

    private static void clearMarker(SharedPreferences sp, int streak) {
        sp.edit()
                .remove(KEY_ACTIVE)
                .remove(KEY_STAGE)
                .remove(KEY_TRAIL)
                .remove(KEY_START)
                .remove(KEY_BACKGROUNDED)
                .putInt(KEY_STREAK, streak)
                .commit();
    }

    /** 启动时先排队读取上次会话，避免晚到的检查清掉本次播放标记。 */
    public static void checkAndReport(Context context) {
        enqueueDisk(() -> readAndReport(context));
    }

    private static void readAndReport(Context context) {
        SharedPreferences sp = sp();
        if (sp == null || !sp.getBoolean(KEY_ACTIVE, false)) return;
        String stage = sp.getString(KEY_STAGE, "");
        String trail = sp.getString(KEY_TRAIL, "");
        long start = sp.getLong(KEY_START, 0);
        int streak = sp.getInt(KEY_STREAK, 0) + 1;
        boolean backgrounded = sp.getBoolean(KEY_BACKGROUNDED, false);
        clearMarker(sp, streak);

        //退到后台后进程被回收不是「播放异常退出」：用户按 Home / 锁屏后系统清后台是常态。
        //只有「听视频」（后台播放是预期行为）才继续当作异常上报
        if (backgrounded && !SharedPreferencesUtil.getBoolean("player_audio_only", false)) {
            Logu.e("player_sentinel", "上次会话在后台被回收，按正常退出处理（不上报）最后阶段=" + stage);
            return;
        }

        //尊重用户的崩溃上报开关：关闭时只留一条 logcat，不落文件也不上传
        if (!CrashReportUtil.isEnabled()) {
            Logu.e("player_sentinel", "上次播放异常结束（上报已关闭）最后阶段=" + stage + " 轨迹=" + trail);
            return;
        }

        final String detail = describe(stage, trail, start, streak);
        Logu.e("player_sentinel", "上次播放异常结束: " + detail);
        CenterThreadPool.run(() -> {
            try {
                Throwable synthetic = new AbnormalExit(detail);
                JSONObject report = CrashUploader.buildReport(context, synthetic, "player-sentinel", trail);
                //此刻还停在启动页，真实位置写死在播放页
                report.put("page", "PlayerActivity");
                //只留本地：不 enqueue、不上传。需要排查时由用户从本地目录导出。
                CrashUploader.saveLocal(report);
                Logu.e("player_sentinel", "仅本地留档，不进待发队列");
            } catch (Throwable t) {
                Logu.e("player_sentinel", "本地留档失败: " + t);
            }
        });
    }

    /** 组装上报消息：把判断根因需要的现场一次带全，免得再来回问用户。 */
    private static String describe(String stage, String trail, long start, int streak) {
        String abi = "";
        try {
            if (Build.VERSION.SDK_INT < 21) abi = Build.CPU_ABI;
            else if (Build.SUPPORTED_ABIS != null && Build.SUPPORTED_ABIS.length > 0) abi = Build.SUPPORTED_ABIS[0];
        } catch (Throwable ignored) {
        }
        long seconds = start > 0 ? (System.currentTimeMillis() - start) / 1000 : -1;
        return "[播放异常退出·无Java堆栈]" +
                " 最后阶段=" + stage +
                " 停留=" + seconds + "s" +
                " 连续=" + streak + "次" +
                " 硬解=" + SharedPreferencesUtil.getBoolean("player_codec", true) +
                " Texture=" + SharedPreferencesUtil.getBoolean("player_display", Build.VERSION.SDK_INT < 26) +
                " 听视频=" + SharedPreferencesUtil.getBoolean("player_audio_only", false) +
                " ABI=" + abi +
                " sdk=" + Build.VERSION.SDK_INT;
    }

    /** 用异常类型区分来源：控制台里按 exception_class 过滤即可只看播放类异常退出 */
    public static final class AbnormalExit extends RuntimeException {
        AbnormalExit(String message) {
            super(message);
        }
    }
}
