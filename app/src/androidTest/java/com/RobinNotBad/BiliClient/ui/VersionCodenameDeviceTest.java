package com.RobinNotBad.BiliClient.ui;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertTrue;

import android.app.Activity;
import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;
import android.content.pm.PackageInfo;
import android.content.pm.PackageManager;
import android.content.res.Resources;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.graphics.Color;
import android.graphics.Rect;
import android.graphics.drawable.ColorDrawable;
import android.os.Build;
import android.os.Debug;
import android.os.SystemClock;
import android.text.Layout;
import android.util.TypedValue;
import android.view.InputDevice;
import android.view.MotionEvent;
import android.view.View;
import android.view.ViewGroup;
import android.widget.ImageView;
import android.widget.ScrollView;
import android.widget.TextView;

import androidx.test.core.app.ActivityScenario;
import androidx.test.ext.junit.runners.AndroidJUnit4;
import androidx.test.platform.app.InstrumentationRegistry;
import androidx.test.runner.lifecycle.ActivityLifecycleMonitorRegistry;
import androidx.test.runner.lifecycle.Stage;
import androidx.test.uiautomator.UiDevice;

import com.RobinNotBad.BiliClient.R;
import com.RobinNotBad.BiliClient.ui.theme.ThemeManager;
import com.RobinNotBad.BiliClient.util.ScreenProfile;
import com.RobinNotBad.BiliClient.util.SharedPreferencesUtil;

import org.junit.After;
import org.junit.Before;
import org.junit.Test;
import org.junit.runner.RunWith;

import java.io.File;
import java.io.FileOutputStream;
import java.io.OutputStream;
import java.lang.ref.WeakReference;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.Callable;
import java.util.concurrent.FutureTask;

/**
 * 版本代号彩蛋的多屏幕设备回归（2026-12-20）：关于页入口 → 代号页 → 返回；
 * 圆屏、方屏、手机与高倍界面缩放下文字完整、全部内容可滚动到达；
 * 自定义主题与壁纸下代号页配色不变；反复进出不残留视图。
 *
 * <p>截图：{@code codename-about*}、{@code codename-page*}。不登录、不联网、不写业务数据。
 * 页面用类名字符串启动（不引用页面类）；「当前版本有没有代号」的规则在这里内联一份。
 */
@RunWith(AndroidJUnit4.class)
public class VersionCodenameDeviceTest {

    private static final String ABOUT_PAGE =
            "com.RobinNotBad.BiliClient.activity.settings.AboutActivity";
    private static final String CODENAME_PAGE =
            "com.RobinNotBad.BiliClient.activity.settings.VersionCodenameActivity";
    /** 与代号页的 EXTRA_CODENAME_NUMBER 一致 */
    private static final String EXTRA_NUMBER = "codename_number";
    /** 已登记代号的版本周期与最新代号：和 util/VersionCodenames 的登记表保持一致，新增代号时同步 */
    private static final String[] REGISTERED_CYCLES = {"1.6"};
    private static final String LATEST_CODENAME = "Vinland";
    private static final int LATEST_CODENAME_NUMBER = 1;

    /** 文兰主题配色（values/codename.xml），用来确认代号页不跟随应用主题 */
    private static final int PAGE_COLOR = 0xFF101820;
    private static final int TITLE_COLOR = 0xFFE3EAF0;
    private static final int MESSAGE_COLOR = 0xFFD5DEE6;

    private static final int[] PAGE_TEXTS = {R.id.codename_caption, R.id.codename_title,
            R.id.codename_subtitle, R.id.codename_message, R.id.codename_footer};

    private Context context;
    private UiDevice device;
    private File shotDir;
    private SharedPreferences prefs;
    private String packageName;
    private String versionName;

    @Before
    public void setUp() throws Exception {
        context = InstrumentationRegistry.getInstrumentation().getTargetContext();
        device = UiDevice.getInstance(InstrumentationRegistry.getInstrumentation());
        packageName = context.getPackageName();
        wake();
        device.waitForIdle(1000);
        versionName = packageInfo().versionName;

        prefs = context.getSharedPreferences("default", Context.MODE_PRIVATE);
        //只重置本类用例依赖的几项；隔离上报、跳过引导由 host 脚本与 UiSmokeTest 准备
        prefs.edit()
                .putBoolean("setup", true)
                .putBoolean("crash_report_enable", false)
                .putBoolean("crash_report_asked", true)
                .putBoolean("usage_stats_enable", false)
                .putBoolean("disclaimer_shown", true)
                .putBoolean("night_reminder_enable", false)
                .putBoolean("developer", false)
                .putFloat("dpi", 1.0f)
                .putInt("paddingH_percent", 0)
                .putInt("paddingV_percent", 0)
                .commit();

        shotDir = new File(context.getExternalFilesDir(null), "ui-shots");
        if (!shotDir.exists() && !shotDir.mkdirs()) {
            throw new AssertionError("无法创建截图目录：" + shotDir);
        }
    }

