package com.RobinNotBad.BiliClient.activity.settings;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

import android.app.Activity;
import android.app.Application;
import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;
import android.content.res.ColorStateList;
import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.graphics.drawable.ColorDrawable;
import android.graphics.drawable.GradientDrawable;
import android.os.Looper;
import android.text.Layout;
import android.view.View;
import android.view.ViewGroup;
import android.widget.TextView;

import androidx.core.content.ContextCompat;
import androidx.core.widget.TextViewCompat;
import androidx.test.core.app.ApplicationProvider;

import com.RobinNotBad.BiliClient.BiliTerminal;
import com.RobinNotBad.BiliClient.BuildConfig;
import com.RobinNotBad.BiliClient.R;
import com.RobinNotBad.BiliClient.ui.widget.VinlandSeaView;
import com.RobinNotBad.BiliClient.ui.widget.ClannadFamilyView;
import com.RobinNotBad.BiliClient.util.VersionCodenames;
import com.RobinNotBad.BiliClient.util.CenterThreadPool;
import com.RobinNotBad.BiliClient.util.RoundGeometry;
import com.RobinNotBad.BiliClient.util.ScreenProfile;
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

import java.lang.ref.WeakReference;
import java.util.concurrent.TimeUnit;

/**
 * 版本代号彩蛋页回归（2026-12-20）：按登记表填内容、用代号自己的配色、
 * 不同屏幕形态与界面缩放下文字都完整显示；代号不存在时安全退出；退出后可被回收。
 *
 * <p>只用合成偏好，不联网、不登录。
 */
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@RunWith(RobolectricTestRunner.class)
@Config(application = Application.class, qualifiers = "w192dp-h192dp-xhdpi",
        shadows = VersionCodenameActivityTest.Offline.class)
public class VersionCodenameActivityTest {
    @Implements(value = CenterThreadPool.class, isInAndroidSdk = false)
    public static class Offline {
        @Implementation
        protected static void run(Runnable networkOrDatabaseJob) {
            // 只测页面渲染，不连接账号或下载服务。
        }
    }

    private static final int[] TEXTS = {R.id.codename_caption, R.id.codename_title, R.id.codename_subtitle,
            R.id.codename_message, R.id.codename_footer};

    private Context previousContext;
    private SharedPreferences previousPrefs;
    private SharedPreferences prefs;

    @Before
    public void setUp() {
        previousContext = BiliTerminal.context;
        previousPrefs = SharedPreferencesUtil.sharedPreferences;
        Context app = ApplicationProvider.getApplicationContext();
        BiliTerminal.context = app;
        prefs = app.getSharedPreferences("test_version_codename", Context.MODE_PRIVATE);
        prefs.edit().clear().putBoolean("crash_report_enabled_v2", false).commit();
        SharedPreferencesUtil.sharedPreferences = prefs;
    }

    @After
    public void tearDown() {
        prefs.edit().clear().commit();
        SharedPreferencesUtil.sharedPreferences = previousPrefs;
        BiliTerminal.context = previousContext;
    }

    private ActivityController<VersionCodenameActivity> launch(Integer number) {
        Intent intent = new Intent(BiliTerminal.context, VersionCodenameActivity.class);
        if (number != null) intent.putExtra(VersionCodenameActivity.EXTRA_CODENAME_NUMBER, number);
        return Robolectric.buildActivity(VersionCodenameActivity.class, intent).setup();
    }

