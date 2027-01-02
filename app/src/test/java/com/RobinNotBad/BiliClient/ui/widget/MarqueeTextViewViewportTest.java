package com.RobinNotBad.BiliClient.ui.widget;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertTrue;

import android.app.Activity;
import android.app.Application;
import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;
import android.graphics.Rect;
import android.os.Looper;
import android.text.TextUtils;
import android.view.View;
import android.view.ViewGroup;
import android.widget.ScrollView;
import android.widget.TextView;

import androidx.test.core.app.ApplicationProvider;

import com.RobinNotBad.BiliClient.BiliTerminal;
import com.RobinNotBad.BiliClient.R;
import com.RobinNotBad.BiliClient.activity.settings.AboutActivity;
import com.RobinNotBad.BiliClient.util.CenterThreadPool;
import com.RobinNotBad.BiliClient.util.SharedPreferencesUtil;

import org.junit.After;
import org.junit.Before;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.Robolectric;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.Shadows;
import org.robolectric.android.controller.ActivityController;
import org.robolectric.annotation.Config;
import org.robolectric.annotation.GraphicsMode;
import org.robolectric.annotation.Implementation;
import org.robolectric.annotation.Implements;

import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.util.ArrayList;
import java.util.List;

/**
 * 关于页跑马灯可见性回归。这里只验证 UI 状态，不证明特定设备的 Activity 延迟原因。
 */
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@RunWith(RobolectricTestRunner.class)
@Config(sdk = 33, application = Application.class, qualifiers = "w411dp-h731dp-420dpi",
        shadows = MarqueeTextViewViewportTest.Offline.class)
public class MarqueeTextViewViewportTest {

    @Implements(value = CenterThreadPool.class, isInAndroidSdk = false)
    public static class Offline {
        @Implementation
        protected static void run(Runnable networkOrDatabaseJob) {
            // 离线回归：只验证页面视图与跑马灯行为，不触发网络线程。
        }
    }

    private Context previousContext;
    private SharedPreferences previousPrefs;
    private SharedPreferences prefs;
    private boolean previousDpiForced;

    @Before
    public void setUp() {
        previousDpiForced = BiliTerminal.DPI_FORCE_CHANGE;
        previousContext = BiliTerminal.context;
        previousPrefs = SharedPreferencesUtil.sharedPreferences;
        Context app = ApplicationProvider.getApplicationContext();
        BiliTerminal.context = app;
        prefs = app.getSharedPreferences("test_marquee_viewport", Context.MODE_PRIVATE);
        prefs.edit().clear()
                .putBoolean("marquee_enable", true)
                .putBoolean(SharedPreferencesUtil.ASYNC_INFLATE_ENABLE, false)
                .putBoolean("crash_report_enabled_v2", false)
                .putBoolean("crash_report_notice_v2", true)
                .putBoolean("disclaimer_shown", true)
                .putBoolean("night_reminder_enable", false)
                .putBoolean("developer", true)
                .commit();
        SharedPreferencesUtil.sharedPreferences = prefs;
    }

    @After
    public void tearDown() {
        prefs.edit().clear().commit();
        BiliTerminal.DPI_FORCE_CHANGE = previousDpiForced;
        SharedPreferencesUtil.sharedPreferences = previousPrefs;
        BiliTerminal.context = previousContext;
    }