    @After
    public void tearDown() {
        prefs.edit().putBoolean("developer", false).putFloat("dpi", 1.0f)
                .putInt("paddingH_percent", 0).putInt("paddingV_percent", 0).commit();
        //壁纸文件只由本类写入；删掉后其余用例回到无壁纸状态
        new File(context.getFilesDir(), "custom_background.jpg").delete();
    }

    // ---------------------------------------------------------------- 关于页入口

    @Test(timeout = 180000)
    public void aboutEntryFollowsRegistryAndPreviewsForDevelopers() {
        boolean registered = hasRegisteredCodename();
        try (ActivityScenario<Activity> scenario = ActivityScenario.launch(aboutIntent())) {
            Activity about = awaitAboutContent(scenario);
            View card = about.findViewById(R.id.codename_card);
            assertNotNull("关于页缺少版本代号入口卡片", card);
            assertEquals(registered ? "当前版本登记了代号，入口应直接显示" : "没有登记代号的版本不显示入口",
                    registered, card.isShown());
            if (!registered) capture("codename-about-hidden");
        }

        prefs.edit().putBoolean("developer", true).commit();
        try (ActivityScenario<Activity> scenario = ActivityScenario.launch(aboutIntent())) {
            Activity about = awaitAboutContent(scenario);
            View card = about.findViewById(R.id.codename_card);
            assertTrue("开发者模式下应能预览最新代号", card.isShown());
            centerInScroll(about, card);

            TextView title = card.findViewById(R.id.codename_card_title);
            TextView hint = card.findViewById(R.id.codename_card_hint);
            assertEquals("标题 = 项目名 + 实际版本名 + 代号",
                    context.getString(R.string.app_name) + " " + versionName + " " + LATEST_CODENAME,
                    title.getText().toString());
            assertEquals("点击查看版本彩蛋", hint.getText().toString());
            assertTrue("第二行字号更小、权重更低",
                    hint.getTextSize() < title.getTextSize() && hint.getAlpha() < title.getAlpha());

            //位置：版本名/版本号那一行之后、开源仓库卡片之前；与仓库卡片是同一种卡片
            ViewGroup content = (ViewGroup) card.getParent();
            int at = content.indexOfChild(card);
            assertEquals("入口紧跟在版本名/版本号之后",
                    content.indexOfChild((View) about.findViewById(R.id.version_name_card).getParent()) + 1, at);
            assertEquals("开源仓库卡片紧跟在入口之后", at + 1,
                    content.indexOfChild(about.findViewById(R.id.github_repo_card)));
            assertEquals(card.getClass(), about.findViewById(R.id.github_repo_card).getClass());

            assertTextsComplete(about, new TextView[]{title, hint});
            if (ScreenProfile.isRoundUi(about)) {
                assertInsideCircle(about, title);
                assertInsideCircle(about, hint);
            }
            capture("codename-about");
        }
    }

    @Test(timeout = 180000)
    public void entryOpensPageAndBackReturnsToSameScroll() {
        prefs.edit().putBoolean("developer", true).commit();
        try (ActivityScenario<Activity> scenario = ActivityScenario.launch(aboutIntent())) {
            Activity about = awaitAboutContent(scenario);
            View card = about.findViewById(R.id.codename_card);
            assertTrue(card.isShown());
            centerInScroll(about, card);
            int scrollBefore = scrollY(about);

            //第一次进入，用系统返回键退出
            clickCenter(card);
            Activity page = awaitCodenamePage();
            awaitPageReady(page);
            assertPageContent(page);
            assertSwipeToDismissStillAllowed(page);
            capture("codename-page");
            device.pressBack();
            awaitResumed(about);
            assertEquals("返回关于页后应保留原来的滚动位置", scrollBefore, scrollY(about));

            //第二次进入，点顶栏返回；退出后页面视图脱离窗口
            clickCenter(card);
            Activity again = awaitCodenamePage();
            awaitPageReady(again);
            assertPageContent(again);
            assertTrue("顶栏必须可以点击", callOnMain(() -> again.findViewById(R.id.top).performClick()).booleanValue());
            awaitResumed(about);
            onMain(() -> {
                assertTrue("代号页应已结束", again.isFinishing() || again.isDestroyed());
                assertFalse("退出后页面视图应脱离窗口",
                        again.findViewById(R.id.codename_root).isAttachedToWindow());
                assertFalse("退出后页面不应再持有窗口焦点", again.hasWindowFocus());
            });
        }
    }

    // ---------------------------------------------------------------- 代号页