    @Test
    public void bindsVinlandFromRegistry() {
        try (ActivityController<VersionCodenameActivity> controller = launch(1)) {
            Activity page = idle(controller.get());
            assertEquals("VINLAND", text(page, R.id.codename_title));
            assertEquals("主标题用字距拉开，而不是在文案里塞空格", 0.18f,
                    ((TextView) page.findViewById(R.id.codename_title)).getLetterSpacing(), 0f);
            assertEquals("文兰", text(page, R.id.codename_subtitle));
            assertEquals("在大海的彼端，\n是尚未抵达的理想之地。", text(page, R.id.codename_message));
            assertEquals("顶部版本信息读实际版本名", "RE-BILITERMINAL · " + BuildConfig.VERSION_NAME,
                    text(page, R.id.codename_caption));
            assertEquals("Codename 001 · Vinland", text(page, R.id.codename_footer));
            assertEquals("返回关于", text(page, R.id.pageName));

            ViewGroup illustration = page.findViewById(R.id.codename_illustration);
            assertEquals(View.VISIBLE, illustration.getVisibility());
            assertEquals(1, illustration.getChildCount());
            assertTrue(illustration.getChildAt(0) instanceof VinlandSeaView);
            assertEquals("插画按 2:1 跟随内容宽度", illustration.getWidth() / 2f,
                    illustration.getHeight(), 1f);

            assertPalette(page);
            assertPageHasHeight(page);
            assertEveryTextIsComplete(page);
            assertEquals("正常宽度下主标题保持最大字号且不换行", 48f,
                    ((TextView) page.findViewById(R.id.codename_title)).getTextSize(), 0.5f);
            assertEquals("方屏不需要圆屏内缩", dp(page, 4),
                    page.findViewById(R.id.scrollView).getPaddingLeft());
        }
    }

    @Test
    public void unreleasedClannadCannotBeOpenedByNumberAlone() {
        try (ActivityController<VersionCodenameActivity> controller = launch(2)) {
            assertEquals(!VersionCodenames.canOpen(2, BuildConfig.VERSION_NAME, false, BuildConfig.DEBUG),
                    controller.get().isFinishing());
        }
    }

    @Test
    @Config(qualifiers = "w192dp-h192dp-notnight-xhdpi")
    public void clannadLightPreviewPaintsSixAccessibleDango() {
        assertClannad(false);
    }

    @Test
    @Config(qualifiers = "w107dp-h107dp-round-night-576dpi")
    public void clannadNightPreviewKeepsAccessibleDangoAndTextAtLargeScale() {
        prefs.edit().putBoolean(ScreenProfile.KEY_ROUND_ENABLED, true)
                .putString(ScreenProfile.KEY_MODE, ScreenProfile.MODE_NAME_ROUND).commit();
        assertClannad(true);
    }