    @Test
    public void aboutPageAtHighScaleDoesNotStartOffScreenMarqueesAndStartsWhenScrolledIntoView() throws Exception {
        prefs.edit().putFloat("dpi", 1.8f).commit();
        BiliTerminal.DPI_FORCE_CHANGE = true;

        Intent intent = new Intent(BiliTerminal.context, AboutActivity.class);
        try (ActivityController<AboutActivity> controller = Robolectric.buildActivity(AboutActivity.class, intent).setup()) {
            AboutActivity about = controller.get();
            Shadows.shadowOf(Looper.getMainLooper()).idle();
            // 模拟窗口获得焦点（首次打开及从子页面返回关于页时系统都会分发）
            about.getWindow().getDecorView().dispatchWindowFocusChanged(true);
            Shadows.shadowOf(Looper.getMainLooper()).idle();

            ScrollView scroll = about.findViewById(R.id.scrollView);
            assertNotNull("关于页应已完成布局加载", scroll);
            MarqueeTextView jankDesc = about.findViewById(R.id.jankDesc);
            assertNotNull("关于页应包含 jankDesc 跑马灯", jankDesc);

            List<MarqueeTextView> all = new ArrayList<>();
            collectMarquees(about.getWindow().getDecorView(), all);
            assertTrue("关于页应存在多个 MarqueeTextView", all.size() >= 10);

            List<String> offScreenActive = new ArrayList<>();
            for (MarqueeTextView tv : all) {
                Rect r = new Rect();
                boolean inViewport = tv.getGlobalVisibleRect(r) && !r.isEmpty();
                if (!inViewport && (tv.isSelected() || isMarqueeActive(tv))) {
                    String name = tv.getId() == View.NO_ID ? "no-id" : tv.getResources().getResourceEntryName(tv.getId());
                    offScreenActive.add(name + "(selected=" + tv.isSelected() + ",marqueeActive=" + isMarqueeActive(tv) + ")");
                }
            }
            assertTrue("滚出视口的 MarqueeTextView 不得启动跑马灯或保持 selected：" + offScreenActive,
                    offScreenActive.isEmpty());

            // 确认 jankDesc 在初始顶部位置确实在视口之外且未运行跑马灯
            Rect before = new Rect();
            assertFalse("180% 缩放下初始顶部时 jankDesc 应在视口之外",
                    jankDesc.getGlobalVisibleRect(before) && !before.isEmpty());
            assertFalse("视口外的 jankDesc 不应处于 selected", jankDesc.isSelected());
            assertEquals(TextUtils.TruncateAt.END, jankDesc.getEllipsize());
            assertFalse("视口外的 jankDesc 不应启动跑马灯", isMarqueeActive(jankDesc));

            // 滚动到 jankDesc 进入视口：应自动恢复 selected 并允许跑马灯运行
            int targetY = Math.max(0, topInsideScroll(jankDesc, scroll) - scroll.getHeight() / 2);
            scroll.scrollTo(0, targetY);
            Shadows.shadowOf(Looper.getMainLooper()).idle();

            Rect visible = new Rect();
            assertTrue("滚动后 jankDesc 应进入视口", jankDesc.getGlobalVisibleRect(visible) && !visible.isEmpty());
            assertTrue("进入视口后 jankDesc 应进入 selected", jankDesc.isSelected());
            assertEquals(TextUtils.TruncateAt.MARQUEE, jankDesc.getEllipsize());
            assertEquals(3, jankDesc.getMarqueeRepeatLimit());
            assertTrue("进入视口后溢出的 jankDesc 应启动跑马灯", isMarqueeActive(jankDesc));

            // 滚回顶部让 jankDesc 再次离开视口：跑马灯应立即停止
            scroll.scrollTo(0, 0);
            Shadows.shadowOf(Looper.getMainLooper()).idle();

            Rect after = new Rect();
            assertFalse("滚回顶部后 jankDesc 应离开视口", jankDesc.getGlobalVisibleRect(after) && !after.isEmpty());
            assertFalse("离开视口后 jankDesc 应取消 selected", jankDesc.isSelected());
            assertFalse("离开视口后 jankDesc 应停止跑马灯", isMarqueeActive(jankDesc));

            // 模拟从子页面（如 Clannad / HiWear）返回关于页：失焦再获焦时视口外仍不得被重新唤醒
            about.getWindow().getDecorView().dispatchWindowFocusChanged(false);
            Shadows.shadowOf(Looper.getMainLooper()).idle();
            about.getWindow().getDecorView().dispatchWindowFocusChanged(true);
            Shadows.shadowOf(Looper.getMainLooper()).idle();
            assertFalse("重新获焦后视口外 jankDesc 仍不得处于 selected", jankDesc.isSelected());
            assertFalse("重新获焦后视口外 jankDesc 仍不得启动跑马灯", isMarqueeActive(jankDesc));
        }
    }

