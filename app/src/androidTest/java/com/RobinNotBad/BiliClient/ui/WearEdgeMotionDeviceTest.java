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
import android.view.accessibility.AccessibilityNodeInfo;
import android.widget.SeekBar;

import androidx.recyclerview.widget.LinearLayoutManager;
import androidx.recyclerview.widget.RecyclerView;
import androidx.test.core.app.ActivityScenario;
import androidx.test.ext.junit.runners.AndroidJUnit4;
import androidx.test.platform.app.InstrumentationRegistry;
import androidx.test.uiautomator.UiDevice;

import com.RobinNotBad.BiliClient.R;
import com.RobinNotBad.BiliClient.activity.settings.SettingUIActivity;
import com.RobinNotBad.BiliClient.activity.video.local.DownloadListActivity;
import com.RobinNotBad.BiliClient.activity.video.RecommendActivity;
import com.RobinNotBad.BiliClient.adapter.video.VideoCardAdapter;
import com.RobinNotBad.BiliClient.adapter.video.DownloadAdapter;
import com.RobinNotBad.BiliClient.model.DownloadSection;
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
                .putBoolean("crash_report_enabled_v2", false).putBoolean("crash_report_notice_v2", true)
                .putBoolean("crash_report_notice_121", true).putBoolean("usage_stats_enabled_v2", false)
                .putInt("tutorial_ver_recommend", 999)
                .putBoolean("player_ui_round", round)
                .putBoolean(SharedPreferencesUtil.LIST_EDGE_MOTION, false)
                .remove(SharedPreferencesUtil.LIST_EDGE_SCALE).remove(SharedPreferencesUtil.LIST_EDGE_FADE)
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
            long start = SystemClock.uptimeMillis();
            StringBuilder timeline = new StringBuilder();
            AtomicReference<String> last = new AtomicReference<>();
            long deadline = start + 30000;
            scenario.onActivity(a -> {
                a.setOnLoadMoreListener(null);
                a.setOnRefreshListener(null);
            });
            do {
                scenario.onActivity(a -> {
                    boolean focused = a.hasWindowFocus();
                    boolean refreshing = a.swipeRefreshLayout.isRefreshing();
                    boolean adapter = a.recyclerView.getAdapter() != null;
                    boolean empty = a.emptyView != null && a.emptyView.getVisibility() == View.VISIBLE;
                    String state = " focus=" + focused + " refresh=" + refreshing
                            + " adapter=" + adapter + " empty=" + empty;
                    if (!state.equals(last.getAndSet(state))) {
                        timeline.append(" t=").append(SystemClock.uptimeMillis() - start).append(state);
                    }
                    ready.set(focused && !refreshing && (adapter || empty));
                });
                if (!ready.get()) SystemClock.sleep(150);
            } while (!ready.get() && SystemClock.uptimeMillis() < deadline);
            android.util.Log.i("WearProbe", "feed" + timeline);
            assertTrue("推荐页应取得窗口焦点，且首次加载已结束" + timeline, ready.get());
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
                    .putBoolean(SharedPreferencesUtil.LIST_EDGE_MOTION, true).commit());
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

            scenario.onActivity(a -> prefs.edit()
                    .putInt(SharedPreferencesUtil.LIST_EDGE_SCALE, 0)
                    .putInt(SharedPreferencesUtil.LIST_EDGE_FADE, 0).commit());
            settle();
            assertAllIdentity(scenario);
            scenario.onActivity(a -> prefs.edit()
                    .putInt(SharedPreferencesUtil.LIST_EDGE_SCALE, 20)
                    .putInt(SharedPreferencesUtil.LIST_EDGE_FADE, 0).commit());
            placeAtEdge(scenario);
            scenario.onActivity(a -> {
                boolean shrunk = false;
                for (int i = 0; i < a.recyclerView.getChildCount(); i++) {
                    View child = a.recyclerView.getChildAt(i);
                    assertEquals(1f, child.getAlpha(), 0.001f);
                    shrunk |= child.getScaleX() < 0.90f;
                }
                assertTrue("调高缩小幅度单独生效", shrunk);
            });
            scenario.onActivity(a -> prefs.edit()
                    .remove(SharedPreferencesUtil.LIST_EDGE_SCALE)
                    .remove(SharedPreferencesUtil.LIST_EDGE_FADE).commit());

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
            prefs.edit().putBoolean(SharedPreferencesUtil.LIST_EDGE_MOTION, false)
                .remove(SharedPreferencesUtil.LIST_EDGE_SCALE).remove(SharedPreferencesUtil.LIST_EDGE_FADE)
                    .putBoolean(SharedPreferencesUtil.DISABLE_ANIMATION, false).commit();
        }
    }

    @Test(timeout = 120000)
    public void edgeSettingsApplyToDownloadOutsideRecommendation() {
        Context context = instrumentation.getTargetContext();
        Bundle arguments = InstrumentationRegistry.getArguments();
        assumeTrue(arguments.containsKey("shape"));
        SharedPreferences prefs = context.getSharedPreferences("default", Context.MODE_PRIVATE);
        prefs.edit().putBoolean("setup", true).putBoolean("crash_report_notice_v2", true)
                .putBoolean("crash_report_notice_121", true)
                .putBoolean(SharedPreferencesUtil.LIST_EDGE_MOTION, false)
                .putBoolean(SharedPreferencesUtil.DISABLE_ANIMATION, false)
                .remove(SharedPreferencesUtil.LIST_EDGE_SCALE).remove(SharedPreferencesUtil.LIST_EDGE_FADE)
                .commit();
        try {
            try (ActivityScenario<SettingUIActivity> settings = ActivityScenario.launch(SettingUIActivity.class)) {
                AtomicBoolean ready = new AtomicBoolean(false);
                long until = SystemClock.uptimeMillis() + 25000;
                do {
                    settings.onActivity(a -> ready.set(a.hasWindowFocus()
                            && a.findViewById(R.id.switch_list_edge_motion) != null));
                    if (!ready.get()) SystemClock.sleep(150);
                } while (!ready.get() && SystemClock.uptimeMillis() < until);
                assertTrue("界面设置应加载完成", ready.get());
                settings.onActivity(a -> {
                    View toggle = a.findViewById(R.id.switch_list_edge_motion);
                    SeekBar scale = a.findViewById(R.id.list_edge_scale_slider);
                    SeekBar fade = a.findViewById(R.id.list_edge_fade_slider);
                    assertFalse(scale.isEnabled());
                    toggle.performClick();
                    assertTrue(scale.isEnabled() && fade.isEnabled());
                    setSliderThroughAccessibility(scale, 20);
                    setSliderThroughAccessibility(fade, 0);
                });
            }
            assertTrue(prefs.getBoolean(SharedPreferencesUtil.LIST_EDGE_MOTION, false));
            assertEquals(20, prefs.getInt(SharedPreferencesUtil.LIST_EDGE_SCALE, -1));
            assertEquals(0, prefs.getInt(SharedPreferencesUtil.LIST_EDGE_FADE, -1));

            try (ActivityScenario<DownloadListActivity> downloads = ActivityScenario.launch(DownloadListActivity.class)) {
                AtomicBoolean ready = new AtomicBoolean(false);
                long until = SystemClock.uptimeMillis() + 25000;
                do {
                    downloads.onActivity(a -> ready.set(a.hasWindowFocus()
                            && !a.swipeRefreshLayout.isRefreshing()
                            && (a.recyclerView.getAdapter() != null
                                || (a.emptyView != null && a.emptyView.getVisibility() == View.VISIBLE))));
                    if (!ready.get()) SystemClock.sleep(150);
                } while (!ready.get() && SystemClock.uptimeMillis() < until);
                assertTrue("下载页本地列表应加载完成", ready.get());
                ArrayList<DownloadSection> fixture = new ArrayList<>();
                for (int i = 0; i < 20; i++) {
                    DownloadSection row = new DownloadSection();
                    row.id = 12000 + i;
                    row.name_short = "离线下载样例 " + i;
                    row.state = "none";
                    fixture.add(row);
                }
                downloads.onActivity(a -> {
                    a.setOnLoadMoreListener(null);
                    a.setAdapter(new DownloadAdapter(a, fixture));
                    a.hideEmptyView();
                    a.setBottom(true);
                });
                settle();
                downloads.onActivity(a -> a.recyclerView.scrollToPosition(6));
                settle();
                AtomicBoolean shrunk = new AtomicBoolean(false);
                StringBuilder observed = new StringBuilder();
                for (int step = 0; step < 24 && !shrunk.get(); step++) {
                    downloads.onActivity(a -> a.recyclerView.scrollBy(0, 12));
                    SystemClock.sleep(80);
                    downloads.onActivity(a -> {
                        RecyclerView list = a.recyclerView;
                        assertNotNull(list.getTag(R.id.wear_edge_cards_controller));
                        float lowest = 1f;
                        for (int i = 0; i < list.getChildCount(); i++) {
                            View row = list.getChildAt(i);
                            assertEquals(1f, row.getAlpha(), 0.001f);
                            lowest = Math.min(lowest, row.getScaleX());
                        }
                        observed.append(lowest).append(',');
                        shrunk.set(lowest < 0.98f);
                    });
                }
                assertTrue("相同缩小值应在下载页滚动时生效；实测：" + observed, shrunk.get());
            }
        } finally {
            prefs.edit().putBoolean(SharedPreferencesUtil.LIST_EDGE_MOTION, false)
                    .remove(SharedPreferencesUtil.LIST_EDGE_SCALE).remove(SharedPreferencesUtil.LIST_EDGE_FADE)
                    .commit();
        }
    }

    private void setSliderThroughAccessibility(SeekBar slider, int strength) {
        Bundle value = new Bundle();
        value.putFloat(AccessibilityNodeInfo.ACTION_ARGUMENT_PROGRESS_VALUE, strength);
        assertTrue(slider.performAccessibilityAction(
                AccessibilityNodeInfo.AccessibilityAction.ACTION_SET_PROGRESS.getId(), value));
    }

    private void placeAtEdge(ActivityScenario<RecommendActivity> scenario) {
        placeCard(scenario, true);
    }

    private void placeCard(ActivityScenario<RecommendActivity> scenario, boolean edge) {
        scenario.onActivity(a -> positionCard(a.recyclerView, edge));
        settle();
    }

    private void positionCard(RecyclerView list, boolean edge) {
        View item = list.getChildAt(0);
        assertNotNull(item);
        LinearLayoutManager layout = (LinearLayoutManager) list.getLayoutManager();
        int top = list.getClipToPadding() ? list.getPaddingTop() : 0;
        int bottom = list.getHeight() - (list.getClipToPadding() ? list.getPaddingBottom() : 0);
        int center = edge ? top + 9 : (top + bottom) / 2;
        layout.scrollToPositionWithOffset(6, center - item.getHeight() / 2 - list.getPaddingTop());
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