    private void assertClannad(boolean night) {
        prefs.edit().putBoolean("developer", true)
                .putBoolean(SharedPreferencesUtil.DISABLE_ANIMATION, true).commit();
        try (ActivityController<VersionCodenameActivity> controller = launch(2)) {
            Activity page = idle(controller.get());
            assertFalse("explicit preview must open", page.isFinishing());
            assertEquals("Clannad", text(page, R.id.codename_title));
            assertEquals("だんご大家族", text(page, R.id.codename_subtitle));
            boolean preview = VersionCodenames.isClannadPreview(BuildConfig.VERSION_NAME, true, BuildConfig.DEBUG);
            assertEquals("RE-BILITERMINAL · " + BuildConfig.VERSION_NAME + (preview ? "\n开发预览" : ""),
                    text(page, R.id.codename_caption));
            assertEquals("Codename 002 · Clannad", text(page, R.id.codename_footer));
            assertEquals(color(page, night ? R.color.codename_002_night_title : R.color.codename_002_title),
                    ((TextView) page.findViewById(R.id.codename_title)).getCurrentTextColor());
            assertTrue(page.findViewById(android.R.id.content).getBackground() instanceof GradientDrawable);
            assertPageHasHeight(page);
            assertEveryTextIsComplete(page);
            ClannadFamilyView family = page.findViewById(R.id.codename_dango_family);
            assertEquals(6, family.getChildCount());
            assertTrue(family.getWidth() > 0 && family.getHeight() > 0);
            int[] palette = {R.color.codename_002_sakura, R.color.codename_002_leaf,
                    R.color.codename_002_yellow, R.color.codename_002_sky,
                    R.color.codename_002_cream, R.color.codename_002_lavender};
            Bitmap canvas = Bitmap.createBitmap(family.getWidth(), family.getHeight(), Bitmap.Config.ARGB_8888);
            try {
                family.draw(new Canvas(canvas));
                int i = 0;
                for (int row = 0; row < 3; row++) {
                    int lastRight = -1;
                    for (int col = 0; col <= row; col++) {
                        View child = family.getChildAt(i);
                        assertTrue(child.isClickable() && child.isLongClickable() && child.isFocusable());
                        assertEquals(page.getString(R.string.codename_002_dango_accessibility, i + 1),
                                child.getContentDescription());
                        assertTrue(child.getWidth() > 0 && child.getHeight() > 0);
                        assertTrue(child.getLeft() >= lastRight && child.getRight() <= family.getWidth());
                        assertEquals(family.getChildAt(i - col).getTop(), child.getTop());
                        lastRight = child.getRight();
                        assertEquals(color(page, palette[i]), canvas.getPixel(
                                child.getLeft() + child.getWidth() / 2,
                                child.getTop() + Math.round(child.getHeight() * .28f)));
                        assertTrue(child.performClick());
                        assertTrue(child.performLongClick());
                        assertFalse("关闭动画时不启动持续帧", family.hasTransientState());
                        i++;
                    }
                }
                assertTrue(family.getChildAt(0).getTop() < family.getChildAt(1).getTop());
                assertTrue(family.getChildAt(1).getTop() < family.getChildAt(3).getTop());
            } finally {
                canvas.recycle();
            }
        }
    }

    @Test
    public void unknownCodenameFinishesInsteadOfCrashing() {
        try (ActivityController<VersionCodenameActivity> controller = launch(999)) {
            Activity page = idle(controller.get());
            assertTrue("没有登记的代号应直接退回关于页", page.isFinishing());
            assertNotNull("退出过程不能崩", page.findViewById(android.R.id.content));
        }
    }

    @Test
    public void missingExtraFinishesInsteadOfCrashing() {
        try (ActivityController<VersionCodenameActivity> controller = launch(null)) {
            assertTrue(controller.get().isFinishing());
        }
    }

    @Test
    public void animationsDisabledLandsOnFinalStateAtOnce() {
        prefs.edit().putBoolean(SharedPreferencesUtil.DISABLE_ANIMATION, true).commit();
        try (ActivityController<VersionCodenameActivity> controller = launch(1)) {
            Activity page = idle(controller.get());
            View content = (View) page.findViewById(R.id.codename_card).getParent();
            assertEquals("关掉界面过渡动画后内容必须直接可见，不能停在透明", 1f, content.getAlpha(), 0f);
        }
    }

    @Test
    public void pageMarginsKeepTheWholeWindowInPageColor() {
        //「界面边距」让出的四周属于内容容器的 padding：容器的背景要把它们一起盖住
        prefs.edit().putInt("paddingH_percent", 8).putInt("paddingV_percent", 6).commit();
        try (ActivityController<VersionCodenameActivity> controller = launch(1)) {
            Activity page = idle(controller.get());
            View contentFrame = page.findViewById(android.R.id.content);
            assertTrue("界面边距应仍然生效", contentFrame.getPaddingLeft() > 0 && contentFrame.getPaddingTop() > 0);
            assertEquals("内容容器（含边距区域）整窗铺代号自己的底色",
                    color(page, R.color.codename_001_page),
                    ((ColorDrawable) contentFrame.getBackground()).getColor());
            assertPageHasHeight(page);
        }
    }

