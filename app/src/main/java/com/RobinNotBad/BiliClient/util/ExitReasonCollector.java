package com.RobinNotBad.BiliClient.util;

import android.app.ActivityManager;
import android.app.ApplicationExitInfo;
import android.content.Context;
import android.os.Build;


import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/** Counts local Android 11+ native crashes and ANRs. No raw trace, exit message or process name is stored. */
public final class ExitReasonCollector {

    /** 上次采集到的最新时间戳，避免同一条记录每次启动都重报 */
    private static final String KEY_LAST_TS = "exit_reason_last_ts";

    /** trace 读取上限：原始最多 128KB，写进上报再截到 12000 字符（stacktrace 列上限 32000） */
    private static final int MAX_TRACE_CHARS = 12000;
    private static final Pattern ANR_MAIN_THREAD = Pattern.compile("(?m)^\"main\"[^\\r\\n]*\\btid=1\\b");

    private ExitReasonCollector() {
    }

    /** 冷启动时调用（后台线程）。任何异常都不外抛 */
    public static void collect(Context context) {
        if (Build.VERSION.SDK_INT < 30) {
            CrashTrace.log("退出原因: 系统低于 Android 11，跳过");
            return;
        }
        try {
            ActivityManager manager = (ActivityManager) context.getSystemService(Context.ACTIVITY_SERVICE);
            if (manager == null) return;
            List<ApplicationExitInfo> list =
                    manager.getHistoricalProcessExitReasons(context.getPackageName(), 0, 8);
            if (list == null || list.isEmpty()) return;

            long lastTs = SharedPreferencesUtil.getLong(KEY_LAST_TS, 0);
            long newest = lastTs;
            //同一次采集里系统历史偶发重复条目：按 (时间, 原因, 进程) 去重，避免同一事件报两遍
            Set<String> seen = new HashSet<>();
            for (ApplicationExitInfo info : list) {
                long ts = info.getTimestamp();
                if (ts <= lastTs) continue;

                int reason = info.getReason();
                String processName = info.getProcessName();
                if (!seen.add(ts + "|" + reason + "|" + processName)) continue;
                if (ts > newest) newest = ts;

                //Java 崩溃已经由 ErrorCatch 报过，这里跳过避免双份；
                //用户主动退出/划掉任务、权限变更属于正常行为，不报
                if (reason == ApplicationExitInfo.REASON_CRASH
                        || reason == ApplicationExitInfo.REASON_EXIT_SELF
                        || reason == ApplicationExitInfo.REASON_USER_REQUESTED
                        || reason == ApplicationExitInfo.REASON_PERMISSION_CHANGE) {
                    continue;
                }

                //崩溃页 :crash 进程的退出不报：我们自己 killProcess 结束它，属于正常收尾
                if (processName != null && processName.contains(":crash")) continue;

                //只保留真正能当"崩溃线索"的原因：native 崩溃、ANR、初始化失败。
                //内存回收（lmk）、冻结（freezer）、资源占用过高（resource）都是系统在内存压力下的
                //常规操作，没有代码线索——按"只报最重要的崩溃"的口径，它们连本地记录都不再生成
                //（真 OOM 会以 java.lang.OutOfMemoryError 走 Java 崩溃链路，那条仍然上报）
                String type = typeOf(reason);
                if (type == null) {
                    CrashTrace.log("退出原因: 跳过非崩溃类 reason=" + reason);
                    continue;
                }

                // Store only category and time. Do not collect platform descriptions or traces.
                CrashStats.record(type, ts);
            }
            //水位用 commit 同步落盘：进程可能在启动早期被杀，apply 丢失会让同一批退出记录
            //下次冷启动再报一遍（apply 的异步落盘是设计隐患）。
            if (newest > lastTs) {
                try {
                    SharedPreferencesUtil.sharedPreferences.edit().putLong(KEY_LAST_TS, newest).commit();
                } catch (Throwable t) {
                    SharedPreferencesUtil.putLong(KEY_LAST_TS, newest);
                }
            }
        } catch (Throwable t) {
            CrashTrace.log("退出原因: 读取失败 " + t.getClass().getSimpleName());
        }
    }

    /**
     * 只保留能当"崩溃线索"的原因，其余返回 null 跳过。
     *
     * <p>保留：原生崩溃、ANR、进程初始化失败——这三类要么有代码关联，要么用户能直接感知。
     * <p>跳过：
     * <ul>
     *   <li>{@code REASON_SIGNALED}：我们自己崩溃后就是 killProcess(SIGKILL) 收尾，每崩一次就会多一条；</li>
     *   <li>{@code REASON_OTHER}：用户划掉任务、系统清理等正常场景；</li>
     *   <li>{@code REASON_LOW_MEMORY} / {@code REASON_FREEZER} / {@code REASON_EXCESSIVE_RESOURCE_USAGE}：
     *       系统内存压力下的常规回收，没有代码线索（真 OOM 会走 Java 崩溃链路）。</li>
     * </ul>
     */
    private static String typeOf(int reason) {
        switch (reason) {
            case ApplicationExitInfo.REASON_CRASH_NATIVE:
                return "native";
            case ApplicationExitInfo.REASON_ANR:
                return "anr";
            case ApplicationExitInfo.REASON_INITIALIZATION_FAILURE:
                return "init-failure";
            default:
                return null;
        }
    }

    static String limitAnrTrace(String trace) {
        if (trace.length() <= MAX_TRACE_CHARS) return trace;
        Matcher main = ANR_MAIN_THREAD.matcher(trace);
        if (!main.find() || main.start() <= MAX_TRACE_CHARS / 2) return cut(trace, MAX_TRACE_CHARS);
        // 部分 ROM 先写长篇 ART 统计。保留开头的退出原因，给主线程阻塞现场留出上报预算。
        return cut(trace.substring(0, 2048) + "\n...[优先保留主线程]\n" + trace.substring(main.start()),
                MAX_TRACE_CHARS);
    }

    private static String cut(String text, int max) {
        if (text == null) return "";
        return text.length() <= max ? text : text.substring(0, max) + "\n...[trace 已截断]";
    }
}
