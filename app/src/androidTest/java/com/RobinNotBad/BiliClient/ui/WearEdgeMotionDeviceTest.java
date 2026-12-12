package com.RobinNotBad.BiliClient.ui;

import android.app.Instrumentation;
import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;
import android.graphics.Rect;
import android.os.Bundle;
import android.os.Handler;
import android.os.HandlerThread;
import android.os.SystemClock;
import android.view.FrameMetrics;
import android.view.View;
import android.view.Window;

import androidx.recyclerview.widget.LinearLayoutManager;
import androidx.recyclerview.widget.RecyclerView;
import androidx.test.core.app.ActivityScenario;
import androidx.test.ext.junit.runners.AndroidJUnit4;
import androidx.test.platform.app.InstrumentationRegistry;
import androidx.test.uiautomator.UiDevice;

import com.RobinNotBad.BiliClient.activity.video.RecommendActivity;
import com.RobinNotBad.BiliClient.adapter.video.VideoCardAdapter;
import com.RobinNotBad.BiliClient.model.VideoCard;
import com.RobinNotBad.BiliClient.util.SharedPreferencesUtil;

import org.junit.Test;
import org.junit.runner.RunWith;

import java.io.File;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Locale;
import java.util.concurrent.ConcurrentLinkedQueue;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;

import static org.junit.Assert.*;
import static org.junit.Assume.assumeTrue;

@RunWith(AndroidJUnit4.class)
public class WearEdgeMotionDeviceTest {
    private final Instrumentation instrumentation = InstrumentationRegistry.getInstrumentation();