    @Test
    @Config(qualifiers = "w360dp-h640dp-xhdpi")
    public void phoneWidthKeepsTitleOnOneLineAtFullSize() {
        try (ActivityController<VersionCodenameActivity> controller = launch(1)) {
            Activity page = idle(controller.get());
            TextView title = page.findViewById(R.id.codename_title);
            assertEquals(1, title.getLineCount());
            assertEquals(48f, title.getTextSize(), 0.5f);
            assertPageHasHeight(page);
            assertEveryTextIsComplete(page);
        }
    }

    @Test
    @Config(qualifiers = "w360dp-h640dp-xhdpi")
    public void regularWidthUsesTheAirierCardRhythm() {
        //常规手机宽度：按参考图的留白节奏——卡片内边距 16dp、两侧再让 6dp
        try (ActivityController<VersionCodenameActivity> controller = launch(1)) {
            Activity page = idle(controller.get());
            assertCardInsets(page, 16, 6);
        }
    }

    @Test
    @Config(qualifiers = "w600dp-h900dp-xhdpi")
    public void wideScreenCapsTheCardAndCentersIt() {
        //平板/横屏：卡片不超过最大宽度并居中，插画不会跟着无限放大
        try (ActivityController<VersionCodenameActivity> controller = launch(1)) {
            Activity page = idle(controller.get());
            assertCardInsets(page, 16, 6);
            View card = page.findViewById(R.id.codename_card);
            assertEquals(dp(page, 336), card.getWidth());
            ViewGroup column = (ViewGroup) card.getParent();
            assertEquals("卡片在内容列里水平居中", (column.getWidth() - card.getWidth()) / 2,
                    card.getLeft());
            assertTrue("插画跟随卡片宽度", page.findViewById(R.id.codename_illustration).getWidth() <= card.getWidth());
        }
    }

    @Test
    public void messageKeepsNormalLineHeightsInBothRhythms() {
        //setLineSpacing 的参数顺序是 (额外行距, 倍率)：传反了会把每一行撑成几百像素高
        assertLineHeights(8, 1.0f);
        prefs.edit().putFloat("dpi", 1.5f).commit();
        assertLineHeights(8, 1.5f);
        prefs.edit().putFloat("dpi", 1.0f).commit();
    }

    @Test
    @Config(qualifiers = "w360dp-h640dp-xhdpi")
    public void regularWidthGivesTheMessageAnAirierRhythm() {
        try (ActivityController<VersionCodenameActivity> controller = launch(1)) {
            Activity page = idle(controller.get());
            TextView message = page.findViewById(R.id.codename_message);
            Layout layout = message.getLayout();
            assertEquals(2, layout.getLineCount());
            //两行之间多出 12dp 的空行感，行高仍然只有一个字的量级（CJK 行高本身约 1.9 倍字号）
            assertTrue("line height " + (layout.getLineBottom(0) - layout.getLineTop(0)),
                    layout.getLineBottom(0) - layout.getLineTop(0) <= message.getTextSize() * 3f);
            assertTrue(layout.getLineBottom(0) - layout.getLineTop(0) >= dp(page, 30));
        }
    }

    @Test
    @Config(qualifiers = "w411dp-h914dp-xxhdpi")
    public void tallScreenCentresTheCardLikeAPoster() {
        //内容不足一屏：卡片在顶栏与屏幕底部之间竖直居中，整页像一张海报，而不是吊在顶上
        try (ActivityController<VersionCodenameActivity> controller = launch(1)) {
            Activity page = idle(controller.get());
            View card = page.findViewById(R.id.codename_card);
            ViewGroup column = (ViewGroup) card.getParent();
            ViewGroup scroll = page.findViewById(R.id.scrollView);
            assertTrue("内容不足一屏时不应可滚动", column.getHeight() <= scroll.getHeight());
            assertTrue("卡片应竖直居中：上留白 " + card.getTop() + "，下留白 " + (column.getHeight() - card.getBottom()),
                    Math.abs(card.getTop() - (column.getHeight() - card.getBottom())) <= dp(page, 2));
            assertCardInsets(page, 16, 6);
        }
    }