    @Test(timeout = 180000)
    public void pageIsReadableScrollableAndRoundSafe() {
        try (ActivityScenario<Activity> scenario = ActivityScenario.launch(codenameIntent())) {
            Activity page = activityOf(scenario);
            awaitPageReady(page);
            assertPageContent(page);
            assertAllTextsComplete(page);
            capture("codename-page");

            boolean round = ScreenProfile.isRoundUi(page);
            ScrollView scroll = page.findViewById(R.id.scrollView);
            int viewport = callOnMain(scroll::getHeight);
            int content = callOnMain(() -> scroll.getChildAt(0).getHeight());
            boolean scrollable = content > viewport;
            System.out.println("CODENAME_LAYOUT round=" + round + " scrollPad=" + scroll.getPaddingLeft()
                    + "," + scroll.getPaddingTop() + "," + scroll.getPaddingRight() + "," + scroll.getPaddingBottom()
                    + " viewport=" + scroll.getWidth() + "x" + viewport + " contentHeight=" + content
                    + " scrollable=" + scrollable + " titleSp=" + titleSp(page));

            //每一块内容都要能完整滚到眼前；圆屏上还要整块落在圆内
            for (int id : PAGE_TEXTS) centerAndAssertFullyVisible(page, page.findViewById(id));
            centerAndAssertFullyVisible(page,
                    ((ViewGroup) page.findViewById(R.id.codename_illustration)).getChildAt(0));

            if (scrollable) {
                //触摸滚动
                scrollTo(page, 0);
                int before = scrollY(page);
                Rect area = callOnMain(() -> {
                    Rect rect = new Rect();
                    assertTrue("滚动区应可见", scroll.getGlobalVisibleRect(rect));
                    return rect;
                });
                device.swipe(area.centerX(), area.top + area.height() * 3 / 4,
                        area.centerX(), area.top + area.height() / 4, 25);
                device.waitForIdle(1500);
                assertTrue("向上滑动没有滚动内容", scrollY(page) > before);
                capture("codename-page-scrolled");

                //表冠滚动：向下转动内容下移，反向转动上移
                boolean hadRotary = prefs.contains("ui_rotatory_enable");
                boolean previousRotary = prefs.getBoolean("ui_rotatory_enable", false);
                prefs.edit().putBoolean("ui_rotatory_enable", true).commit();
                try {
                    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                        scrollTo(page, 0);
                        sendRotary(page, -1f);
                        int scrolled = scrollY(page);
                        assertTrue("表冠应能向下滚动内容：" + scrolled, scrolled > 0);
                        sendRotary(page, 1f);
                        assertTrue("表冠反向应能向上滚动内容", scrollY(page) < scrolled);
                    }
                } finally {
                    if (hadRotary) prefs.edit().putBoolean("ui_rotatory_enable", previousRotary).commit();
                    else prefs.edit().remove("ui_rotatory_enable").commit();
                }

                //滚到底：最后一行完整可见
                scrollTo(page, Integer.MAX_VALUE);
                View footer = page.findViewById(R.id.codename_footer);
                assertFullyVisible(footer, "底部小字");
                if (round) assertInsideCircle(page, footer);
                capture("codename-page-bottom");
            }
        }
    }

    @Test(timeout = 180000)
    public void pageStaysReadableAtLargeUiScale() {
        float[] scales = {1.5f, 1.8f};
        for (float scale : scales) {
            prefs.edit().putFloat("dpi", scale).commit();
            String tag = "scale" + Math.round(scale * 100);
            try {
                try (ActivityScenario<Activity> scenario = ActivityScenario.launch(codenameIntent())) {
                    Activity page = activityOf(scenario);
                    awaitPageReady(page);
                    assertPageContent(page);
                    assertAllTextsComplete(page);
                    TextView title = page.findViewById(R.id.codename_title);
                    assertEquals(tag + "：主标题不换行", 1, callOnMain(title::getLineCount).intValue());
                    ScrollView scroll = page.findViewById(R.id.scrollView);
                    System.out.println("CODENAME_LAYOUT " + tag + " scrollPad=" + scroll.getPaddingLeft()
                            + " viewport=" + scroll.getWidth() + "x" + callOnMain(scroll::getHeight)
                            + " contentHeight=" + callOnMain(() -> scroll.getChildAt(0).getHeight())
                            + " titleSp=" + titleSp(page));
                    capture("codename-page-" + tag);

                    for (int id : PAGE_TEXTS) centerAndAssertFullyVisible(page, page.findViewById(id));
                    scrollTo(page, Integer.MAX_VALUE);
                    assertFullyVisible(page.findViewById(R.id.codename_footer), tag + "：底部小字");
                    capture("codename-page-" + tag + "-bottom");
                }
            } finally {
                prefs.edit().putFloat("dpi", 1.0f).commit();
            }
        }
    }

    @Test(timeout = 180000)
    public void pageKeepsOwnColorsUnderCustomThemeWallpaperAndMargins() throws Exception {
        int previousSeed = SharedPreferencesUtil.getInt(ThemeManager.KEY_SEED, 0);
        boolean hadQookie = prefs.contains(SharedPreferencesUtil.PLAYER_QOOKIE_GLOBAL_ENABLE);
        boolean previousQookie = prefs.getBoolean(SharedPreferencesUtil.PLAYER_QOOKIE_GLOBAL_ENABLE, false);
        boolean hadWallpaper = prefs.contains("bg_image_enable");
        boolean previousWallpaper = prefs.getBoolean("bg_image_enable", false);
        File wallpaper = new File(context.getFilesDir(), "custom_background.jpg");
        try {
            //自定义强调色 + Qookie 主题 + 一张刺眼的壁纸 + 界面边距：代号页都不该跟着变
            ThemeManager.setSeed(0xFF65C8FF);
            writeWallpaper(wallpaper);
            prefs.edit()
                    .putBoolean(SharedPreferencesUtil.PLAYER_QOOKIE_GLOBAL_ENABLE, true)
                    .putBoolean("bg_image_enable", true)
                    .putInt("bg_image_dim", 0)
                    .putInt("paddingH_percent", 6)
                    .putInt("paddingV_percent", 6)
                    .putBoolean("developer", true)
                    .commit();

            try (ActivityScenario<Activity> scenario = ActivityScenario.launch(aboutIntent())) {
                Activity about = awaitAboutContent(scenario);
                View card = about.findViewById(R.id.codename_card);
                assertTrue("自定义主题下关于页入口照常显示", card.isShown());
                centerInScroll(about, card);
                capture("codename-about-custom-theme");
            }

            try (ActivityScenario<Activity> scenario = ActivityScenario.launch(codenameIntent())) {
                Activity page = activityOf(scenario);
                awaitPageReady(page);
                SystemClock.sleep(1500);   //等壁纸解码完成、铺到内容层下面
                onMain(() -> {
                    View decor = page.getWindow().getDecorView();
                    boolean installed = decor instanceof ViewGroup && ((ViewGroup) decor).getChildCount() > 0
                            && ((ViewGroup) decor).getChildAt(0) instanceof ImageView;
                    System.out.println("CODENAME_WALLPAPER installed=" + installed
                            + " themePrimary=" + Integer.toHexString(ThemeManager.getPrimary())
                            + " window=" + decor.getWidth() + "x" + decor.getHeight());
                    assertEquals("代号页标题保持文兰配色", TITLE_COLOR,
                            ((TextView) page.findViewById(R.id.codename_title)).getCurrentTextColor());
                    assertEquals("寄语保持文兰配色", MESSAGE_COLOR,
                            ((TextView) page.findViewById(R.id.codename_message)).getCurrentTextColor());
                    View contentFrame = page.findViewById(android.R.id.content);
                    assertTrue("界面边距应仍然生效",
                            contentFrame.getPaddingLeft() > 0 && contentFrame.getPaddingTop() > 0);
                    assertEquals("内容容器整窗铺代号自己的底色", PAGE_COLOR,
                            ((ColorDrawable) contentFrame.getBackground()).getColor());
                });
                assertPageColorAtWindowMargins(capture("codename-page-custom-theme"), page);
            }
        } finally {
            if (previousSeed == 0) ThemeManager.resetToDefault();
            else ThemeManager.setSeed(previousSeed);
            wallpaper.delete();
            SharedPreferences.Editor edit = prefs.edit().putInt("paddingH_percent", 0)
                    .putInt("paddingV_percent", 0).putBoolean("developer", false);
            if (hadWallpaper) edit.putBoolean("bg_image_enable", previousWallpaper);
            else edit.remove("bg_image_enable");
            if (hadQookie) edit.putBoolean(SharedPreferencesUtil.PLAYER_QOOKIE_GLOBAL_ENABLE, previousQookie);
            else edit.remove(SharedPreferencesUtil.PLAYER_QOOKIE_GLOBAL_ENABLE);
            edit.commit();
        }
    }

    @Test(timeout = 180000)
    public void repeatedOpenAndCloseLeavesNoAttachedViews() {
        openAndClosePage();   //先热身一轮：首次打开要加载布局、字体与类，这部分不是泄漏
        System.gc();
        long javaBefore = usedJavaHeap();
        long nativeBefore = Debug.getNativeHeapAllocatedSize();
        List<WeakReference<Activity>> pages = new ArrayList<>();
        for (int round = 0; round < 6; round++) {
            pages.add(openAndClosePage());
        }
        for (WeakReference<Activity> reference : pages) {
            //测试框架的生命周期监视器会持有已销毁的 Activity，这里一定还活着，可以检查它的收尾状态
            Activity page = reference.get();
            assertNotNull(page);
            onMain(() -> {
                assertTrue("代号页应已销毁", page.isDestroyed() || page.isFinishing());
                assertFalse("退出后页面视图应脱离窗口",
                        page.findViewById(R.id.codename_root).isAttachedToWindow());
                assertFalse("退出后页面不应再持有窗口焦点", page.hasWindowFocus());
            });
        }
        System.gc();
        long javaGrowth = usedJavaHeap() - javaBefore;
        long nativeGrowth = Debug.getNativeHeapAllocatedSize() - nativeBefore;
        System.out.println("CODENAME_MEMORY rounds=6 javaGrowthBytes=" + javaGrowth
                + " nativeGrowthBytes=" + nativeGrowth);
        //监视器本身会留下 6 个已销毁的页面，阈值放宽；这里只拦「每次进出都涨一大块」的异常
        assertTrue("6 次进出后 Java 堆不应持续大幅增长：" + javaGrowth, javaGrowth < 8L * 1024 * 1024);
        assertTrue("6 次进出后原生堆不应持续大幅增长：" + nativeGrowth, nativeGrowth < 8L * 1024 * 1024);
    }

    // ---------------------------------------------------------------- 启动与等待

    private Intent aboutIntent() {
        return new Intent().setClassName(packageName, ABOUT_PAGE);
    }

    private Intent codenameIntent() {
        return new Intent().setClassName(packageName, CODENAME_PAGE)
                .putExtra(EXTRA_NUMBER, LATEST_CODENAME_NUMBER);
    }

    private PackageInfo packageInfo() throws PackageManager.NameNotFoundException {
        return context.getPackageManager().getPackageInfo(packageName, 0);
    }

    /** 当前版本名是否落在已登记代号的版本周期里（规则同 VersionCodenames.parseCycle） */
    private boolean hasRegisteredCodename() {
        String[] parts = versionName == null ? new String[0] : versionName.split("\\.", 3);
        if (parts.length < 2) return false;
        String cycle = parts[0] + "." + parts[1].replaceAll("\\D.*$", "");
        for (String registered : REGISTERED_CYCLES) {
            if (registered.equals(cycle)) return true;
        }
        return false;
    }

    /** 关于页走 asyncInflate：入口卡片出现即代表真正的布局已经换上、绑定回调已执行完 */
    private Activity awaitAboutContent(ActivityScenario<Activity> scenario) {
        long deadline = SystemClock.elapsedRealtime() + 15000;
        while (SystemClock.elapsedRealtime() < deadline) {
            wake();
            boolean[] ready = new boolean[1];
            scenario.onActivity(activity -> ready[0] = activity.findViewById(R.id.codename_card) != null);
            if (ready[0]) return activityOf(scenario);
            SystemClock.sleep(200);
        }
        throw new AssertionError("关于页 15s 内没有完成布局加载");
    }

    /** 点入口后代号页由应用自己启动：等它进入 RESUMED */
    private Activity awaitCodenamePage() {
        long deadline = SystemClock.elapsedRealtime() + 15000;
        do {
            wake();
            Activity page = activityInStage(Stage.RESUMED);
            if (page != null && !ABOUT_PAGE.equals(page.getClass().getName())
                    && page.findViewById(R.id.codename_root) != null) {
                return page;
            }
            SystemClock.sleep(100);
        } while (SystemClock.elapsedRealtime() < deadline);
        throw new AssertionError("点击入口后 15s 内没有进入代号页");
    }

    private void awaitResumed(Activity expected) {
        long deadline = SystemClock.elapsedRealtime() + 15000;
        do {
            wake();
            if (activityInStage(Stage.RESUMED) == expected) return;
            SystemClock.sleep(100);
        } while (SystemClock.elapsedRealtime() < deadline);
        throw new AssertionError("15s 内没有回到 " + expected.getClass().getSimpleName());
    }

    /** 文字排完版、插画量出高度、淡入结束 */
    private static void awaitPageReady(Activity page) {
        long deadline = SystemClock.elapsedRealtime() + 15000;
        do {
            Boolean ready = callOnMain(() -> {
                TextView title = page.findViewById(R.id.codename_title);
                ViewGroup illustration = page.findViewById(R.id.codename_illustration);
                View content = (View) page.findViewById(R.id.codename_card).getParent();
                return title.getLayout() != null && title.getWidth() > 0 && illustration.getChildCount() == 1
                        && illustration.getChildAt(0).getHeight() > 0 && content.getAlpha() >= 0.99f;
            });
            if (ready) return;
            SystemClock.sleep(100);
        } while (SystemClock.elapsedRealtime() < deadline);
        throw new AssertionError("代号页 15s 内没有完成渲染");
    }

    private WeakReference<Activity> openAndClosePage() {
        Activity[] holder = new Activity[1];
        try (ActivityScenario<Activity> scenario = ActivityScenario.launch(codenameIntent())) {
            holder[0] = activityOf(scenario);
            awaitPageReady(holder[0]);
            assertPageContent(holder[0]);
        }
        return new WeakReference<>(holder[0]);
    }

    private Activity activityInStage(Stage stage) {
        return callOnMain(() -> {
            Activity found = null;
            for (Activity activity : ActivityLifecycleMonitorRegistry.getInstance().getActivitiesInStage(stage)) {
                found = activity;
            }
            return found;
        });
    }

    private static Activity activityOf(ActivityScenario<Activity> scenario) {
        Activity[] holder = new Activity[1];
        scenario.onActivity(activity -> holder[0] = activity);
        return holder[0];
    }

    // ---------------------------------------------------------------- 断言

    private void assertPageContent(Activity page) {
        Resources res = page.getResources();
        assertEquals(res.getString(R.string.codename_001_title), text(page, R.id.codename_title));
        assertEquals(res.getString(R.string.codename_001_name_zh), text(page, R.id.codename_subtitle));
        assertEquals(res.getString(R.string.codename_001_message), text(page, R.id.codename_message));
        assertEquals("顶部版本信息读实际版本名",
                String.format(res.getString(R.string.codename_caption), versionName),
                text(page, R.id.codename_caption));
        assertEquals(String.format(res.getString(R.string.codename_footer), LATEST_CODENAME_NUMBER, LATEST_CODENAME),
                text(page, R.id.codename_footer));
        assertEquals(res.getString(R.string.codename_page_back), text(page, R.id.pageName));
        ViewGroup illustration = page.findViewById(R.id.codename_illustration);
        assertEquals("插画应已挂上", 1, illustration.getChildCount());
        assertTrue("插画应有尺寸", callOnMain(() -> illustration.getChildAt(0).getHeight()) > 0);
        assertEquals("插画按 2:1 跟随宽度",
                Math.round(callOnMain(() -> illustration.getChildAt(0).getWidth()) / 2f),
                callOnMain(() -> illustration.getChildAt(0).getHeight()).intValue());
    }

    private void assertAllTextsComplete(Activity page) {
        TextView[] views = new TextView[PAGE_TEXTS.length];
        for (int i = 0; i < PAGE_TEXTS.length; i++) views[i] = page.findViewById(PAGE_TEXTS[i]);
        assertTextsComplete(page, views);
    }

    /** 文字完整：每一行都没有省略、没有超出可用宽度，高度不被裁切 */
    private static void assertTextsComplete(Activity page, TextView[] views) {
        List<String> problems = callOnMain(() -> {
            List<String> out = new ArrayList<>();
            for (TextView view : views) {
                String name = view.getResources().getResourceEntryName(view.getId());
                Layout layout = view.getLayout();
                if (layout == null) {
                    out.add(name + "：没有完成排版");
                    continue;
                }
                int available = view.getWidth() - view.getCompoundPaddingLeft() - view.getCompoundPaddingRight();
                if (available <= 0) out.add(name + "：可用宽度为 0");
                for (int line = 0; line < layout.getLineCount(); line++) {
                    if (layout.getEllipsisCount(line) != 0) out.add(name + "：第 " + line + " 行被省略");
                    if (layout.getLineWidth(line) > available + 1f) {
                        out.add(name + "：第 " + line + " 行溢出 " + layout.getLineWidth(line) + " > " + available);
                    }
                }
                if (layout.getHeight() > view.getHeight() + 1) {
                    out.add(name + "：文字高度被裁切 " + layout.getHeight() + " > " + view.getHeight());
                }
            }
            return out;
        });
        assertTrue(page.getClass().getSimpleName() + " 文字不完整：" + problems, problems.isEmpty());
    }

    private void centerAndAssertFullyVisible(Activity page, View view) {
        centerInScroll(page, view);
        assertFullyVisible(view, nameOf(view));
        if (ScreenProfile.isRoundUi(page)) assertInsideCircle(page, view);
    }

    private static void assertFullyVisible(View view, String name) {
        Boolean visible = callOnMain(() -> {
            Rect rect = new Rect();
            return view.isShown() && view.getGlobalVisibleRect(rect)
                    && rect.height() == view.getHeight() && rect.width() == view.getWidth();
        });
        assertTrue(name + " 应能完整滚动到可见范围内", visible);
    }

    /** 圆屏几何：控件四角都要在内接圆里（容差 2dp，同 UiSmokeTest 的口径） */
    private static void assertInsideCircle(Activity page, View view) {
        Float depth = callOnMain(() -> {
            Rect rect = new Rect();
            if (!view.getGlobalVisibleRect(rect) || rect.isEmpty()) return Float.MAX_VALUE;
            View decor = page.getWindow().getDecorView();
            int cx = decor.getWidth() / 2;
            int cy = decor.getHeight() / 2;
            int radius = Math.min(decor.getWidth(), decor.getHeight()) / 2;
            float max = 0f;
            max = Math.max(max, (float) Math.hypot(rect.left - cx, rect.top - cy));
            max = Math.max(max, (float) Math.hypot(rect.right - cx, rect.top - cy));
            max = Math.max(max, (float) Math.hypot(rect.left - cx, rect.bottom - cy));
            max = Math.max(max, (float) Math.hypot(rect.right - cx, rect.bottom - cy));
            return max - radius;
        });
        float tolerance = 2f * page.getResources().getDisplayMetrics().density;
        assertTrue(nameOf(view) + " 出圆 " + depth + "px（容差 " + tolerance + "px）", depth <= tolerance);
    }

    /** 代号页沿用应用主题：Wear 的右滑返回手势（窗口滑动关闭）不能被禁用 */
    private static void assertSwipeToDismissStillAllowed(Activity page) {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.LOLLIPOP) return;
        Boolean allowed = callOnMain(() -> {
            TypedValue value = new TypedValue();
            return page.getTheme().resolveAttribute(android.R.attr.windowSwipeToDismiss, value, true)
                    && value.data != 0;
        });
        assertTrue("代号页不应关闭系统右滑返回", allowed);
    }

    /**
     * 壁纸是刺眼的洋红色、界面边距 6%：内容容器四周的边距带（壁纸就铺在它下面）仍应是代号页底色。
     * 采样点取内容容器自己的边距带中点，避开系统状态栏/导航栏（它们不属于应用窗口）。
     */
    private static void assertPageColorAtWindowMargins(File shot, Activity page) {
        int[][] points = callOnMain(() -> {
            View frame = page.findViewById(android.R.id.content);
            Rect rect = new Rect();
            assertTrue("内容容器应可见", frame.getGlobalVisibleRect(rect));
            int edge = Math.max(2, Math.round(2f * frame.getResources().getDisplayMetrics().density));
            int left = rect.left + Math.max(edge, frame.getPaddingLeft() / 2);
            int right = rect.right - 1 - Math.max(edge, frame.getPaddingRight() / 2);
            int top = rect.top + Math.max(edge, frame.getPaddingTop() / 2);
            int bottom = rect.bottom - 1 - Math.max(edge, frame.getPaddingBottom() / 2);
            return new int[][]{
                    {left, rect.centerY()}, {rect.centerX(), top}, {right, rect.centerY()}, {rect.centerX(), bottom}};
        });
        Bitmap bitmap = BitmapFactory.decodeFile(shot.getAbsolutePath());
        assertNotNull("截图无法解码：" + shot, bitmap);
        try {
            String[] names = {"左边距", "上边距", "右边距", "下边距"};
            for (int i = 0; i < points.length; i++) {
                assertTrue(names[i] + " 采样点越界：" + points[i][0] + "," + points[i][1],
                        points[i][0] >= 0 && points[i][0] < bitmap.getWidth()
                                && points[i][1] >= 0 && points[i][1] < bitmap.getHeight());
                assertColor(names[i] + " 应保持代号页底色（不露壁纸）", PAGE_COLOR,
                        bitmap.getPixel(points[i][0], points[i][1]));
            }
        } finally {
            bitmap.recycle();
        }
    }

    private static void assertColor(String message, int expected, int actual) {
        String detail = message + "：期望 " + Integer.toHexString(expected) + "，实际 " + Integer.toHexString(actual);
        assertEquals(detail, 0xFF, actual >>> 24);
        assertTrue(detail, Math.abs(Color.red(expected) - Color.red(actual)) <= 6);
        assertTrue(detail, Math.abs(Color.green(expected) - Color.green(actual)) <= 6);
        assertTrue(detail, Math.abs(Color.blue(expected) - Color.blue(actual)) <= 6);
    }

    // ---------------------------------------------------------------- 操作

    private void wake() {
        try {
            device.wakeUp();
        } catch (android.os.RemoteException ignored) {
            //部分 Wear 镜像不支持唤醒；host 已用 KEYCODE_WAKEUP 兜底
        }
    }

    private static void onMain(Runnable action) {
        InstrumentationRegistry.getInstrumentation().runOnMainSync(action);
    }

    private static <T> T callOnMain(Callable<T> action) {
        FutureTask<T> task = new FutureTask<>(action);
        InstrumentationRegistry.getInstrumentation().runOnMainSync(task);
        try {
            return task.get();
        } catch (Exception e) {
            throw new RuntimeException(e);
        }
    }

    private static int scrollY(Activity page) {
        return callOnMain(() -> page.findViewById(R.id.scrollView).getScrollY());
    }

    private static void scrollTo(Activity page, int y) {
        onMain(() -> ((ScrollView) page.findViewById(R.id.scrollView)).scrollTo(0, y));
        SystemClock.sleep(150);
    }

    /** 把某块内容滚到滚动区正中（滚不动时停在能到的极限位置） */
    private static void centerInScroll(Activity page, View view) {
        onMain(() -> {
            ScrollView scroll = page.findViewById(R.id.scrollView);
            int top = 0;
            for (View v = view; v != null && v != scroll; v = v.getParent() instanceof View ? (View) v.getParent() : null) {
                top += v.getTop();
            }
            int target = top - Math.max(0, (scroll.getHeight() - view.getHeight()) / 2);
            scroll.scrollTo(0, Math.max(0, target));
        });
        SystemClock.sleep(150);
    }

    private void clickCenter(View view) {
        Rect rect = callOnMain(() -> {
            Rect out = new Rect();
            assertTrue("要点击的控件应可见", view.getGlobalVisibleRect(out));
            return out;
        });
        assertTrue(device.click(rect.centerX(), rect.centerY()));
        device.waitForIdle(500);
    }

    /** 注入一次表冠滚动事件（口径同 UserInfoRotaryDeviceTest） */
    private static void sendRotary(Activity activity, float axis) {
        onMain(() -> {
            MotionEvent.PointerProperties pointer = new MotionEvent.PointerProperties();
            pointer.id = 0;
            MotionEvent.PointerCoords coordinates = new MotionEvent.PointerCoords();
            coordinates.setAxisValue(MotionEvent.AXIS_SCROLL, axis);
            long now = SystemClock.uptimeMillis();
            MotionEvent event = MotionEvent.obtain(now, now, MotionEvent.ACTION_SCROLL, 1,
                    new MotionEvent.PointerProperties[]{pointer},
                    new MotionEvent.PointerCoords[]{coordinates}, 0, 0, 1f, 1f, 0, 0,
                    InputDevice.SOURCE_ROTARY_ENCODER, 0);
            try {
                assertTrue("表冠事件应被页面消费", activity.dispatchGenericMotionEvent(event));
            } finally {
                event.recycle();
            }
        });
        SystemClock.sleep(150);
    }

    private static void writeWallpaper(File file) throws Exception {
        Bitmap bitmap = Bitmap.createBitmap(64, 64, Bitmap.Config.ARGB_8888);
        bitmap.eraseColor(Color.MAGENTA);
        try (OutputStream out = new FileOutputStream(file)) {
            assertTrue("写入测试壁纸失败", bitmap.compress(Bitmap.CompressFormat.JPEG, 90, out));
        } finally {
            bitmap.recycle();
        }
    }

    private static float titleSp(Activity page) {
        TextView title = page.findViewById(R.id.codename_title);
        return title.getTextSize() / page.getResources().getDisplayMetrics().scaledDensity;
    }

    private static long usedJavaHeap() {
        Runtime runtime = Runtime.getRuntime();
        return runtime.totalMemory() - runtime.freeMemory();
    }

    /** 自绘插画没有 id，断言文案里直接叫它「插画」 */
    private static String nameOf(View view) {
        return view.getId() == View.NO_ID ? "插画" : view.getResources().getResourceEntryName(view.getId());
    }

    private static String text(Activity page, int id) {
        return ((TextView) page.findViewById(id)).getText().toString();
    }

    /** 截图到 ui-shots/<name>.png（host 脚本会拉走）；连续失败或全黑才算失败 */
    private File capture(String name) {
        File file = new File(shotDir, name + ".png");
        for (int attempt = 0; attempt < 3; attempt++) {
            wake();
            SystemClock.sleep(500);
            if (device.takeScreenshot(file) && hasVisiblePixels(file)) {
                System.out.println("UI_SCREENSHOT=" + file.getAbsolutePath());
                return file;
            }
        }
        throw new AssertionError(name + "：连续三次截图失败或全黑");
    }

    private static boolean hasVisiblePixels(File file) {
        BitmapFactory.Options options = new BitmapFactory.Options();
        options.inSampleSize = 8;
        Bitmap bitmap = BitmapFactory.decodeFile(file.getAbsolutePath(), options);
        if (bitmap == null) return false;
        try {
            for (int y = 0; y < bitmap.getHeight(); y++) {
                for (int x = 0; x < bitmap.getWidth(); x++) {
                    if ((bitmap.getPixel(x, y) & 0x00E0E0E0) != 0) return true;
                }
            }
            return false;
        } finally {
            bitmap.recycle();
        }
    }
}