    @Test(timeout = 120000)
    public void recommendationScrollClickReuseAndMotionOff() throws Exception {
        Context context = instrumentation.getTargetContext();
        Bundle arguments = InstrumentationRegistry.getArguments();
        boolean round = context.getResources().getConfiguration().isScreenRound();
        // 仅显式选中的独立测试模拟器运行，不改日常仪器化任务或用户设备偏好。
        assumeTrue(arguments.containsKey("shape"));
        assertEquals(arguments.getString("shape"), round ? "round" : "square");

        SharedPreferences prefs = context.getSharedPreferences("default", Context.MODE_PRIVATE);
        prefs.edit().putBoolean("setup", true)
                .putBoolean("crash_report_enable", false).putBoolean("crash_report_asked", true)
                .putBoolean("crash_report_notice_121", true).putBoolean("usage_stats_enable", false)
                .putInt("tutorial_ver_recommend", 999)
                .putBoolean("player_ui_round", round)
                .putBoolean(SharedPreferencesUtil.RECOMMEND_EDGE_MOTION, false)
                .putBoolean(SharedPreferencesUtil.DISABLE_ANIMATION, false).commit();
        UiDevice device = UiDevice.getInstance(instrumentation);
        device.wakeUp();
        List<VideoCard> rows = new ArrayList<>();
        for (int i = 0; i < 32; i++) {
            rows.add(new VideoCard("推荐视频 " + (i + 1) + " · 界面测试",
                    "测试 UP 主", "1.2 万播放", "", 10000 + i, ""));
        }

        try (ActivityScenario<RecommendActivity> scenario =
                     ActivityScenario.launch(new Intent(context, RecommendActivity.class))) {
            // 等真实首刷结束再换测试数据，避免异步推荐覆盖样例，也不要录到实际推荐。
            AtomicBoolean ready = new AtomicBoolean(false);
            long deadline = SystemClock.uptimeMillis() + 30000;
            scenario.onActivity(a -> {
                a.setOnLoadMoreListener(null);
                a.setOnRefreshListener(null);
            });
            do {
                scenario.onActivity(a -> ready.set(a.hasWindowFocus()
                        && !a.swipeRefreshLayout.isRefreshing()
                        && (a.recyclerView.getAdapter() != null
                            || (a.emptyView != null && a.emptyView.getVisibility() == View.VISIBLE))));
                if (!ready.get()) SystemClock.sleep(150);
            } while (!ready.get() && SystemClock.uptimeMillis() < deadline);
            assertTrue("推荐页应取得窗口焦点，且首次加载已结束", ready.get());
            scenario.onActivity(a -> {
                a.setAdapter(new VideoCardAdapter(a, rows));
                a.hideEmptyView();
                a.setBottom(true);
            });
            settle();
            placeAtEdge(scenario);
            assertAllIdentity(scenario);
            capture(device, context, round ? "round-off" : "square-off");
            measure(scenario, "off", round);

            scenario.onActivity(a -> prefs.edit()
                    .putBoolean(SharedPreferencesUtil.RECOMMEND_EDGE_MOTION, true).commit());
            placeCard(scenario, false);
            scenario.onActivity(a -> {
                RecyclerView.LayoutManager layout = a.recyclerView.getLayoutManager();
                View center = layout.findViewByPosition(6);
                assertNotNull("居中时应能找到目标卡片", center);
                assertEquals(1f, center.getScaleX(), 0.001f);
                assertEquals(1f, center.getAlpha(), 0.001f);
            });
            placeAtEdge(scenario);

            AtomicReference<Rect> point = new AtomicReference<>();
            AtomicInteger taps = new AtomicInteger();
            AtomicInteger longs = new AtomicInteger();
            scenario.onActivity(a -> {
                RecyclerView list = a.recyclerView;
                View edge = null;
                for (int i = 0; i < list.getChildCount(); i++) {
                    View child = list.getChildAt(i);
                    Rect visible = new Rect();
                    if (child.getAlpha() < 0.99f && child.getScaleX() < 0.999f
                            && child.getGlobalVisibleRect(visible) && visible.height() > 8) {
                        assertTrue(child.getScaleX() >= (round ? 0.90f : 0.95f) - 0.001f);
                        assertTrue(child.getAlpha() >= (round ? 0.55f : 0.70f) - 0.001f);
                        edge = child;
                        break;
                    }
                }
                assertNotNull("边缘卡片应随位置缩放并复合透明度", edge);
                Rect hit = new Rect();
                assertTrue(edge.getGlobalVisibleRect(hit));
                point.set(hit);
                edge.setOnClickListener(v -> taps.incrementAndGet());
                edge.setOnLongClickListener(v -> { longs.incrementAndGet(); return true; });
            });
            capture(device, context, round ? "round-on" : "square-on");
            Rect hit = point.get();
            assertTrue(device.click(hit.centerX(), hit.centerY()));
            settle();
            assertEquals("缩放后的实际边缘点击应落在卡片上", 1, taps.get());
            assertTrue(device.swipe(hit.centerX(), hit.centerY(), hit.centerX(), hit.centerY(), 155));
            settle();
            assertEquals("边缘长按仍可触发", 1, longs.get());
            measure(scenario, "on", round);

            // 快进和逆向返回后，居中/首部条目不能残留 edge 变换。
            scenario.onActivity(a -> a.recyclerView.scrollToPosition(21));
            settle();
            scenario.onActivity(a -> ((LinearLayoutManager) a.recyclerView.getLayoutManager())
                    .scrollToPositionWithOffset(0, 0));
            AtomicBoolean firstRestored = new AtomicBoolean(false);
            for (int attempt = 0; attempt < 8 && !firstRestored.get(); attempt++) {
                settle();
                scenario.onActivity(a -> {
                    View first = a.recyclerView.getLayoutManager().findViewByPosition(0);
                    firstRestored.set(first != null && !a.recyclerView.canScrollVertically(-1)
                            && Math.abs(first.getScaleX() - 1f) < 0.001f
                            && Math.abs(first.getAlpha() - 1f) < 0.001f);
                });
            }
            assertTrue("回到列表的真实起点后，首卡应恢复原样", firstRestored.get());
            placeAtEdge(scenario);
            scenario.onActivity(a -> prefs.edit().putBoolean(SharedPreferencesUtil.DISABLE_ANIMATION, true).commit());
            settle();
            assertAllIdentity(scenario);
            measure(scenario, "off-after", round);
        } finally {
            prefs.edit().putBoolean(SharedPreferencesUtil.RECOMMEND_EDGE_MOTION, false)
                    .putBoolean(SharedPreferencesUtil.DISABLE_ANIMATION, false).commit();
        }
    }

