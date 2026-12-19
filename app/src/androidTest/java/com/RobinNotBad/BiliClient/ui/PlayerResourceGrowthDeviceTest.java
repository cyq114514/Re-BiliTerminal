package com.RobinNotBad.BiliClient.ui;

import static org.junit.Assert.assertTrue;

import android.app.ActivityManager;
import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;
import android.os.Debug;
import android.os.Handler;
import android.os.Looper;
import android.os.Process;
import android.os.SystemClock;

import androidx.test.core.app.ActivityScenario;
import androidx.test.ext.junit.runners.AndroidJUnit4;
import androidx.test.platform.app.InstrumentationRegistry;

import com.RobinNotBad.BiliClient.activity.player.PlayerActivity;

import java.io.File;
import java.lang.reflect.Field;
import java.util.Map;
import java.util.TreeMap;
import java.util.concurrent.atomic.AtomicLong;

import org.junit.After;
import org.junit.Before;
import org.junit.Test;
import org.junit.runner.RunWith;

/**
 * 诊断测试（UI 卡死与 ANR 专项审计，2026-12-20）：反复进入/退出内置播放页（本地离线素材），
 * 每轮采样进程线程数/线程名、FD 数、Java/Native Heap、PSS、VmRSS/VmSize，并记录主线程最长消息间隔。
 *
 * <p>本测试以打印 DIAG 指标为主（不设严格门禁），用于量化「连续操作后的资源增长趋势」。
 * 需要设备 files 目录下已有离线素材 player-resume-fixture.mp4（CI 的 run-on-device.sh 或本地
 * run-as 注入）。
 */
@RunWith(AndroidJUnit4.class)
public class PlayerResourceGrowthDeviceTest {
    private static final int CYCLES = 6;
    private static final String[] KEYS = {
            "player_display", "player_codec", "player_background", "player_local_resume",
            "player_autolandscape", "ui_landscape", "dev_player_rotate_software", "player_loop"
    };

    private Context context;
    private SharedPreferences prefs;
    private Map<String, ?> previous;
    private final StallMonitor monitor = new StallMonitor();

    @Before
    public void setUp() {
        context = InstrumentationRegistry.getInstrumentation().getTargetContext();
        prefs = context.getSharedPreferences("default", Context.MODE_PRIVATE);
        previous = prefs.getAll();
        assertTrue(prefs.edit().putBoolean("player_display", true)
                .putBoolean("player_codec", false).putBoolean("player_background", false)
                .putBoolean("player_local_resume", false).putBoolean("player_autolandscape", false)
                .putBoolean("ui_landscape", false).putBoolean("dev_player_rotate_software", false)
                .putBoolean("player_loop", false).commit());
    }

    @After
    public void restorePreferences() {
        monitor.stop();
        SharedPreferences.Editor editor = prefs.edit();
        for (String key : KEYS) {
            Object value = previous.get(key);
            if (value instanceof Boolean) editor.putBoolean(key, (Boolean) value);
            else editor.remove(key);
        }
        editor.commit();
    }

    @Test(timeout = 600_000)
    public void repeatedPlayerOpenCloseResourceGrowth() throws Exception {
        File fixture = new File(context.getFilesDir(), "player-resume-fixture.mp4");
        assertTrue("设备没有离线播放器测试素材", fixture.isFile() && fixture.length() > 0);
        Intent intent = new Intent(context, PlayerActivity.class)
                .putExtra("url", fixture.getAbsolutePath())
                .putExtra("title", "资源增长诊断");

        int baseThreads = threadCount();
        int baseFds = fdCount();
        System.out.println("DIAG baseline threads=" + baseThreads + " fds=" + baseFds
                + " heap=" + heapSummary() + " pssKb=" + pssKb()
                + " threadNames=" + threadNames());

        for (int cycle = 1; cycle <= CYCLES; cycle++) {
            monitor.start();
            long started = SystemClock.elapsedRealtime();
            long preparedAt;
            try (ActivityScenario<PlayerActivity> scenario = ActivityScenario.launch(intent)) {
                awaitPrepared(scenario, 15_000);
                preparedAt = SystemClock.elapsedRealtime();
                SystemClock.sleep(1500);
            }
            long closedAt = SystemClock.elapsedRealtime();
            // 原生 release 在 PLAYER_OPS FIFO 里执行；等它和线程回收跑一会儿再采样。
            SystemClock.sleep(1200);
            monitor.stop();
            System.out.println("DIAG cycle=" + cycle
                    + " openToPreparedMs=" + (preparedAt - started)
                    + " activeMs=" + (closedAt - preparedAt)
                    + " threads=" + threadCount()
                    + " fds=" + fdCount()
                    + " heap=" + heapSummary()
                    + " nativeAllocKb=" + Debug.getNativeHeapAllocatedSize() / 1024
                    + " pssKb=" + pssKb()
                    + " vmRssKb=" + procKb("VmRSS")
                    + " vmSizeKb=" + procKb("VmSize")
                    + " maxMainGapMs=" + monitor.maxGapMs.get()
                    + " heartbeats=" + monitor.beats.get()
                    + " gaps>32ms=" + monitor.slow32.get()
                    + " gaps>100ms=" + monitor.slow100.get()
                    + " threadNames=" + threadNames());
        }

        SystemClock.sleep(2000);
        System.out.println("DIAG final threads=" + threadCount() + " fds=" + fdCount()
                + " threadNames=" + threadNames());
    }