    @Test
    public void compactWidthGivesTheSpaceBackToContent() {
        //默认配置 192dp 宽（手表，或开了大字号的小屏手机）：留白收紧，宽度让给文字和插画
        try (ActivityController<VersionCodenameActivity> controller = launch(1)) {
            Activity page = idle(controller.get());
            assertCardInsets(page, 8, 0);
        }
    }

    @Test
    public void titleTrackingFallsBackToSpacesWhereLetterSpacingIsUnavailable() {
        TextView title = new TextView(ApplicationProvider.getApplicationContext());
        title.setText("VINLAND");
        VersionCodenameActivity.spreadTitleTracking(title, false);
        assertEquals("V I N L A N D", title.getText().toString());
        assertEquals("退回方案不动字号与字距属性", 0f, title.getLetterSpacing(), 0f);

        title = new TextView(ApplicationProvider.getApplicationContext());
        title.setText("VINLAND");
        VersionCodenameActivity.spreadTitleTracking(title, true);
        assertEquals("VINLAND", title.getText().toString());
        assertEquals(0.18f, title.getLetterSpacing(), 0f);
    }

    @Test
    @Config(qualifiers = "w192dp-h192dp-round-xhdpi")
    public void roundScreenKeepsColumnInsideSafeWidth() {
        prefs.edit().putBoolean(ScreenProfile.KEY_ROUND_ENABLED, true).commit();
        try (ActivityController<VersionCodenameActivity> controller = launch(1)) {
            Activity page = idle(controller.get());
            ScreenProfile.Profile profile = ScreenProfile.current(page);
            assertTrue(profile.toString(), profile.roundUi);
            View scroll = page.findViewById(R.id.scrollView);
            assertEquals(profile.contentInsetH, scroll.getPaddingLeft());
            assertEquals(scroll.getPaddingLeft(), scroll.getPaddingRight());
            assertEquals("内容列不超出圆屏安全列宽", profile.contentWidth,
                    scroll.getWidth() - scroll.getPaddingLeft() - scroll.getPaddingRight());

            //圆屏上下余量在布局回调里补；留出后首尾内容才能滚进圆内
            Shadows.shadowOf(Looper.getMainLooper()).idleFor(300, TimeUnit.MILLISECONDS);
            assertPageHasHeight(page);
            assertTrue("圆屏底部要留出让末尾内容滚进圆内的余量：" + scroll.getPaddingBottom(),
                    scroll.getPaddingBottom() > dp(page, 20));
            assertTrue(RoundGeometry.verticalInsetForWidth(profile.widthPx, profile.heightPx,
                    page.findViewById(R.id.codename_card).getWidth()) > 0);

            TextView title = page.findViewById(R.id.codename_title);
            assertEquals("圆屏手表上主标题仍然单行", 1, title.getLineCount());
            assertTrue("放不下时缩小字号：" + title.getTextSize(), title.getTextSize() < 48f);
            assertEveryTextIsComplete(page);
            assertInsideCircle(page, R.id.pageName);
        }
    }

    @Test
    @Config(qualifiers = "w107dp-h107dp-576dpi")
    public void largeUiScaleKeepsEveryTextComplete() {
        //384×384 的圆表开到 1.8 倍界面缩放：安全列宽只剩约 70dp
        prefs.edit().putBoolean(ScreenProfile.KEY_ROUND_ENABLED, true).commit();
        try (ActivityController<VersionCodenameActivity> controller = launch(1)) {
            Activity page = idle(controller.get());
            TextView title = page.findViewById(R.id.codename_title);
            assertEquals("主标题不换行", 1, title.getLineCount());
            assertTrue("主标题缩到能放下为止：" + title.getTextSize() / 3.6f + "sp",
                    title.getTextSize() <= 86.4f + 0.5f);
            assertPageHasHeight(page);
            assertEveryTextIsComplete(page);
            ViewGroup scroll = page.findViewById(R.id.scrollView);
            assertTrue("内容超高时允许纵向滚动", scroll.getChildAt(0).getHeight() > scroll.getHeight());
        }
    }

