package com.RobinNotBad.BiliClient.ui;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertTrue;

import android.app.Activity;
import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;
import android.graphics.Rect;
import android.os.SystemClock;
import android.view.View;
import android.view.ViewGroup;
import android.widget.ScrollView;

import androidx.lifecycle.Lifecycle;
import androidx.recyclerview.widget.RecyclerView;
import androidx.test.core.app.ActivityScenario;
import androidx.test.ext.junit.runners.AndroidJUnit4;
import androidx.test.platform.app.InstrumentationRegistry;

import com.RobinNotBad.BiliClient.R;
import com.RobinNotBad.BiliClient.activity.MenuActivity;
import com.RobinNotBad.BiliClient.activity.settings.UIPreviewActivity;
import com.RobinNotBad.BiliClient.util.SharedPreferencesUtil;
import com.RobinNotBad.BiliClient.util.ScreenProfile;

import org.junit.Assume;
import org.junit.Before;
import org.junit.Test;
import org.junit.runner.RunWith;

/**
 * 圆屏布局的设备侧回归（跑在 CI 的 round-watch / square-watch / 手机矩阵上）。
 *
 * <p>与 {@link UiSmokeTest} 分开成一个类，有两个原因：
 * <ul>
 *   <li>视觉体系改造那边也在往 UiSmokeTest 里加用例，独立的类不会互相覆盖；</li>
 *   <li>本类只关心「几何是否成立」，失败能立刻定位到圆屏体系而不是视觉回归。</li>
 * </ul>
 *
 * <p>非圆屏设备上圆屏相关断言走 {@link Assume} 跳过（报告里记为 SKIP，不是 PASS）。
 */
@RunWith(AndroidJUnit4.class)
public class RoundLayoutDeviceTest {

    private Context context;

    @Before
    public void setUp() {
        context = InstrumentationRegistry.getInstrumentation().getTargetContext();
        //host 脚本已注入，这里再兜底一次，避免单独跑本类时被首次启动引导挡住
        context.getSharedPreferences("default", Context.MODE_PRIVATE).edit()
                .putBoolean("setup", true)
                .putBoolean("crash_report_enable", false)
                .putBoolean("crash_report_asked", true)
                .apply();
        SystemClock.sleep(500);
    }

    private boolean deviceIsRound() {
        return ScreenProfile.isRoundScreen(context);
    }

    /**
     * 形态判定必须与系统一致：不能出现「系统说圆屏、我们按方屏排」。
     *
     * <p>这条在 API 30 的圆屏手表上会真正执行；API 23 以下的保护逻辑由
     * {@code ScreenProfileTest} 与代码审查覆盖（本矩阵最低 API 30，跑不到）。
     */
    @Test
    public void profileAgreesWithConfiguration() {
        ScreenProfile.Profile profile = ScreenProfile.current(context);
        assertEquals(deviceIsRound(), profile.deviceRound);
        //不能直接写死 roundUi == deviceRound：三种模式下这台设备的结论本来就不同，
        //断言的是「由形态+模式+开关推出的结论」与 Profile 一致
        assertEquals(expectedRoundUi(), profile.roundUi);
        if (profile.roundUi) {
            assertTrue("按圆处理的内容列宽必须小于屏宽", profile.contentWidth < profile.widthPx);
            assertTrue("按圆处理必须给出非零安全内缩", profile.contentInsetH > 0);
        } else {
            assertEquals(0, profile.contentInsetH);
            assertEquals(profile.widthPx, profile.contentWidth);
        }
    }

    /** 与 ScreenProfile 等价的独立推导：开关开着，且模式与该设备形态冲突时以模式为准 */
    private boolean expectedRoundUi() {
        if (!com.RobinNotBad.BiliClient.util.SharedPreferencesUtil.getBoolean(
                ScreenProfile.KEY_ROUND_ENABLED, false)) {
            return false;
        }
        int mode = ScreenProfile.parseMode(com.RobinNotBad.BiliClient.util.SharedPreferencesUtil.getString(
                ScreenProfile.KEY_MODE, ScreenProfile.MODE_NAME_AUTO));
        if (mode == ScreenProfile.MODE_ROUND) return true;
        if (mode == ScreenProfile.MODE_SQUARE) return false;
        return deviceIsRound();
    }

