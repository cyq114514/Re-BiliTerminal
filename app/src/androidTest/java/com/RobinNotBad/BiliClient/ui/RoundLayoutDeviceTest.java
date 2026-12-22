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
import android.os.Build;
import android.os.SystemClock;
import android.view.LayoutInflater;
import android.view.View;
import android.view.ViewGroup;
import android.widget.ScrollView;

import androidx.core.widget.NestedScrollView;
import androidx.recyclerview.widget.GridLayoutManager;
import androidx.recyclerview.widget.LinearLayoutManager;
import androidx.recyclerview.widget.RecyclerView;
import androidx.test.core.app.ActivityScenario;
import androidx.test.ext.junit.runners.AndroidJUnit4;
import androidx.test.platform.app.InstrumentationRegistry;

import com.RobinNotBad.BiliClient.R;
import com.RobinNotBad.BiliClient.activity.MenuActivity;
import com.RobinNotBad.BiliClient.activity.video.BgmSubjectActivity;
import com.RobinNotBad.BiliClient.activity.video.info.BangumiInfoFragment;
import com.RobinNotBad.BiliClient.api.BgmCache;
import com.RobinNotBad.BiliClient.activity.settings.UIPreviewActivity;
import com.RobinNotBad.BiliClient.ui.widget.recycler.ScreenCenterScroll;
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
                .putBoolean("crash_report_enabled_v2", false).putBoolean("usage_stats_enabled_v2", false)
                .putBoolean("crash_report_notice_v2", true)
                .apply();
        SystemClock.sleep(500);
    }

    @Test
    public void centerInsetAppliesAndRestoresWithoutCallingUnavailableFrameworkGetter() {
        SharedPreferences prefs = SharedPreferencesUtil.getSharedPreferences();
        String pref = SharedPreferencesUtil.SCREEN_CENTER_SCROLL_ENABLE;
        boolean hadSetting = prefs.contains(pref);
        boolean previous = prefs.getBoolean(pref, false);
        prefs.edit().putBoolean(pref, true).apply();
        try {
            InstrumentationRegistry.getInstrumentation().runOnMainSync(() -> {
                int gap = ScreenCenterScroll.gapPixels(context.getResources());
                for (boolean originalClip : new boolean[]{true, false}) {
                    RecyclerView list = new RecyclerView(context);
                    list.setLayoutManager(new LinearLayoutManager(context));
                    list.setPadding(3, 7, 5, 11);
                    list.setClipToPadding(originalClip);
                    layoutCenterInsetTestView(list);
                    ScreenCenterScroll.apply(list);
                    assertEquals(7 + gap, list.getPaddingTop());
                    assertEquals(11 + gap, list.getPaddingBottom());
                    assertEquals(gap == 0 && originalClip, list.getClipToPadding());
                    ScreenCenterScroll.restore(list);
                    assertEquals(7, list.getPaddingTop());
                    assertEquals(11, list.getPaddingBottom());
                    assertEquals(originalClip, list.getClipToPadding());
                }
                for (ViewGroup scroll : new ViewGroup[]{new ScrollView(context), new NestedScrollView(context)}) {
                    scroll.setPadding(3, 7, 5, 11);
                    layoutCenterInsetTestView(scroll);
                    ScreenCenterScroll.applyScrollView(scroll);
                    boolean supportsClip = Build.VERSION.SDK_INT >= Build.VERSION_CODES.LOLLIPOP;
                    assertEquals(7 + (supportsClip ? gap : 0), scroll.getPaddingTop());
                    assertEquals(11 + (supportsClip ? gap : 0), scroll.getPaddingBottom());
                    if (!supportsClip) {
                        assertTrue(scroll.getTag(R.id.screen_center_original_padding) == null);
                        assertTrue(scroll.getTag(R.id.screen_center_retry_count) == null);
                    }
                    ScreenCenterScroll.restore(scroll);
                    assertEquals(7, scroll.getPaddingTop());
                    assertEquals(11, scroll.getPaddingBottom());
                }
            });
        } finally {
            SharedPreferences.Editor editor = prefs.edit();
            if (hadSetting) editor.putBoolean(pref, previous);
            else editor.remove(pref);
            editor.apply();
        }
    }

    @Test
    public void bothBangumiDetailsApplyAndRestoreVerticalInsets() {
        SharedPreferences prefs = SharedPreferencesUtil.getSharedPreferences();
        String key = SharedPreferencesUtil.SCREEN_CENTER_SCROLL_ENABLE;
        String gapKey = SharedPreferencesUtil.SCREEN_CENTER_GAP_DP;
        boolean hadEnable = prefs.contains(key);
        boolean hadGap = prefs.contains(gapKey);
        boolean oldEnable = prefs.getBoolean(key, false);
        int oldGap = prefs.getInt(gapKey, ScreenCenterScroll.DEFAULT_INSET_DP);
        long fixtureId = 2_000_000_023L;
        String cacheKey = "subject_" + fixtureId;
        BgmCache.put(cacheKey, "{\"id\":2000000023,\"name\":\"Round inset fixture\",\"type\":2}");
        prefs.edit().putBoolean(key, true).putInt(gapKey, 20).commit();
        try {
            Intent launch = new Intent(context, BgmSubjectActivity.class).putExtra("bgmId", fixtureId);
            try (ActivityScenario<BgmSubjectActivity> scenario = ActivityScenario.launch(launch)) {
                scenario.onActivity(activity -> {
                    // Start the public subject Activity using its real cached data. The official
                    // Fragment is inflated through the production ViewPager view factory without
                    // starting its authenticated network/data path.
                    ViewGroup bgm = activity.findViewById(R.id.bgmSubjectScroll);
                    ViewGroup official = (ViewGroup) BangumiInfoFragment.newInstance(fixtureId)
                            .onCreateView(LayoutInflater.from(activity), null, null);
                    assertNotNull(bgm);
                    assertNotNull(official);
                    for (ViewGroup scroll : new ViewGroup[]{bgm, official}) {
                        layoutCenterInsetTestView(scroll);
                        int gap = ScreenCenterScroll.gapPixels(scroll.getResources());
                        assertTrue("fixture requires a nonzero user-configured inset", gap > 0);
                        assertEquals(gap, scroll.getPaddingTop());
                        assertEquals(gap, scroll.getPaddingBottom());
                        assertNotNull(scroll.getTag(R.id.screen_center_applied));
                        // Applying twice, including layout changes, may not accumulate padding.
                        ScreenCenterScroll.applyDetailScrollView(scroll);
                        layoutCenterInsetTestView(scroll);
                        assertEquals(gap, scroll.getPaddingTop());
                        assertEquals(gap, scroll.getPaddingBottom());
                        ScreenCenterScroll.restore(scroll);
                        assertEquals(0, scroll.getPaddingTop());
                        assertEquals(0, scroll.getPaddingBottom());
                        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.LOLLIPOP) {
                            assertTrue(scroll.getClipToPadding());
                        }
                    }
                });
            }
        } finally {
            BgmCache.remove(cacheKey);
            SharedPreferences.Editor editor = prefs.edit();
            if (hadEnable) editor.putBoolean(key, oldEnable);
            else editor.remove(key);
            if (hadGap) editor.putInt(gapKey, oldGap);
            else editor.remove(gapKey);
            editor.commit();
        }
    }

    private static void layoutCenterInsetTestView(View view) {
        int spec = View.MeasureSpec.makeMeasureSpec(280, View.MeasureSpec.EXACTLY);
        view.measure(spec, spec);
        view.layout(0, 0, 280, 280);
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

    /** 即使布局走圆屏，四边也只使用用户指定值。 */
    @Test(timeout = 120000)
    public void contentAreaRespectsUserMargins() {
        SharedPreferences prefs = SharedPreferencesUtil.getSharedPreferences();
        try (ActivityScenario<MenuActivity> scenario =
                     ActivityScenario.launch(new Intent(context, MenuActivity.class))) {
            scenario.onActivity(activity -> {
                View content = activity.findViewById(android.R.id.content);
                assertNotNull("找不到内容容器", content);
                ScreenProfile.Profile profile = profileOf(activity);
                int horizontal = profile.widthPx * prefs.getInt("paddingH_percent", 0) / 100;
                int vertical = profile.heightPx * prefs.getInt("paddingV_percent", 0) / 100;
                assertEquals(horizontal, content.getPaddingLeft());
                assertEquals(horizontal, content.getPaddingRight());
                assertEquals(vertical, content.getPaddingTop());
                assertEquals(vertical, content.getPaddingBottom());
            });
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
            WearHomeRoundTrip.run(scenario, activity -> prefs.edit()
                    .putInt("paddingH_percent", 5).putInt("paddingV_percent", 10).apply());
            scenario.onActivity(activity -> assertPadding(activity, 5, 10));
            WearHomeRoundTrip.run(scenario, activity -> prefs.edit()
                    .putInt("paddingH_percent", 0).putInt("paddingV_percent", 0).apply());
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

    /** 列表允许沿弧滚动，滚到底部后末行的图标和文字必须完整可见 */
    @Test(timeout = 120000)
    public void listEdgesStayInsideCircle() {
        Assume.assumeTrue("仅按圆屏排版时执行", ScreenProfile.current(context).roundUi);
        try (ActivityScenario<MenuActivity> scenario =
                     ActivityScenario.launch(new Intent(context, MenuActivity.class))) {
            //Wear 圆屏从 ambient/锁屏恢复时菜单可见性可能晚几帧；在 instrumentation 线程轮询
            //直到 menu_grid 或旧版 menu_scroll 之一可见，再量几何。验证目标（菜单必须可见）不变。
            final boolean[] menuVisible = {false};
            long deadline = System.currentTimeMillis() + 8000;
            while (System.currentTimeMillis() < deadline && !menuVisible[0]) {
                scenario.onActivity(activity -> {
                    View grid = activity.findViewById(R.id.menu_grid);
                    View scroll = activity.findViewById(R.id.menu_scroll);
                    menuVisible[0] = (grid != null && grid.isShown()) || (scroll != null && scroll.isShown());
                });
                if (!menuVisible[0]) SystemClock.sleep(200);
            }
            assertTrue("旧版菜单不可见", menuVisible[0]);
            //第一步只发滚动：scrollToPosition 仅登记 pendingScrollPosition，真正落位在下一帧 layout
            scenario.onActivity(activity -> {
                RecyclerView list = activity.findViewById(R.id.menu_grid);
                if (!list.isShown()) {
                    View scroll = activity.findViewById(R.id.menu_scroll);
                    assertTrue("旧版菜单不可见", scroll.isShown());
                    scroll.scrollTo(0, Integer.MAX_VALUE / 2);
                    return;
                }
                if (list.getAdapter() != null && list.getAdapter().getItemCount() > 0) {
                    list.scrollToPosition(list.getAdapter().getItemCount() - 1);
                }
            });
            //等待必须留在 instrumentation 线程：onActivity 的 lambda 跑在主线程，原来把 sleep(600)
            //写在 lambda 里会把主线程一起堵住，滚动后的那一帧 layout 永远等不到，断言量到的是
            //滚动前首屏；而贴弧滚动的首屏底部本来就会露出一截被圆弧裁掉的下一行（DESIGN.md
            //「圆屏底部安全余量的口径」2026-11-28 定稿），出圆是设计内形态而不是回归。
            InstrumentationRegistry.getInstrumentation().waitForIdleSync();
            SystemClock.sleep(600);
            scenario.onActivity(activity -> {
                RecyclerView list = activity.findViewById(R.id.menu_grid);
                assertNotNull("滚动后菜单网格丢失", list);
                if (!list.isShown()) {
                    ViewGroup column = activity.findViewById(R.id.menu_layout);
                    assertTrue("旧版菜单为空", column.getChildCount() > 0);
                    assertInsideCircle(activity, column.getChildAt(column.getChildCount() - 1));
                    return;
                }
                int last = list.getAdapter().getItemCount() - 1;
                int columns = ((GridLayoutManager) list.getLayoutManager()).getSpanCount();
                assertTrue("菜单为空", last >= 0);
                for (int i = last - last % columns; i <= last; i++) {
                    View cell = list.getLayoutManager().findViewByPosition(i);
                    assertNotNull("末行按钮不可达", cell);
                    assertInsideCircle(activity, cell.findViewById(R.id.menu_icon));
                    assertInsideCircle(activity, cell.findViewById(R.id.menu_label));
                }
            });
        }
    }

    // ------------------------------------------------------------------ 辅助

    private static ScreenProfile.Profile profileOf(Activity activity) {
        if (activity instanceof com.RobinNotBad.BiliClient.activity.base.BaseActivity) {
            ScreenProfile.Profile profile =
                    ((com.RobinNotBad.BiliClient.activity.base.BaseActivity) activity).getScreenProfile();
            if (profile != null) return profile;
        }
        return ScreenProfile.current(activity);
    }

    /**
     * 四角出圆判定。
     *
     * <p>这里内联而不是调用 {@code RoundGeometry.maxCornerDepth}：仓库里既有记录显示
     * 测试 APK 引用该工具类会 ClassNotFoundException（见 {@link UiSmokeTest} 中的注释），
     * 四角判定只有四行，内联的成本远低于一次 CI 全红。
     */
    private static void assertInsideCircle(Activity activity, View child) {
        View root = activity.getWindow().getDecorView();
        int cx = root.getWidth() / 2;
        int cy = root.getHeight() / 2;
        int radius = Math.min(root.getWidth(), root.getHeight()) / 2;
        float tolerance = dp(activity, 1);
        Rect rect = new Rect();
        assertTrue("末行控件不可见", child.getGlobalVisibleRect(rect));
        assertEquals(child.getWidth(), rect.width());
        assertEquals(child.getHeight(), rect.height());
        float depth = maxCornerDepth(rect, cx, cy, radius);
        assertFalse("末行控件四角出圆 " + Math.round(depth) + "px：" + rect.toShortString(),
                depth > tolerance);
    }

    private static float maxCornerDepth(Rect rect, int cx, int cy, int radius) {
        float max = 0f;
        max = Math.max(max, (float) Math.hypot(rect.left - cx, rect.top - cy));
        max = Math.max(max, (float) Math.hypot(rect.right - cx, rect.top - cy));
        max = Math.max(max, (float) Math.hypot(rect.left - cx, rect.bottom - cy));
        max = Math.max(max, (float) Math.hypot(rect.right - cx, rect.bottom - cy));
        return max - radius;
    }

    private static int dp(Context context, float value) {
        return Math.round(value * context.getResources().getDisplayMetrics().density);
    }
}
