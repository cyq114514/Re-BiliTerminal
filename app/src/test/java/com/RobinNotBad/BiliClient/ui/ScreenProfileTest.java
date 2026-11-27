package com.RobinNotBad.BiliClient.ui;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import com.RobinNotBad.BiliClient.util.ScreenProfile;

import org.junit.Test;

/**
 * 屏幕形态判定与派生布局参数测试。
 *
 * <p>这里钉的是「同一台设备在所有页面得出同一个结论」这件事本身：
 * <ul>
 *   <li>三态模式（自动/强制圆屏/强制方屏）如何折算成 {@code roundUi}；</li>
 *   <li>设备形态与用户强制设置冲突时谁优先；</li>
 *   <li>384×384 圆表上的内缩值必须与改造前实测一致（52px / 67px / 内容宽 280px）。</li>
 * </ul>
 *
 * <p>纯 JUnit：{@link ScreenProfile#of} 不触碰 Android 框架。
 */
public class ScreenProfileTest {

    private static final int W = 384;
    private static final int H = 384;
    private static final float DENSITY = 2f;

    private static ScreenProfile.Profile round(boolean enabled) {
        return ScreenProfile.of(W, H, DENSITY, true, ScreenProfile.MODE_AUTO, enabled);
    }

    // ------------------------------------------------------------------ 模式解析

    @Test
    public void parseModeFallsBackToAuto() {
        assertEquals(ScreenProfile.MODE_AUTO, ScreenProfile.parseMode(null));
        assertEquals(ScreenProfile.MODE_AUTO, ScreenProfile.parseMode(""));
        assertEquals(ScreenProfile.MODE_AUTO, ScreenProfile.parseMode("garbage"));
        assertEquals(ScreenProfile.MODE_ROUND, ScreenProfile.parseMode("round"));
        assertEquals(ScreenProfile.MODE_ROUND, ScreenProfile.parseMode("ROUND"));
        assertEquals(ScreenProfile.MODE_SQUARE, ScreenProfile.parseMode("square"));
    }

    @Test
    public void modeStringRoundTrips() {
        for (int mode : new int[]{ScreenProfile.MODE_AUTO, ScreenProfile.MODE_ROUND, ScreenProfile.MODE_SQUARE}) {
            assertEquals(mode, ScreenProfile.parseMode(ScreenProfile.modeToString(mode)));
        }
        // 非法 mode 归一化为自动，不把界面顶到某个强制模式
        assertEquals(ScreenProfile.MODE_AUTO, ScreenProfile.normalizeMode(99));
        assertEquals(ScreenProfile.MODE_AUTO, ScreenProfile.normalizeMode(-1));
    }

    // ------------------------------------------------------------------ roundUi 折算

    @Test
    public void autoModeFollowsDevice() {
        assertTrue(ScreenProfile.of(W, H, DENSITY, true,
                ScreenProfile.MODE_AUTO, true).roundUi);
        assertFalse(ScreenProfile.of(W, H, DENSITY, false,
                ScreenProfile.MODE_AUTO, true).roundUi);
    }

    @Test
    public void forcedModesIgnoreDevice() {
        // 圆屏手机/方屏手表上要能强制成圆屏
        assertTrue(ScreenProfile.of(W, H, DENSITY, false,
                ScreenProfile.MODE_ROUND, true).roundUi);
        // 圆形设备上想看满幅内容
        assertFalse(ScreenProfile.of(W, H, DENSITY, true,
                ScreenProfile.MODE_SQUARE, true).roundUi);
    }

    @Test
    public void disabledAlwaysWins() {
        for (int mode : new int[]{ScreenProfile.MODE_AUTO, ScreenProfile.MODE_ROUND, ScreenProfile.MODE_SQUARE}) {
            ScreenProfile.Profile profile = ScreenProfile.of(W, H, DENSITY, true, mode, false);
            assertFalse(profile.roundUi);
            assertFalse(profile.specialPagesRound);
            assertEquals(0, profile.contentInsetH);
            assertEquals(0, profile.contentInsetV);
            assertEquals(W, profile.contentWidth);
        }
    }