    private void awaitPrepared(ActivityScenario<PlayerActivity> scenario, long timeoutMs) {
        long deadline = SystemClock.elapsedRealtime() + timeoutMs;
        do {
            boolean ready = false;
            try {
                boolean[] holder = new boolean[1];
                scenario.onActivity(activity -> {
                    try {
                        Field prepared = PlayerActivity.class.getDeclaredField("isPrepared");
                        prepared.setAccessible(true);
                        holder[0] = prepared.getBoolean(activity);
                    } catch (ReflectiveOperationException e) {
                        throw new AssertionError(e);
                    }
                });
                ready = holder[0];
            } catch (RuntimeException ignored) {
                // 页面可能已退出（准备失败）；继续等超时以便诊断输出仍有结果
            }
            if (ready) return;
            SystemClock.sleep(200);
        } while (SystemClock.elapsedRealtime() < deadline);
        System.out.println("DIAG awaitPrepared timed out after " + timeoutMs + "ms");
    }

    private static int threadCount() {
        return procKb("Threads");
    }

    private static int procKb(String field) {
        for (String line : readSmall("/proc/self/status").split("\n")) {
            if (line.startsWith(field + ":")) {
                String value = line.substring(field.length() + 1).trim().split("\\s+")[0];
                try {
                    return Integer.parseInt(value);
                } catch (NumberFormatException ignored) {
                    return -1;
                }
            }
        }
        return -1;
    }

    private static Map<String, Integer> threadNames() {
        Map<String, Integer> counts = new TreeMap<>();
        String[] tasks = new File("/proc/self/task").list();
        if (tasks == null) return counts;
        for (String task : tasks) {
            String name = readSmall("/proc/self/task/" + task + "/comm").trim();
            if (name.isEmpty()) continue;
            String key = name.replaceAll("#\\d+", "#N").replaceAll("pool-\\d+-", "pool-N-");
            counts.merge(key, 1, Integer::sum);
        }
        return counts;
    }

    private static int fdCount() {
        String[] fds = new File("/proc/self/fd").list();
        return fds == null ? -1 : fds.length;
    }

    private static String heapSummary() {
        Runtime rt = Runtime.getRuntime();
        return "{usedKb=" + (rt.totalMemory() - rt.freeMemory()) / 1024
                + ",totalKb=" + rt.totalMemory() / 1024 + ",maxKb=" + rt.maxMemory() / 1024 + "}";
    }

    private static int pssKb() {
        try {
            ActivityManager am = (ActivityManager) InstrumentationRegistry.getInstrumentation()
                    .getTargetContext().getSystemService(Context.ACTIVITY_SERVICE);
            if (am == null) return -1;
            Debug.MemoryInfo[] infos = am.getProcessMemoryInfo(new int[]{Process.myPid()});
            return infos == null || infos.length == 0 ? -1 : infos[0].getTotalPss();
        } catch (Throwable t) {
            return -1;
        }
    }

    private static String readSmall(String path) {
        try {
            java.io.FileInputStream in = new java.io.FileInputStream(path);
            try {
                byte[] buffer = new byte[4096];
                int n = in.read(buffer);
                return n <= 0 ? "" : new String(buffer, 0, n, java.nio.charset.StandardCharsets.US_ASCII);
            } finally {
                in.close();
            }
        } catch (Throwable t) {
            return "";
        }
    }

    /** 主线程心跳探针：每 16ms 向主线程 Handler 投递一条消息，统计消息循环被阻塞的最长间隔。 */
    private static final class StallMonitor {
        final AtomicLong maxGapMs = new AtomicLong();
        final AtomicLong beats = new AtomicLong();
        final AtomicLong slow32 = new AtomicLong();
        final AtomicLong slow100 = new AtomicLong();
        private final Handler main = new Handler(Looper.getMainLooper());
        private final Runnable beat = this::onBeat;
        private volatile boolean running;
        private long lastBeatMs;

        private void onBeat() {
            if (!running) return;
            long now = SystemClock.uptimeMillis();
            if (lastBeatMs != 0) {
                long gap = now - lastBeatMs;
                maxGapMs.accumulateAndGet(gap, Math::max);
                if (gap > 32) slow32.incrementAndGet();
                if (gap > 100) slow100.incrementAndGet();
            }
            beats.incrementAndGet();
            lastBeatMs = now;
            main.postDelayed(beat, 16);
        }

        void start() {
            maxGapMs.set(0);
            beats.set(0);
            slow32.set(0);
            slow100.set(0);
            lastBeatMs = 0;
            running = true;
            main.post(this::begin);
        }

        private void begin() {
            if (!running) return;
            lastBeatMs = SystemClock.uptimeMillis();
            main.postDelayed(beat, 16);
        }

        void stop() {
            running = false;
            main.removeCallbacks(beat);
        }
    }
}