    @Test
    public void closedPageCanBeGarbageCollected() throws Exception {
        WeakReference<Activity> reference = openAndClose();
        //框架会在主线程留几条延时收尾消息（滚动条渐隐、动画帧回调），到期才放手；
        //先把这段时间走完再回收，剩下的引用就只可能来自页面自己
        Shadows.shadowOf(Looper.getMainLooper()).idleFor(4, TimeUnit.SECONDS);
        for (int attempt = 0; attempt < 10 && reference.get() != null; attempt++) {
            System.gc();
            System.runFinalization();
            Thread.sleep(50);
            Shadows.shadowOf(Looper.getMainLooper()).idle();
        }
        assertNull("代号页退出后仍被引用：页面自身不应持有 Activity", reference.get());
    }

    private WeakReference<Activity> openAndClose() {
        ActivityController<VersionCodenameActivity> controller = launch(1);
        Activity page = idle(controller.get());
        assertFalse(page.isFinishing());
        controller.close();
        return new WeakReference<>(page);
    }

    // ---------------------------------------------------------------- 断言

    private static Activity idle(Activity page) {
        Shadows.shadowOf(Looper.getMainLooper()).idle();
        return page;
    }

    private static String text(Activity page, int id) {
        return ((TextView) page.findViewById(id)).getText().toString();
    }

    private static int dp(Activity page, int dp) {
        return Math.round(dp * page.getResources().getDisplayMetrics().density);
    }

    private static int color(Activity page, int colorRes) {
        return ContextCompat.getColor(page, colorRes);
    }

    /** 内容区必须真的有高度：顶栏之下是滚动区，滚动区里是内容列。 */
    private static void assertCardInsets(Activity page, int paddingDp, int insetDp) {
        View card = page.findViewById(R.id.codename_card);
        assertEquals(dp(page, paddingDp), card.getPaddingLeft());
        assertEquals(dp(page, paddingDp), card.getPaddingRight());
        assertEquals(dp(page, paddingDp), card.getPaddingTop());
        assertEquals(dp(page, paddingDp), card.getPaddingBottom());
        ViewGroup.LayoutParams params = card.getLayoutParams();
        assertTrue(params instanceof ViewGroup.MarginLayoutParams);
        assertEquals(dp(page, insetDp), ((ViewGroup.MarginLayoutParams) params).leftMargin);
        assertEquals(dp(page, insetDp), ((ViewGroup.MarginLayoutParams) params).rightMargin);
    }

    private void assertLineHeights(int expectedPaddingDp, float scale) {
        try (ActivityController<VersionCodenameActivity> controller = launch(1)) {
            Activity page = idle(controller.get());
            TextView message = page.findViewById(R.id.codename_message);
            Layout layout = message.getLayout();
            assertTrue(layout.getLineCount() >= 2);
            for (int line = 0; line < layout.getLineCount(); line++) {
                float height = layout.getLineBottom(line) - layout.getLineTop(line);
                assertTrue("scale " + scale + " line " + line + " height " + height + " vs text " + message.getTextSize(),
                        height <= message.getTextSize() * 2.4f);
            }
            assertCardInsets(page, expectedPaddingDp, 0);
        }
    }

    private static void assertPageHasHeight(Activity page) {
        ViewGroup scroll = page.findViewById(R.id.scrollView);
        assertTrue("滚动区被压成了 0 高", scroll.getHeight() > 0);
        assertTrue("滚动区在顶栏下方", scroll.getTop() >= page.findViewById(R.id.top).getBottom());
        assertTrue("页面有内容", scroll.getChildAt(0).getHeight() > 0);
    }

