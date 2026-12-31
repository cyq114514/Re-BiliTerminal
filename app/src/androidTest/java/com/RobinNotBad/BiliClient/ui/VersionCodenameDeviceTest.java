package com.RobinNotBad.BiliClient.ui;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.fail;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertTrue;

import android.app.Activity;
import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;
import android.content.pm.PackageInfo;
import android.content.pm.PackageManager;
import android.content.res.Resources;
import android.content.res.Configuration;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.graphics.Color;
import android.graphics.Rect;
import android.graphics.drawable.ColorDrawable;
import android.graphics.drawable.GradientDrawable;
import android.os.Build;
import android.os.Debug;
import android.os.Handler;
import android.os.Looper;
import android.os.SystemClock;
import android.os.ParcelFileDescriptor;
import android.system.ErrnoException;
import android.system.Os;
import android.system.OsConstants;
import android.system.StructPollfd;
import android.text.Layout;
import android.util.TypedValue;
import android.view.InputDevice;
import android.view.MotionEvent;
import android.view.View;
import android.view.ViewGroup;
import android.view.ViewConfiguration;
import android.widget.ImageView;
import android.widget.ScrollView;
import android.widget.TextView;

import androidx.appcompat.app.AppCompatDelegate;
import androidx.test.core.app.ActivityScenario;
import androidx.test.ext.junit.runners.AndroidJUnit4;
import androidx.test.platform.app.InstrumentationRegistry;
import androidx.test.runner.lifecycle.ActivityLifecycleMonitorRegistry;
import androidx.test.runner.lifecycle.Stage;
import androidx.test.uiautomator.UiDevice;