    @Test(timeout = 120000)
    public void menuKeepsUserMarginsOnRoundScreen() {
        Assume.assumeTrue("仅按圆屏排版时执行", ScreenProfile.current(context).roundUi);
        SharedPreferences prefs = SharedPreferencesUtil.getSharedPreferences();
        int oldH = prefs.getInt("paddingH_percent", 0);
        int oldV = prefs.getInt("paddingV_percent", 0);
        prefs.edit().putInt("paddingH_percent", 0).putInt("paddingV_percent", 5).commit();
        try (ActivityScenario<MenuActivity> scenario = ActivityScenario.launch(MenuActivity.class)) {
            scenario.onActivity(activity -> assertPadding(activity, 0, 5));
        } finally {
            prefs.edit().putInt("paddingH_percent", oldH).putInt("paddingV_percent", oldV).commit();
        }
    }

    @Test(timeout = 120000)
    public void manualPaddingUpdatesOnReturn() {
        SharedPreferences prefs = SharedPreferencesUtil.getSharedPreferences();
        int oldH = prefs.getInt("paddingH_percent", 0);
        int oldV = prefs.getInt("paddingV_percent", 0);
        boolean enabled = prefs.getBoolean(ScreenProfile.KEY_ROUND_ENABLED, false);
        String mode = prefs.getString(ScreenProfile.KEY_MODE, null);
        prefs.edit().putBoolean(ScreenProfile.KEY_ROUND_ENABLED, true)
                .putString(ScreenProfile.KEY_MODE, ScreenProfile.MODE_NAME_ROUND)
                .putInt("paddingH_percent", 15).putInt("paddingV_percent", 15).apply();
        try (ActivityScenario<UIPreviewActivity> scenario =
                     ActivityScenario.launch(new Intent(context, UIPreviewActivity.class))) {
            scenario.onActivity(activity -> assertPadding(activity, 15, 15));
            scenario.moveToState(Lifecycle.State.CREATED);
            prefs.edit().putInt("paddingH_percent", 5).putInt("paddingV_percent", 10).apply();
            scenario.moveToState(Lifecycle.State.RESUMED);
            scenario.onActivity(activity -> assertPadding(activity, 5, 10));
            scenario.moveToState(Lifecycle.State.CREATED);
            prefs.edit().putInt("paddingH_percent", 0).putInt("paddingV_percent", 0).apply();
            scenario.moveToState(Lifecycle.State.RESUMED);
            scenario.onActivity(activity -> assertPadding(activity, 0, 0));
        } finally {
            prefs.edit().putBoolean(ScreenProfile.KEY_ROUND_ENABLED, enabled)
                    .putString(ScreenProfile.KEY_MODE, mode)
                    .putInt("paddingH_percent", oldH).putInt("paddingV_percent", oldV).apply();
        }
    }

    private static void assertPadding(Activity activity, int horizontal, int vertical) {
        View content = activity.findViewById(android.R.id.content);
        ScreenProfile.Profile profile = ScreenProfile.current(activity);
        assertTrue(profile.roundUi);
        assertEquals(profile.widthPx * horizontal / 100, content.getPaddingLeft());
        assertEquals(content.getPaddingLeft(), content.getPaddingRight());
        assertEquals(profile.heightPx * vertical / 100, content.getPaddingTop());
        assertEquals(content.getPaddingTop(), content.getPaddingBottom());
    }

    @Test(timeout = 120000)
    public void gridMenuFirstAndLastButtonsStayReachable() {
        verifyMenuEnds(true);
    }