    private static void assertPalette(Activity page) {
        assertEquals("整页（含界面边距让出的四周）使用代号自己的底色", color(page, R.color.codename_001_page),
                ((ColorDrawable) page.findViewById(android.R.id.content).getBackground()).getColor());
        assertEquals(color(page, R.color.codename_001_card),
                ((GradientDrawable) page.findViewById(R.id.codename_card).getBackground()).getColor().getDefaultColor());
        assertEquals(color(page, R.color.codename_001_title),
                ((TextView) page.findViewById(R.id.codename_title)).getCurrentTextColor());
        assertEquals(color(page, R.color.codename_001_secondary),
                ((TextView) page.findViewById(R.id.codename_subtitle)).getCurrentTextColor());
        assertEquals(color(page, R.color.codename_001_message),
                ((TextView) page.findViewById(R.id.codename_message)).getCurrentTextColor());
        assertEquals(color(page, R.color.codename_001_footer),
                ((TextView) page.findViewById(R.id.codename_footer)).getCurrentTextColor());
        assertEquals(color(page, R.color.codename_001_divider),
                ((ColorDrawable) page.findViewById(R.id.codename_divider).getBackground()).getColor());

        //顶栏：标题与返回箭头同色，时钟用次要色
        TextView pageName = page.findViewById(R.id.pageName);
        assertEquals(color(page, R.color.codename_001_title), pageName.getCurrentTextColor());
        ColorStateList tint = TextViewCompat.getCompoundDrawableTintList(pageName);
        assertNotNull(tint);
        assertEquals(color(page, R.color.codename_001_title), tint.getDefaultColor());
        assertEquals(color(page, R.color.codename_001_secondary),
                ((TextView) page.findViewById(R.id.timeText)).getCurrentTextColor());
    }

    /** 文字完整：每一行都没有省略、没有超出可用宽度，行数与高度都不被裁。 */
    /** 这一行文字的实际占宽：去掉行尾空白。换行处留在行末的空格不显示，但 Layout.getLineWidth 会把它算进去。 */
    private static float visibleLineWidth(TextView view, int line) {
        Layout layout = view.getLayout();
        CharSequence text = view.getText().subSequence(layout.getLineStart(line), layout.getLineEnd(line));
        int end = text.length();
        while (end > 0 && Character.isWhitespace(text.charAt(end - 1))) end--;
        return layout.getPaint().measureText(text, 0, end);
    }

    private static void assertEveryTextIsComplete(Activity page) {
        for (int id : TEXTS) {
            TextView view = page.findViewById(id);
            Layout layout = view.getLayout();
            assertNotNull("文字没有完成排版：" + view.getResources().getResourceEntryName(id), layout);
            String name = view.getResources().getResourceEntryName(id);
            int available = view.getWidth() - view.getCompoundPaddingLeft() - view.getCompoundPaddingRight();
            assertTrue(name + "：可用宽度应大于 0", available > 0);
            for (int line = 0; line < layout.getLineCount(); line++) {
                assertEquals(name + "：第 " + line + " 行被省略", 0, layout.getEllipsisCount(line));
                float width = visibleLineWidth(view, line);
                assertTrue(name + "：第 " + line + " 行溢出（" + width + " > " + available + "）",
                        width <= available + 1f);
            }
            assertTrue(name + "：文字高度被裁切（" + layout.getHeight() + " > " + view.getHeight() + "）",
                    layout.getHeight() <= view.getHeight() + 1);
        }
    }

    private static void assertInsideCircle(Activity page, int id) {
        View view = page.findViewById(id);
        android.graphics.Rect bounds = new android.graphics.Rect();
        assertTrue(view.getGlobalVisibleRect(bounds));
        int radius = view.getRootView().getWidth() / 2;
        assertTrue("顶栏文字出圆", RoundGeometry.maxCornerDepth(bounds, radius, radius, radius) <= 1);
    }
}
