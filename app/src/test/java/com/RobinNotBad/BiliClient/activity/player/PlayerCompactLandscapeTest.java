package com.RobinNotBad.BiliClient.activity.player;

import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import org.junit.Test;

/**
 * 播放器「横屏矮屏」阈值回归（2026-11-29 反馈：横屏时间/电量消失）。
 *
 * <p>判定必须用<b>物理</b>短边（出厂 dpi 折算），不能用 {@code ToolsUtil.dp2px}：
 * 后者读的是当前 Resources 的 density，「界面缩放」会通过
 * {@code configuration.densityDpi} 把它整体放大，等于把 300dp 阈值一起放大。
 */
public class PlayerCompactLandscapeTest {

    /** 常见 2K 手机横屏：1440×3168 @640dpi，短边 = 360dp，不是矮屏 */
    @Test
    public void normalPhoneLandscapeIsNotCompact() {
        assertFalse(PlayerActivity.isCompactLandscape(1440, 640));
    }

    /**
     * 同一块屏，界面放大后 Resources density 会被改写成 896dpi。
     * 旧口径把 1440px 按 896dpi 折算成 257dp → 误判矮屏（时钟/电量被隐藏）；
     * 新口径固定用出厂密度，判定不随缩放变化。
     */
    @Test
    public void uiScaleMustNotChangeTheVerdict() {
        int shortSidePx = 1440;
        assertFalse("按出厂 640dpi 折算 360dp，界面缩放不应把它变成矮屏",
                PlayerActivity.isCompactLandscape(shortSidePx, 640));
        assertTrue("旧口径：按缩放后的 896dpi 折算只有 257dp，会误判",
                PlayerActivity.isCompactLandscape(shortSidePx, 896));
    }

    /** 真正的矮屏（词典笔/720p 小屏），仍应触发压缩 */
    @Test
    public void genuinelyShortScreenIsCompact() {
        // 1280×720 @400dpi：短边 720px = 288dp
        assertTrue(PlayerActivity.isCompactLandscape(720, 400));
        // 800×480 @240dpi：短边 320dp，不属于矮屏
        assertFalse(PlayerActivity.isCompactLandscape(480, 240));
    }

    /** 坏数据（尺寸/dpi 为 0）按"不是矮屏"处理，避免除零或整屏误压 */
    @Test
    public void invalidInputsAreNotCompact() {
        assertFalse(PlayerActivity.isCompactLandscape(0, 640));
        assertFalse(PlayerActivity.isCompactLandscape(1440, 0));
    }
}