    @Test(timeout = 120000)
    public void classicMenuFirstAndLastButtonsStayReachable() {
        verifyMenuEnds(false);
    }

    private void verifyMenuEnds(boolean grid) {
        Assume.assumeTrue("仅按圆屏排版时执行", ScreenProfile.current(context).roundUi);
        SharedPreferences prefs = SharedPreferencesUtil.getSharedPreferences();
        boolean oldDesign = prefs.getBoolean(SharedPreferencesUtil.NEW_UI_DESIGN, false);
        int oldH = prefs.getInt("paddingH_percent", 0);
        int oldV = prefs.getInt("paddingV_percent", 0);
        prefs.edit().putBoolean(SharedPreferencesUtil.NEW_UI_DESIGN, grid)
                .putInt("paddingH_percent", 0).putInt("paddingV_percent", 0).commit();
        try (ActivityScenario<MenuActivity> scenario = ActivityScenario.launch(MenuActivity.class)) {
            InstrumentationRegistry.getInstrumentation().waitForIdleSync();
            scenario.onActivity(activity -> {
                assertPadding(activity, 0, 0);
                ViewGroup list = activity.findViewById(grid ? R.id.menu_grid : R.id.menu_scroll);
                assertEquals(View.VISIBLE, list.getVisibility());
                assertFalse(list.getClipToPadding());
                assertTrue("圆弧底部需要预留空间", list.getPaddingBottom() > 0);
                assertTargetInsideCircle(activity, edgeView(list, grid, false));
                if (grid) ((RecyclerView) list).scrollBy(0, 10_000);
                else ((ScrollView) list).fullScroll(View.FOCUS_DOWN);
            });
            InstrumentationRegistry.getInstrumentation().waitForIdleSync();
            SystemClock.sleep(600);
            scenario.onActivity(activity -> {
                ViewGroup list = activity.findViewById(grid ? R.id.menu_grid : R.id.menu_scroll);
                assertFalse("已滚到最后一个菜单项", list.canScrollVertically(1));
                assertTargetInsideCircle(activity, edgeView(list, grid, true));
            });
        } finally {
            prefs.edit().putBoolean(SharedPreferencesUtil.NEW_UI_DESIGN, oldDesign)
                    .putInt("paddingH_percent", oldH).putInt("paddingV_percent", oldV).commit();
        }
    }

    private static View edgeView(ViewGroup list, boolean grid, boolean last) {
        if (grid) {
            RecyclerView recycler = (RecyclerView) list;
            assertNotNull(recycler.getAdapter());
            int index = last ? recycler.getAdapter().getItemCount() - 1 : 0;
            RecyclerView.ViewHolder holder = recycler.findViewHolderForAdapterPosition(index);
            assertNotNull("首尾菜单项应已布局", holder);
            return holder.itemView;
        }
        ViewGroup column = (ViewGroup) list.getChildAt(0);
        for (int i = 0; i < column.getChildCount(); i++) {
            View child = column.getChildAt(last ? column.getChildCount() - 1 - i : i);
            if (child.isClickable() && child.getVisibility() == View.VISIBLE) return child;
        }
        throw new AssertionError("经典菜单缺少可操作项");
    }

    private static void assertTargetInsideCircle(MenuActivity activity, View target) {
        int[] pos = new int[2];
        target.getLocationOnScreen(pos);
        Rect rect = new Rect();
        assertTrue("首尾菜单项应可见", target.getGlobalVisibleRect(rect));
        assertEquals("首尾菜单项垂直方向不被滚动容器裁掉", target.getHeight(), rect.height());
        ScreenProfile.Profile profile = activity.getScreenProfile();
        double distance = Math.hypot(pos[0] + target.getWidth() / 2.0 - profile.widthPx / 2.0,
                pos[1] + target.getHeight() / 2.0 - profile.heightPx / 2.0);
        assertTrue("按钮的点击中心应落在圆内", distance < Math.min(profile.widthPx, profile.heightPx) / 2.0);
    }
}