    /**
     * 特殊布局页（播放器/看图/短视频）沿用旧口径：开关打开即生效，只被「强制方屏」否定。
     * 这条口径必须是独立字段，不能和 {@code roundUi} 混用，否则会顺手改掉手机上的播放器行为。
     */
    @Test
    public void specialPagesKeepLegacySwitchSemantics() {
        assertTrue(ScreenProfile.of(W, H, DENSITY, false,
                ScreenProfile.MODE_AUTO, true).specialPagesRound);
        assertTrue(ScreenProfile.of(W, H, DENSITY, true,
                ScreenProfile.MODE_ROUND, true).specialPagesRound);
        assertFalse(ScreenProfile.of(W, H, DENSITY, true,
                ScreenProfile.MODE_SQUARE, true).specialPagesRound);
        assertFalse(ScreenProfile.of(W, H, DENSITY, true,
                ScreenProfile.MODE_AUTO, false).specialPagesRound);
    }

    // ------------------------------------------------------------------ 派生内缩

    /** 改造前 384 圆表：水平 round(384*0.12)+3dp=52，底部 61+6=67，内容宽 280 */
    @Test
    public void roundWatchInsetsMatchLegacyMeasuredValues() {
        ScreenProfile.Profile profile = round(true);
        assertEquals(192, profile.radius);
        assertEquals(52, profile.contentInsetH);
        assertEquals(280, profile.contentWidth);
        assertEquals(67, profile.contentInsetV);
        assertEquals(262, profile.bandHeight);
        // 内容列四角必须落在圆内（含 3dp 余量，实际是负值）
        assertTrue(profile.contentColumnDepth() <= 0f);
    }

    @Test
    public void nonRoundKeepsFullWidth() {
        ScreenProfile.Profile profile = ScreenProfile.of(1080, 1920, 3f, false,
                ScreenProfile.MODE_AUTO, true);
        assertFalse(profile.roundUi);
        assertEquals(0, profile.contentInsetH);
        assertEquals(1080, profile.contentWidth);
        assertEquals(0f, profile.contentColumnDepth(), 0f);
    }

    @Test
    public void insetsStayProportionalAcrossWatchSizes() {
        // 320 圆表也要给出非零且有意义的列宽，而不是靠固定百分比硬凑
        ScreenProfile.Profile p320 = ScreenProfile.of(320, 320, 2f, true,
                ScreenProfile.MODE_AUTO, true);
        assertTrue(p320.contentWidth > 0 && p320.contentWidth < 320);
        assertTrue(p320.contentColumnDepth() <= 0f);
        // 454 大圆表同理
        ScreenProfile.Profile p454 = ScreenProfile.of(454, 454, 2f, true,
                ScreenProfile.MODE_AUTO, true);
        assertTrue(p454.contentWidth > p320.contentWidth);
        assertTrue(p454.contentColumnDepth() <= 0f);
    }

    // ------------------------------------------------------------------ 健壮性

    @Test
    public void degenerateSizesDoNotCrash() {
        ScreenProfile.Profile zero = ScreenProfile.of(0, 0, 0f, true,
                ScreenProfile.MODE_ROUND, true);
        // density 非法回退 1，不能让 dp() 除零
        assertEquals(1f, zero.density, 0.001f);
        assertEquals(0, zero.radius);

        ScreenProfile.Profile negative = ScreenProfile.of(-100, -100, 2f, true,
                ScreenProfile.MODE_ROUND, true);
        assertEquals(0, negative.widthPx);
        assertFalse(negative.contentWidth < 0);
    }

    @Test
    public void dpConversionFollowsDensity() {
        assertEquals(6, round(true).dp(3f));
        assertEquals(6, ScreenProfile.of(1080, 1920, 3f, false,
                ScreenProfile.MODE_AUTO, true).dp(2f));
    }
}