    @Test
    public void aboutPageWithMarqueeDisabledNeverSelectsVisibleLabels() throws Exception {
        prefs.edit().putBoolean("marquee_enable", false).commit();
        Intent intent = new Intent(BiliTerminal.context, AboutActivity.class);
        try (ActivityController<AboutActivity> controller = Robolectric.buildActivity(AboutActivity.class, intent).setup()) {
            AboutActivity about = controller.get();
            Shadows.shadowOf(Looper.getMainLooper()).idle();
            about.getWindow().getDecorView().dispatchWindowFocusChanged(true);
            Shadows.shadowOf(Looper.getMainLooper()).idle();
            ScrollView scroll = about.findViewById(R.id.scrollView);
            MarqueeTextView label = about.findViewById(R.id.jankDesc);
            scroll.scrollTo(0, Math.max(0, topInsideScroll(label, scroll) - scroll.getHeight() / 2));
            Shadows.shadowOf(Looper.getMainLooper()).idle();
            Rect visible = new Rect();
            assertTrue(label.getGlobalVisibleRect(visible) && !visible.isEmpty());
            assertFalse(label.isSelected());
            assertEquals(TextUtils.TruncateAt.END, label.getEllipsize());
            assertFalse(isMarqueeActive(label));
        }
    }

    @Test
    public void nonAboutCustomTextViewsKeepTheirOwnersSelectionPolicy() {
        Context context = ApplicationProvider.getApplicationContext();
        MarqueeTextView external = new MarqueeTextView(context);
        assertTrue(external.isSelected());
        external.setSelected(false);
        external.setVisibility(View.GONE);
        external.setVisibility(View.VISIBLE);
        assertFalse(external.isSelected());
        external.setMarquee();
        assertTrue(external.isSelected());
    }

    @Test
    public void applyToPlainTextViewPreservesTopBarBehavior() {
        Context context = ApplicationProvider.getApplicationContext();
        TextView title = new TextView(context);
        MarqueeTextView.applyTo(title);
        assertTrue("普通顶栏 TextView 通过 applyTo 仍保持 selected", title.isSelected());
        assertEquals(TextUtils.TruncateAt.MARQUEE, title.getEllipsize());
        assertEquals(3, title.getMarqueeRepeatLimit());

        prefs.edit().putBoolean("marquee_enable", false).commit();
        TextView disabledTitle = new TextView(context);
        MarqueeTextView.applyTo(disabledTitle);
        assertFalse(disabledTitle.isSelected());
        assertEquals(TextUtils.TruncateAt.END, disabledTitle.getEllipsize());
    }

    private static void collectMarquees(View view, List<MarqueeTextView> out) {
        if (view instanceof MarqueeTextView) {
            out.add((MarqueeTextView) view);
        }
        if (view instanceof ViewGroup) {
            ViewGroup group = (ViewGroup) view;
            for (int i = 0; i < group.getChildCount(); i++) {
                collectMarquees(group.getChildAt(i), out);
            }
        }
    }

    private static int topInsideScroll(View view, ScrollView scroll) {
        int top = 0;
        for (View v = view; v != null && v != scroll;
             v = v.getParent() instanceof View ? (View) v.getParent() : null) {
            top += v.getTop();
        }
        return top;
    }

    private static boolean isMarqueeActive(TextView tv) throws Exception {
        Field field = TextView.class.getDeclaredField("mMarquee");
        field.setAccessible(true);
        Object marquee = field.get(tv);
        if (marquee == null) return false;
        Method isStopped = marquee.getClass().getDeclaredMethod("isStopped");
        isStopped.setAccessible(true);
        return !((Boolean) isStopped.invoke(marquee));
    }
}