    private void placeAtEdge(ActivityScenario<RecommendActivity> scenario) {
        placeCard(scenario, true);
    }

    private void placeCard(ActivityScenario<RecommendActivity> scenario, boolean edge) {
        scenario.onActivity(a -> {
            RecyclerView list = a.recyclerView;
            View item = list.getChildAt(0);
            assertNotNull(item);
            LinearLayoutManager layout = (LinearLayoutManager) list.getLayoutManager();
            int top = list.getClipToPadding() ? list.getPaddingTop() : 0;
            int bottom = list.getHeight() - (list.getClipToPadding() ? list.getPaddingBottom() : 0);
            int center = edge ? top + 9 : (top + bottom) / 2;
            layout.scrollToPositionWithOffset(6, center - item.getHeight() / 2 - list.getPaddingTop());
        });
        settle();
    }

    private void assertAllIdentity(ActivityScenario<RecommendActivity> scenario) {
        scenario.onActivity(a -> {
            assertTrue(a.recyclerView.getChildCount() > 0);
            for (int i = 0; i < a.recyclerView.getChildCount(); i++) {
                View child = a.recyclerView.getChildAt(i);
                assertEquals(1f, child.getScaleX(), 0.001f);
                assertEquals(1f, child.getAlpha(), 0.001f);
            }
        });
    }

    private void settle() {
        SystemClock.sleep(220);
        instrumentation.waitForIdleSync();
    }

    private void capture(UiDevice device, Context context, String label) {
        File directory = new File(context.getExternalFilesDir(null), "wear-edge");
        assertTrue(directory.isDirectory() || directory.mkdirs());
        assertTrue(device.takeScreenshot(new File(directory, label + ".png")));
    }

    private void measure(ActivityScenario<RecommendActivity> scenario, String mode, boolean round) {
        ConcurrentLinkedQueue<Long> samples = new ConcurrentLinkedQueue<>();
        HandlerThread thread = new HandlerThread("wear-edge-metrics");
        thread.start();
        Window.OnFrameMetricsAvailableListener listener = (w, metrics, dropped) -> {
            long duration = metrics.getMetric(FrameMetrics.TOTAL_DURATION);
            if (duration > 0) samples.add(duration);
        };
        try {
            placeAtEdge(scenario);
            scenario.onActivity(a -> a.getWindow().addOnFrameMetricsAvailableListener(listener,
                    new Handler(thread.getLooper())));
            for (int i = 0; i < 32; i++) {
                int dy = i < 16 ? 12 : -12;
                scenario.onActivity(a -> a.recyclerView.scrollBy(0, dy));
                SystemClock.sleep(20);
            }
            settle();
            scenario.onActivity(a -> a.getWindow().removeOnFrameMetricsAvailableListener(listener));
            List<Long> sorted = new ArrayList<>(samples);
            Collections.sort(sorted);
            float p95 = sorted.isEmpty() ? -1f : sorted.get((int) Math.ceil(sorted.size() * 0.95) - 1) / 1_000_000f;
            Bundle report = new Bundle();
            report.putString("stream", String.format(Locale.US,
                    "\nEDGE_METRIC shape=%s mode=%s frames=%d p95_ms=%.2f\n",
                    round ? "round" : "square", mode, sorted.size(), p95));
            instrumentation.sendStatus(2, report);
        } finally {
            thread.quitSafely();
        }
    }
}