import com.RobinNotBad.BiliClient.BiliTerminal;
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
import java.io.FileDescriptor;
import java.io.OutputStream;
import java.lang.ref.WeakReference;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.Callable;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.FutureTask;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;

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
    private static final String[] REGISTERED_CYCLES = {"1.6", "1.7"};
    private static final String LATEST_CODENAME = "Vinland";
    private static final int LATEST_CODENAME_NUMBER = 1;

    /** 文兰主题配色（values/codename.xml），用来确认代号页不跟随应用主题 */
    private static final int PAGE_COLOR = 0xFF0C1217;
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
    /** 设备的真实 density（取自测试包自己的资源，不受应用界面缩放影响） */
    private float realDensity;

    @Before
    public void setUp() throws Exception {
        context = InstrumentationRegistry.getInstrumentation().getTargetContext();
        device = UiDevice.getInstance(InstrumentationRegistry.getInstrumentation());
        realDensity = InstrumentationRegistry.getInstrumentation().getContext()
                .getResources().getDisplayMetrics().density;
        packageName = context.getPackageName();
        wake();
        device.waitForIdle(1000);
        versionName = packageInfo().versionName;

        prefs = context.getSharedPreferences("default", Context.MODE_PRIVATE);
        //只重置本类用例依赖的几项；隔离上报、跳过引导由 host 脚本与 UiSmokeTest 准备
        prefs.edit()
                .putBoolean("setup", true)
                .putBoolean("crash_report_enabled_v2", false)
                .putBoolean("crash_report_notice_v2", true)
                .putBoolean("usage_stats_enabled_v2", false)
                .putBoolean("disclaimer_shown", true)
                .putBoolean("night_reminder_enable", false)
                .putBoolean("developer", false)
                .putInt("paddingH_percent", 0)
                .putInt("paddingV_percent", 0)
                .commit();
        restoreUiScale();

        shotDir = new File(context.getExternalFilesDir(null), "ui-shots");
        if (!shotDir.exists() && !shotDir.mkdirs()) {
            throw new AssertionError("无法创建截图目录：" + shotDir);
        }
    }

    @After
    public void tearDown() {
        prefs.edit().putBoolean("developer", false)
                .putInt("paddingH_percent", 0).putInt("paddingV_percent", 0).commit();
        restoreUiScale();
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
            if (!registered) {
                awaitWindowFocus(about);
                capture("codename-about-hidden");
            }
        }

        prefs.edit().putBoolean("developer", true).commit();
        try (ActivityScenario<Activity> scenario = ActivityScenario.launch(aboutIntent())) {
            Activity about = awaitAboutContent(scenario);
            awaitWindowFocus(about);
            View card = about.findViewById(R.id.codename_card);
            assertTrue("开发者模式下应能预览最新代号", card.isShown());
            centerInScroll(about, card);

            TextView title = card.findViewById(R.id.codename_card_title);
            TextView hint = card.findViewById(R.id.codename_card_hint);
            boolean preview = versionName.startsWith("1.6.");
            String expectedName = preview || versionName.startsWith("1.7.") ? "Clannad" : LATEST_CODENAME;
            assertEquals("标题 = 项目名 + 实际版本名 + 代号",
                    context.getString(R.string.app_name) + " " + versionName + " " + expectedName,
                    title.getText().toString());
            assertEquals(preview ? "开发预览 · 点击查看" : "点击查看版本彩蛋", hint.getText().toString());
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
        // 普通 1.6.x 入口继续完整验收 Vinland，不以新开发预览替代历史覆盖。
        prefs.edit().putBoolean("developer", !hasRegisteredCodename()).commit();
        try (ActivityScenario<Activity> scenario = ActivityScenario.launch(aboutIntent())) {
            Activity about = awaitAboutContent(scenario);
            View card = about.findViewById(R.id.codename_card);
            assertTrue(card.isShown());
            awaitWindowFocus(about);
            centerInScroll(about, card);
            int scrollBefore = scrollY(about);

            //第一次进入，用系统返回键退出
            Activity page = openEntry(about, card);
            awaitPageReady(page);
            assertFormalEntryContent(page);
            assertSwipeToDismissStillAllowed(page);
            capture("codename-page");
            device.pressBack();
            awaitResumed(about);
            assertEquals("返回关于页后应保留原来的滚动位置", scrollBefore, scrollY(about));
            awaitClosed(page);

            //第二次进入，点顶栏返回；退出后页面销毁、视图脱离窗口
            Activity again = openEntry(about, card);
            awaitPageReady(again);
            assertFormalEntryContent(again);
            assertTrue("顶栏必须可以点击", callOnMain(() -> again.findViewById(R.id.top).performClick()).booleanValue());
            awaitResumed(about);
            awaitClosed(again);
        }
    }

    /**
     * 单独验证下一周期：真实 About 卡片→真实页面/Canvas 像素、实触、日夜与缩放。
     * 系统动画比例/局部 night 配置在测试后恢复；只在隔离的 Debug AVD 才录屏。
     */
    @Test(timeout = 180000)
    public void clannadEntryRendersAndRespondsAcrossScaleAndNight() throws Exception {
        assertEquals("com.RobinNotBad.BiliClient.re.test", packageName);
        assertTrue("disposable emulator only", "goldfish".equals(Build.HARDWARE) || "ranchu".equals(Build.HARDWARE));
        int previousNight = AppCompatDelegate.getDefaultNightMode();
        boolean hadMotion = prefs.contains(SharedPreferencesUtil.DISABLE_ANIMATION);
        boolean previousMotion = prefs.getBoolean(SharedPreferencesUtil.DISABLE_ANIMATION, false);
        boolean hadSpeed = prefs.contains(SharedPreferencesUtil.UI_ANIM_SCALE);
        int previousSpeed = prefs.getInt(SharedPreferencesUtil.UI_ANIM_SCALE, 100);
        String priorScale = device.executeShellCommand("settings get global animator_duration_scale").trim();
        assertTrue("known animator scale value", priorScale.matches("(?:null|[0-9]+(?:\\.[0-9]+)?)"));
        String recordProfile = InstrumentationRegistry.getArguments().getString("clannadRecord", "");
        boolean record = "square-watch".equals(recordProfile) || "round-watch".equals(recordProfile);
        // 不修改系统夜间模式，使用 AppCompat 的测试进程本地配置，使真实 Activity 取得真实 night/notnight 资源。
        try {
            runClannadCase(false, 1f, false, false, false);
            runClannadCase(false, 1.5f, true, false, false);
            runClannadCase(true, 1.5f, false, true, false);
            runClannadCase(false, 1.8f, false, false, record);
            runClannadCase(true, 1.8f, false, false, record);
        } finally {
            onMain(() -> AppCompatDelegate.setDefaultNightMode(previousNight));
            if ("null".equals(priorScale)) {
                device.executeShellCommand("settings delete global animator_duration_scale");
            } else {
                device.executeShellCommand("settings put global animator_duration_scale " + priorScale);
            }
            SharedPreferences.Editor edit = prefs.edit().putBoolean("developer", false);
            if (hadMotion) edit.putBoolean(SharedPreferencesUtil.DISABLE_ANIMATION, previousMotion);
            else edit.remove(SharedPreferencesUtil.DISABLE_ANIMATION);
            if (hadSpeed) edit.putInt(SharedPreferencesUtil.UI_ANIM_SCALE, previousSpeed);
            else edit.remove(SharedPreferencesUtil.UI_ANIM_SCALE);
            edit.commit();
            restoreUiScale();
        }
    }

    private void runClannadCase(boolean night, float scale, boolean systemOff,
                                boolean projectOff, boolean record) throws Exception {
        device.executeShellCommand("settings put global animator_duration_scale " + (systemOff ? "0" : "1"));
        onMain(() -> AppCompatDelegate.setDefaultNightMode(night
                ? AppCompatDelegate.MODE_NIGHT_YES : AppCompatDelegate.MODE_NIGHT_NO));
        prefs.edit().putBoolean("developer", true).putFloat("dpi", scale)
                .putBoolean(SharedPreferencesUtil.DISABLE_ANIMATION, projectOff)
                .putInt(SharedPreferencesUtil.UI_ANIM_SCALE, 100).commit();
        BiliTerminal.DPI_FORCE_CHANGE = true;
        String tag = (night ? "night" : "day") + "-" + Math.round(scale * 100);
        boolean animation = !systemOff && !projectOff;

        try (ActivityScenario<Activity> scenario = ActivityScenario.launch(aboutIntent())) {
            Activity about = awaitAboutContent(scenario);
            View card = about.findViewById(R.id.codename_card);
            awaitWindowFocus(about);
            centerInScroll(about, card);
            assertUiScale(about, scale, tag);
            assertEquals(context.getString(R.string.app_name) + " " + versionName + " Clannad",
                    text(about, R.id.codename_card_title));
            boolean preview = versionName.startsWith("1.6.");
            assertEquals(preview ? "开发预览 · 点击查看" : "点击查看版本彩蛋",
                    text(about, R.id.codename_card_hint));
            assertTextsComplete(about, new TextView[]{card.findViewById(R.id.codename_card_title),
                    card.findViewById(R.id.codename_card_hint)});
            captureClannad(about, card, "clannad-" + tag + "-about");

            // 原生录屏至固定 test-only shell 文件，截取实际入口到实触；不重绘、不合成动画。
            try (ClannadRecording recording = record ? new ClannadRecording(tag) : null) {
                touchClannad(about, card, false);
                Activity page = awaitClannadEntry(about);
                try {
                    awaitPageReady(page);
                    assertUiScale(page, scale, tag);
                    assertClannadContent(page, night, preview);
                    ViewGroup family = page.findViewById(R.id.codename_dango_family);
                    centerInScroll(page, family);
                    if (animation) awaitMotion(family, false);
                    else assertMotionDisabled(family);
                    if (ScreenProfile.isRoundUi(page)) assertInsideCircle(page, family);
                    File picture = captureClannad(page, family, "clannad-" + tag + "-family");
                    assertFamilyPixels(family, picture);

                    View first = family.getChildAt(0);
                    touchClannad(page, first, false);
                    if (animation) {
                        awaitMotion(family, true);
                        awaitMotion(family, false);
                    } else assertMotionDisabled(family);

                    View last = family.getChildAt(5);
                    touchClannad(page, last, true);
                    if (animation) {
                        awaitMotion(family, true);
                        awaitMotion(family, false);
                    } else assertMotionDisabled(family);

                    // The real tap and hold have both completed. Require them
                    // to fit inside the native clip's existing finite duration.
                    if (recording != null) recording.requireInteractionWindow();
                    assertAllTextsComplete(page);
                    assertEveryContentReachable(page);
                    scrollToBottom(page);
                    assertBottomReachable(page, tag);
                    captureClannad(page, null, "clannad-" + tag + "-bottom");

                    // 新一轮真实长按，离开页面时检查其动效状态不残留；不是前一次失败的重试。
                    centerInScroll(page, family);
                    try (ClannadPassiveCloseObserver observer = new ClannadPassiveCloseObserver(
                            page, about, page.findViewById(R.id.codename_root), family)) {
                        // Register before the fresh hold, never consume motion time after
                        // the actual interaction has been proven.
                        observer.register();
                        touchClannad(page, first, true);
                        if (animation) awaitMotion(family, true);
                        else assertMotionDisabled(family);
                        observer.beforeBack();
                        device.pressBack();
                        awaitResumed(about);
                        awaitClannadClosed(observer);
                        assertFalse("detached page still animating", callOnMain(family::hasTransientState));
                    }
                    System.out.println("CLANNAD_RENDER tag=" + tag + " round=" + ScreenProfile.isRoundUi(about)
                            + " animation=" + animation + " tap=true long=true closed=true");
                } finally {
                    if (!callOnMain(page::isFinishing) && !callOnMain(page::isDestroyed)) onMain(page::finish);
                }
            }
        }
    }

    private Activity awaitClannadEntry(Activity about) {
        long deadline = SystemClock.elapsedRealtime() + 10000;
        do {
            Activity page = activityInStage(Stage.RESUMED);
            if (page != null && page != about && CODENAME_PAGE.equals(page.getClass().getName())
                    && page.findViewById(R.id.codename_root) != null && callOnMain(page::hasWindowFocus)) return page;
            SystemClock.sleep(50);
        } while (SystemClock.elapsedRealtime() < deadline);
        throw new AssertionError("one actual Clannad entry tap did not reach a focused page");
    }

    private void assertFormalEntryContent(Activity page) {
        if (page.findViewById(R.id.codename_dango_family) != null) {
            boolean night = (page.getResources().getConfiguration().uiMode & Configuration.UI_MODE_NIGHT_MASK)
                    == Configuration.UI_MODE_NIGHT_YES;
            assertClannadContent(page, night, false);
        } else {
            assertPageContent(page);
        }
    }

    private static void assertClannadContent(Activity page, boolean night, boolean preview) {
        assertEquals(night ? Configuration.UI_MODE_NIGHT_YES : Configuration.UI_MODE_NIGHT_NO,
                page.getResources().getConfiguration().uiMode & Configuration.UI_MODE_NIGHT_MASK);
        assertEquals("Clannad", text(page, R.id.codename_title));
        assertEquals("だんご大家族", text(page, R.id.codename_subtitle));
        try {
            String actual = page.getPackageManager().getPackageInfo(page.getPackageName(), 0).versionName;
            assertEquals("RE-BILITERMINAL · " + actual + (preview ? "\n开发预览" : ""), text(page, R.id.codename_caption));
        } catch (PackageManager.NameNotFoundException impossible) {
            throw new AssertionError(impossible);
        }
        assertEquals("Codename 002 · Clannad", text(page, R.id.codename_footer));
        assertEquals(page.getResources().getColor(night ? R.color.codename_002_night_title : R.color.codename_002_title),
                ((TextView) page.findViewById(R.id.codename_title)).getCurrentTextColor());
        assertTrue(page.findViewById(android.R.id.content).getBackground() instanceof GradientDrawable);
        ViewGroup art = page.findViewById(R.id.codename_dango_family);
        assertEquals(6, art.getChildCount());
    }

    private static void requireClannadOwner(Activity page, View target) {
        assertTrue("same focused app window", callOnMain(() -> {
            View decor = page.getWindow().getDecorView();
            return page.hasWindowFocus() && !page.isFinishing() && !page.isDestroyed()
                    && decor.isAttachedToWindow() && decor.getWindowToken() != null
                    && (target == null || (target.isShown() && target.getWindowToken() == decor.getWindowToken()));
        }));
    }

    private static Rect clannadTouchRect(Activity page, View view) {
        requireClannadOwner(page, view);
        return callOnMain(() -> {
            Rect bounds = new Rect();
            assertTrue("whole target must be visible", view.getGlobalVisibleRect(bounds)
                    && bounds.width() == view.getWidth() && bounds.height() == view.getHeight());
            assertTrue("nonempty target", bounds.width() >= 22 && bounds.height() >= 22);
            return bounds;
        });
    }

    private static void touchClannad(Activity page, View view, boolean hold) {
        Rect bounds = clannadTouchRect(page, view);
        long down = SystemClock.uptimeMillis();
        sendClannadPointer(down, MotionEvent.ACTION_DOWN, bounds);
        boolean release = false;
        try {
            SystemClock.sleep(hold ? ViewConfiguration.getLongPressTimeout() + 80 : 35);
            requireClannadOwner(page, view);
            release = true;
        } finally {
            sendClannadPointer(down, release ? MotionEvent.ACTION_UP : MotionEvent.ACTION_CANCEL, bounds);
        }
    }

    private static void sendClannadPointer(long down, int action, Rect bounds) {
        MotionEvent event = MotionEvent.obtain(down, SystemClock.uptimeMillis(), action,
                bounds.centerX(), bounds.centerY(), 0);
        event.setSource(InputDevice.SOURCE_TOUCHSCREEN);
        try { InstrumentationRegistry.getInstrumentation().sendPointerSync(event); }
        finally { event.recycle(); }
    }

    private static void assertMotionDisabled(View family) {
        for (int i = 0; i < 4; i++) {
            assertFalse("disabled animations must remain static", callOnMain(family::hasTransientState));
            SystemClock.sleep(45);
        }
    }

    private static void awaitMotion(View family, boolean expected) {
        long deadline = SystemClock.elapsedRealtime() + (expected ? 260 : 2400);
        do {
            if (callOnMain(family::hasTransientState) == expected) return;
            SystemClock.sleep(15);
        } while (SystemClock.elapsedRealtime() < deadline);
        throw new AssertionError("actual dango motion did not reach expected state " + expected);
    }

    private File captureClannad(Activity page, View target, String name) {
        requireClannadOwner(page, target);
        File file = new File(shotDir, name + ".png");
        assertTrue("real compositor screen capture", device.takeScreenshot(file) && hasVisiblePixels(file));
        requireClannadOwner(page, target);
        System.out.println("UI_SCREENSHOT=" + file.getAbsolutePath());
        return file;
    }

    private void assertFamilyPixels(ViewGroup family, File picture) {
        int[] palette = {R.color.codename_002_sakura, R.color.codename_002_leaf, R.color.codename_002_yellow,
                R.color.codename_002_sky, R.color.codename_002_cream, R.color.codename_002_lavender};
        Bitmap bitmap = BitmapFactory.decodeFile(picture.getAbsolutePath());
        assertNotNull(bitmap);
        try {
            int i = 0;
            for (int row = 0; row < 3; row++) {
                int lastRight = -1;
                for (int col = 0; col <= row; col++) {
                    View child = family.getChildAt(i);
                    assertTrue(child.isClickable() && child.isLongClickable() && child.isFocusable());
                    assertEquals(child.getResources().getString(R.string.codename_002_dango_accessibility, i+1),
                            child.getContentDescription());
                    Rect bounds = callOnMain(() -> {
                        Rect visible = new Rect();
                        assertTrue(child.getGlobalVisibleRect(visible) && visible.width() == child.getWidth()
                                && visible.height() == child.getHeight());
                        return visible;
                    });
                    assertTrue(bounds.left >= lastRight);
                    lastRight = bounds.right;
                    assertEquals(family.getChildAt(i-col).getTop(), child.getTop());
                    assertColor("original rendered dango " + i, child.getResources().getColor(palette[i]),
                            bitmap.getPixel(bounds.centerX(), bounds.top + Math.round(bounds.height() * .28f)));
                    i++;
                }
            }
            assertTrue(family.getChildAt(0).getTop() < family.getChildAt(1).getTop());
            assertTrue(family.getChildAt(1).getTop() < family.getChildAt(3).getTop());
        } finally { bitmap.recycle(); }
    }

    private static final class ClannadRecording implements AutoCloseable {
        private static final long RECORD_LIMIT_MS = 12000;
        private static final long PIPE_GRACE_MS = 3000;
        private final ParcelFileDescriptor pipe;
        private final long started;

        ClannadRecording(String tag) {
            assertTrue(tag.equals("day-180") || tag.equals("night-180"));
            // The hosted runner checks both exact paths are fresh before the
            // instrumentation starts. UiAutomation executes a program, not a
            // shell script: no if, redirect, & or other shell metacharacters.
            String path = "/data/local/tmp/rebili-clannad-" + tag + ".mp4";
            started = SystemClock.elapsedRealtime();
            pipe = InstrumentationRegistry.getInstrumentation().getUiAutomation().executeShellCommand(
                    "/system/bin/screenrecord --time-limit 12 --bit-rate 1500000 " + path);
            assertNotNull("native screenrecord output pipe", pipe);
        }

        void requireInteractionWindow() {
            // Conservatively measure from launch, not an inferred first video
            // frame. Visual review of the original clip is still required.
            assertTrue("actual entry/tap/hold exceeded native screenrecord window",
                    SystemClock.elapsedRealtime() - started < RECORD_LIMIT_MS);
        }

        @Override public void close() throws Exception {
            // Native screenrecord has its own finite time limit. Keep its pipe
            // open while driving actual UI, then drain with a deadline. An
            // already-completed process may be drained after the deadline, but
            // only nonblocking reads (bounded by a hard byte limit) are allowed.
            try (ParcelFileDescriptor descriptor = pipe) {
                FileDescriptor fd = descriptor.getFileDescriptor();
                int flags = Os.fcntlInt(fd, OsConstants.F_GETFL, 0);
                Os.fcntlInt(fd, OsConstants.F_SETFL, flags | OsConstants.O_NONBLOCK);
                StructPollfd readable = new StructPollfd();
                readable.fd = fd;
                readable.events = (short) (OsConstants.POLLIN | OsConstants.POLLHUP);
                StructPollfd[] watches = {readable};
                byte[] buffer = new byte[512];
                int total = 0;
                long deadline = started + RECORD_LIMIT_MS + PIPE_GRACE_MS;
                while (true) {
                    int left = (int) Math.max(0, deadline - SystemClock.elapsedRealtime());
                    int ready;
                    try {
                        ready = Os.poll(watches, left);
                    } catch (ErrnoException e) {
                        if (e.errno == OsConstants.EINTR && left > 0) continue;
                        throw e;
                    }
                    assertTrue("native recording pipe did not finish by deadline", ready > 0);
                    assertTrue("native recording pipe failure",
                            (readable.revents & (OsConstants.POLLERR | OsConstants.POLLNVAL)) == 0);
                    assertTrue("native recording pipe returned unknown event",
                            (readable.revents & (OsConstants.POLLIN | OsConstants.POLLHUP)) != 0);
                    int count;
                    try {
                        count = Os.read(fd, buffer, 0, buffer.length);
                    } catch (ErrnoException e) {
                        if ((e.errno == OsConstants.EAGAIN || e.errno == OsConstants.EINTR)
                                && SystemClock.elapsedRealtime() < deadline) continue;
                        throw e;
                    }
                    if (count == 0) break;
                    assertTrue("native recording pipe read failed", count > 0);
                    total += count;
                    assertTrue("native recording pipe output exceeds fixture bound", total <= 4096);
                }
            }
            // EOF alone is not a verified recording. The host requires the
            // original two MP4 files with bounded size and ffprobe metadata.
        }
    }

    // ---------------------------------------------------------------- 代号页

    @Test(timeout = 180000)
    public void pageIsReadableScrollableAndRoundSafe() {
        try (ActivityScenario<Activity> scenario = ActivityScenario.launch(codenameIntent())) {
            Activity page = activityOf(scenario);
            awaitPageReady(page);
            assertUiScale(page, 1.0f, "本用例开始时界面缩放应为 1.0 倍");
            assertPageContent(page);
            assertAllTextsComplete(page);
            capture("codename-page");
            printLayout(page, "1x");

            //每一块内容都要能滚到眼前：插画整块可见；文字逐行可见（窄屏上整块文字可能比视口还高），
            //圆屏上还要落在圆内
            assertEveryContentReachable(page);

            if (maxScroll(page) > 0) {
                //触摸滚动
                scrollTo(page, 0);
                int before = scrollY(page);
                Rect area = callOnMain(() -> {
                    Rect rect = new Rect();
                    assertTrue("滚动区应可见", page.findViewById(R.id.scrollView).getGlobalVisibleRect(rect));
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

                //滚到底：底部小字完整可见
                scrollToBottom(page);
                assertEquals("应停在滚动范围的底端", maxScroll(page), scrollY(page));
                assertBottomReachable(page, "");
                capture("codename-page-bottom");
            }
        }
    }

    @Test(timeout = 180000)
    public void pageStaysReadableAtLargeUiScale() {
        float[] scales = {1.5f, 1.8f};
        try {
            for (float scale : scales) {
                prefs.edit().putFloat("dpi", scale).commit();
                String tag = "scale" + Math.round(scale * 100);
                try (ActivityScenario<Activity> scenario = ActivityScenario.launch(codenameIntent())) {
                    Activity page = activityOf(scenario);
                    awaitPageReady(page);
                    assertUiScale(page, scale, tag);
                    assertPageContent(page);
                    assertAllTextsComplete(page);
                    TextView title = page.findViewById(R.id.codename_title);
                    assertEquals(tag + "：主标题不换行", 1, callOnMain(title::getLineCount).intValue());
                    printLayout(page, tag);
                    capture("codename-page-" + tag);

                    assertEveryContentReachable(page);
                    scrollToBottom(page);
                    assertBottomReachable(page, tag + "：");
                    capture("codename-page-" + tag + "-bottom");
                }
            }
        } finally {
            restoreUiScale();
        }
        //界面缩放是进程级状态：证实它确实复原了，否则后面的用例（包括其它测试类）都会被带偏
        try (ActivityScenario<Activity> scenario = ActivityScenario.launch(codenameIntent())) {
            Activity page = activityOf(scenario);
            awaitPageReady(page);
            assertUiScale(page, 1.0f, "缩放用例结束后界面缩放应复原为 1.0 倍");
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
                awaitWindowFocus(about);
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
            pages.add(new WeakReference<>(openAndClosePage()));
        }
        System.gc();
        SystemClock.sleep(300);
        System.gc();
        int collected = 0;
        for (WeakReference<Activity> reference : pages) {
            if (reference.get() == null) collected++;
        }
        long javaGrowth = usedJavaHeap() - javaBefore;
        long nativeGrowth = Debug.getNativeHeapAllocatedSize() - nativeBefore;
        //已关闭的页面能否被回收取决于测试框架的生命周期监视器有没有放手（各系统版本不同），只记录不判定；
        //这里硬性拦的是「每次进出都涨一大块」的异常
        System.out.println("CODENAME_MEMORY rounds=6 collected=" + collected
                + " javaGrowthBytes=" + javaGrowth + " nativeGrowthBytes=" + nativeGrowth);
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

    /**
     * 界面缩放回到 1.0 倍。缩放是进程级的：{@code BiliTerminal.getFitDisplayContext} 会就地改写应用共用的
     * 配置对象，改回 1.0 之后还要置 {@link BiliTerminal#DPI_FORCE_CHANGE} 让基类重建一次密度上下文
     * （应用内把缩放改回 1.0 时也是这个流程），否则之后启动的页面都沿用最后一次的缩放。
     */
    private void restoreUiScale() {
        prefs.edit().putFloat("dpi", 1.0f).commit();
        BiliTerminal.DPI_FORCE_CHANGE = true;
    }

    /** 确认页面确实按这个界面缩放在排版：既证实缩放生效，也证实它被复原。 */
    private void assertUiScale(Activity page, float scale, String when) {
        float density = callOnMain(() -> page.getResources().getDisplayMetrics().density);
        assertTrue(when + "：界面缩放应为 " + scale + " 倍，实际 " + (density / realDensity),
                Math.abs(density - realDensity * scale) <= realDensity * scale * 0.02f);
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
    private Activity openEntry(Activity about, View card) {
        for (int attempt = 1; attempt <= 3; attempt++) {
            awaitWindowFocus(about);
            centerInScroll(about, card);
            clickCenter(card);
            long deadline = SystemClock.elapsedRealtime() + 8000;
            do {
                wake();
                Activity page = activityInStage(Stage.RESUMED);
                if (page != null && !ABOUT_PAGE.equals(page.getClass().getName())
                        && page.findViewById(R.id.codename_root) != null) {
                    return page;
                }
                SystemClock.sleep(100);
            } while (SystemClock.elapsedRealtime() < deadline);
            System.out.println("CODENAME_ENTRY 第 " + attempt + " 次点击后没有进入代号页，重试");
        }
        throw new AssertionError("点击入口 3 次后仍没有进入代号页");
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

    /**
     * 等页面真正拿到窗口焦点。模拟器刚开机那会儿系统很忙，应用的起始窗口（「Starting…」）会在页面
     * 画好之后还盖一小会儿，这时的点击会被它吞掉、截图也会拍成它；拿到焦点才算真正可交互。
     * 等不到也不直接判失败，留给后面的断言去说明问题。
     */
    private static void awaitWindowFocus(Activity page) {
        long deadline = SystemClock.elapsedRealtime() + 10000;
        do {
            if (callOnMain(page::hasWindowFocus)) return;
            SystemClock.sleep(100);
        } while (SystemClock.elapsedRealtime() < deadline);
        System.out.println("CODENAME_FOCUS 10s 内没有拿到窗口焦点：" + page.getClass().getSimpleName());
    }

    /** 文字排完版、插画量出高度、淡入结束、窗口可以交互 */
    private static void awaitPageReady(Activity page) {
        awaitWindowFocus(page);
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

    /** Same eight-second close gate; passive events replace repeated main posts for Clannad. */
    private static void awaitClannadClosed(ClannadPassiveCloseObserver observer) {
        long beganAt = SystemClock.elapsedRealtime();
        String passivePending = observer.awaitClosed(beganAt);
        if (passivePending == null) return;
        System.out.println("CLANNAD_CLOSE_WITNESS " + observer.diagnostics());
        fail("代号页退出后 8s 内没有收尾：" + passivePending);
    }

    /**
     * 等页面彻底收尾：已销毁、视图脱离窗口、不再持有焦点。刚回到关于页那一刻页面往往还在退场，
     * 销毁与摘窗口也不在同一步完成，所以要轮询到三件事都成立，超时再报是哪一项没收尾。
     */
    private static void awaitClosed(Activity page) {
        long deadline = SystemClock.elapsedRealtime() + 8000;
        Handler main = new Handler(Looper.getMainLooper());
        String pending = "尚未检查";
        while (SystemClock.elapsedRealtime() < deadline) {
            FutureTask<String> sample = new FutureTask<>(() -> {
                if (SystemClock.elapsedRealtime() >= deadline) return "主线程检查已过期";
                String state = pendingCloseStep(page);
                // 必须在主线程读完三项后仍未到截止点，不能用入队时间证明已关闭。
                return SystemClock.elapsedRealtime() < deadline ? state : "主线程检查已过期";
            });
            assertTrue("无法提交退出检查", main.post(sample));
            try {
                long left = deadline - SystemClock.elapsedRealtime();
                pending = sample.get(Math.max(0L, left), TimeUnit.MILLISECONDS);
            } catch (TimeoutException timeout) {
                pending = "主线程未及时返回退出检查";
                break;
            } catch (InterruptedException interrupted) {
                Thread.currentThread().interrupt();
                throw new AssertionError(interrupted);
            } catch (ExecutionException failure) {
                throw new AssertionError(failure.getCause());
            } finally {
                if (!sample.isDone()) {
                    sample.cancel(false);
                    main.removeCallbacks(sample);
                }
            }
            if (pending == null) {
                if (SystemClock.elapsedRealtime() < deadline) return;
                pending = "退出检查结果已过期";
                break;
            }
            // 保留常规轮询频率，尾段对半缩短间隔，避免最后 100ms 整段漏采。
            long left = deadline - SystemClock.elapsedRealtime();
            if (left > 0) SystemClock.sleep(Math.min(100L, Math.max(1L, left / 2)));
        }
        fail("代号页退出后 8s 内没有收尾：" + pending);
    }

    /** 仅在主线程检查。三件事都办完返回 null，否则返回还没办完的那一项。 */
    private static String pendingCloseStep(Activity page) {
        if (!page.isDestroyed()) return "页面还没有销毁（isFinishing=" + page.isFinishing() + "）";
        View root = page.findViewById(R.id.codename_root);
        if (root != null && root.isAttachedToWindow()) return "页面视图仍挂在窗口上";
        if (page.hasWindowFocus()) return "页面仍持有窗口焦点";
        return null;
    }

    private Activity openAndClosePage() {
        Activity[] holder = new Activity[1];
        try (ActivityScenario<Activity> scenario = ActivityScenario.launch(codenameIntent())) {
            holder[0] = activityOf(scenario);
            awaitPageReady(holder[0]);
            assertPageContent(holder[0]);
        }
        awaitClosed(holder[0]);   //ActivityScenario.close() 等页面销毁后才返回，摘窗口可能再晚一步
        return holder[0];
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

    /** 这一行文字的实际占宽：去掉行尾空白。换行处留在行末的空格不显示，但 Layout.getLineWidth 会把它算进去。 */
    private static float visibleLineWidth(TextView view, int line) {
        Layout layout = view.getLayout();
        CharSequence text = view.getText().subSequence(layout.getLineStart(line), layout.getLineEnd(line));
        int end = text.length();
        while (end > 0 && Character.isWhitespace(text.charAt(end - 1))) end--;
        return layout.getPaint().measureText(text, 0, end);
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
                    float width = visibleLineWidth(view, line);
                    if (width > available + 1f) {
                        out.add(name + "：第 " + line + " 行溢出 " + width + " > " + available);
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

    /**
     * 每一块内容都能滚到眼前：插画整块完整可见；文字逐行完整可见——窄屏或大字号下一段文字会折成
     * 好几行、整块比视口还高，要求「整块同时可见」做不到，能保证的是每一行都能滚进来。
     * 圆屏上还要求整块（整行）落在圆内。
     */
    private static void assertEveryContentReachable(Activity page) {
        boolean round = ScreenProfile.isRoundUi(page);
        View illustration = ((ViewGroup) page.findViewById(R.id.codename_illustration)).getChildAt(0);
        centerInScroll(page, illustration);
        assertFullyVisible(illustration, "插画");
        if (round) assertInsideCircle(page, illustration);

        for (int id : PAGE_TEXTS) {
            TextView view = page.findViewById(id);
            String name = nameOf(view);
            int lines = callOnMain(view::getLineCount);
            for (int line = 0; line < lines; line++) {
                bringLineToViewportCenter(page, view, line);
                assertLineInsideViewport(page, view, line, name + " 第 " + (line + 1) + " 行");
            }
        }
    }

    /**
     * 滚到底后底部小字可见（圆屏上还要落在圆内）。整块放得下就要求整块完整可见；大字号下滚动区可能只剩
     * 一小截（384 圆表开到 1.8 倍时底部小字 148px，底端停靠区只有 147px），放不下时退而要求最后一行完整可见。
     */
    private void assertBottomReachable(Activity page, String prefix) {
        assertEquals(prefix + "应停在滚动范围的底端", maxScroll(page), scrollY(page));
        TextView footer = page.findViewById(R.id.codename_footer);
        if (fitsInBottomRestArea(page, footer)) {
            assertFullyVisible(footer, prefix + "底部小字");
        } else {
            int last = callOnMain(footer::getLineCount) - 1;
            assertLineInsideViewport(page, footer, last, prefix + "底部小字最后一行");
        }
        if (ScreenProfile.isRoundUi(page)) assertInsideCircle(page, footer);
    }

    /** 滚到底时末尾这块内容上方还有没有顶栏以下的整块空间：滚动区高度减去底部内边距与卡片下内边距 */
    private static boolean fitsInBottomRestArea(Activity page, View view) {
        return callOnMain(() -> {
            ScrollView scroll = page.findViewById(R.id.scrollView);
            View card = page.findViewById(R.id.codename_card);
            return view.getHeight() <= scroll.getHeight() - scroll.getPaddingBottom() - card.getPaddingBottom();
        });
    }

    private static void assertLineInsideViewport(Activity page, TextView view, int line, String what) {
        Rect text = lineRectInWindow(view, line);
        Rect viewport = callOnMain(() -> {
            int[] location = new int[2];
            ScrollView scroll = page.findViewById(R.id.scrollView);
            scroll.getLocationInWindow(location);
            return new Rect(location[0], location[1], location[0] + scroll.getWidth(),
                    location[1] + scroll.getHeight());
        });
        assertTrue(what + " 应完整落在滚动区里：" + text + "，滚动区 " + viewport,
                text.left >= viewport.left && text.right <= viewport.right
                        && text.top >= viewport.top && text.bottom <= viewport.bottom);
        if (ScreenProfile.isRoundUi(page)) assertRectInsideCircle(page, text, what);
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
        Rect rect = callOnMain(() -> {
            Rect out = new Rect();
            assertTrue(nameOf(view) + " 应可见", view.getGlobalVisibleRect(out) && !out.isEmpty());
            return out;
        });
        assertRectInsideCircle(page, rect, nameOf(view));
    }

    private static void assertRectInsideCircle(Activity page, Rect rect, String what) {
        Float depth = callOnMain(() -> {
            View decor = page.getWindow().getDecorView();
            int cx = decor.getWidth() / 2;
            int cy = decor.getHeight() / 2;
            int radius = Math.min(decor.getWidth(), decor.getHeight()) / 2;
            float far = 0f;
            far = Math.max(far, (float) Math.hypot(rect.left - cx, rect.top - cy));
            far = Math.max(far, (float) Math.hypot(rect.right - cx, rect.top - cy));
            far = Math.max(far, (float) Math.hypot(rect.left - cx, rect.bottom - cy));
            far = Math.max(far, (float) Math.hypot(rect.right - cx, rect.bottom - cy));
            return far - radius;
        });
        float tolerance = 2f * page.getResources().getDisplayMetrics().density;
        assertTrue(what + " 出圆 " + depth + "px（容差 " + tolerance + "px）：" + rect, depth <= tolerance);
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

    // ---------------------------------------------------------------- 操作与量测

    private static int scrollY(Activity page) {
        return callOnMain(() -> page.findViewById(R.id.scrollView).getScrollY());
    }

    /** 滚动范围：内容高度减去去掉内边距后的视口高度（ScrollView 自己也是按这个夹的） */
    private static int maxScroll(Activity page) {
        return callOnMain(() -> {
            ScrollView scroll = page.findViewById(R.id.scrollView);
            return Math.max(0, scroll.getChildAt(0).getHeight()
                    - (scroll.getHeight() - scroll.getPaddingTop() - scroll.getPaddingBottom()));
        });
    }

    private static void scrollTo(Activity page, int y) {
        onMain(() -> ((ScrollView) page.findViewById(R.id.scrollView)).scrollTo(0, y));
        SystemClock.sleep(150);
    }

    /**
     * 滚到底。不能写成 {@code scrollTo(0, Integer.MAX_VALUE)}：ScrollView.scrollTo 并不会把它夹到
     * 滚动上限，而是原样生效，整页内容会滚出屏幕。
     */
    private static void scrollToBottom(Activity page) {
        scrollTo(page, maxScroll(page));
    }

    /** 把某块内容滚到滚动区正中（滚不动时停在能到的极限位置） */
    private static void centerInScroll(Activity page, View view) {
        onMain(() -> {
            ScrollView scroll = page.findViewById(R.id.scrollView);
            int top = topInsideScroll(view, scroll);
            int target = top - Math.max(0, (scroll.getHeight() - view.getHeight()) / 2);
            scroll.scrollTo(0, clampToRange(scroll, target));
        });
        SystemClock.sleep(150);
    }

    /** 把某一行文字滚到滚动区竖直正中（已经在可达范围内时不必正好居中） */
    private static void bringLineToViewportCenter(Activity page, TextView view, int line) {
        onMain(() -> {
            ScrollView scroll = page.findViewById(R.id.scrollView);
            Rect bounds = new Rect();
            view.getLayout().getLineBounds(line, bounds);
            int center = topInsideScroll(view, scroll) + view.getTotalPaddingTop() + bounds.centerY();
            scroll.scrollTo(0, clampToRange(scroll, center - scroll.getHeight() / 2));
        });
        SystemClock.sleep(150);
    }

    /** 某一行文字在窗口坐标里的矩形：上下取行高，左右取文字实际占宽（居中排版两侧的留白不算） */
    private static Rect lineRectInWindow(TextView view, int line) {
        return callOnMain(() -> {
            Layout layout = view.getLayout();
            Rect bounds = new Rect();
            layout.getLineBounds(line, bounds);
            bounds.left = (int) Math.floor(layout.getLineLeft(line));
            bounds.right = (int) Math.ceil(layout.getLineRight(line));
            int[] location = new int[2];
            view.getLocationInWindow(location);
            bounds.offset(location[0] + view.getTotalPaddingLeft(), location[1] + view.getTotalPaddingTop());
            return bounds;
        });
    }

    /** 控件顶边在滚动内容里的位置（不含滚动容器自身的滚动偏移） */
    private static int topInsideScroll(View view, ScrollView scroll) {
        int top = 0;
        for (View v = view; v != null && v != scroll; v = v.getParent() instanceof View ? (View) v.getParent() : null) {
            top += v.getTop();
        }
        return top;
    }

    private static int clampToRange(ScrollView scroll, int y) {
        int max = Math.max(0, scroll.getChildAt(0).getHeight()
                - (scroll.getHeight() - scroll.getPaddingTop() - scroll.getPaddingBottom()));
        return Math.max(0, Math.min(y, max));
    }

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

    private static void printLayout(Activity page, String tag) {
        ScrollView scroll = page.findViewById(R.id.scrollView);
        System.out.println("CODENAME_LAYOUT " + tag + " round=" + ScreenProfile.isRoundUi(page)
                + " scrollPad=" + scroll.getPaddingLeft() + "," + scroll.getPaddingTop()
                + "," + scroll.getPaddingRight() + "," + scroll.getPaddingBottom()
                + " viewport=" + scroll.getWidth() + "x" + scroll.getHeight()
                + " contentHeight=" + callOnMain(() -> scroll.getChildAt(0).getHeight())
                + " maxScroll=" + maxScroll(page) + " titleSp=" + titleSp(page));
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
