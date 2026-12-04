package com.RobinNotBad.BiliClient.activity.player;

import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import org.junit.Test;

/**
 * 播放器「横屏矮屏 / 细长屏」阈值回归（2026-11-29 反馈：横屏时间/电量消失；
 * 2026-12-05 OPPO Watch 2/3 反馈：横屏后时间消失）。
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

    /**
     * 手表横屏：短边确实不足 300dp（进入紧凑模式），但长宽比接近正方形，
     * 不属于词典笔那种细长屏——顶栏时间/电量必须保留（OPPO Watch 2/3 反馈）。
     */
    @Test
    public void watchIsCompactButNotElongated() {
        // OPPO Watch 2：402×476 @326dpi，短边 197dp，长宽比 1.18
        assertTrue(PlayerActivity.isCompactLandscape(402, 326));
        assertFalse(PlayerActivity.isElongatedCompactLandscape(402, 476, 326));
        // 系统密度取 320 时短边 201dp，结论不变
        assertTrue(PlayerActivity.isCompactLandscape(402, 320));
        assertFalse(PlayerActivity.isElongatedCompactLandscape(402, 476, 320));

        // OPPO Watch 3：378×496 @326dpi，短边 186dp，长宽比 1.31
        assertTrue(PlayerActivity.isCompactLandscape(378, 326));
        assertFalse(PlayerActivity.isElongatedCompactLandscape(378, 496, 326));

        // 方屏手表 384×384 @320dpi：短边 192dp，长宽比 1.0
        assertTrue(PlayerActivity.isCompactLandscape(384, 320));
        assertFalse(PlayerActivity.isElongatedCompactLandscape(384, 384, 320));
    }

    /** 词典笔/点读笔（1280×720）仍是细长屏：电量/时钟维持原有收起行为 */
    @Test
    public void dictionaryPenRemainsElongated() {
        assertTrue(PlayerActivity.isElongatedCompactLandscape(720, 1280, 400));
    }

    /** 非矮屏不进入紧凑模式，长宽比条件也不生效 */
    @Test
    public void normalPhoneIsNeitherCompactNorElongated() {
        assertFalse(PlayerActivity.isCompactLandscape(1440, 640));
        assertFalse(PlayerActivity.isElongatedCompactLandscape(1440, 3168, 640));
    }

    /** 坏数据按"不是细长屏"处理 */
    @Test
    public void invalidInputsAreNotElongated() {
        assertFalse(PlayerActivity.isElongatedCompactLandscape(0, 0, 640));
        assertFalse(PlayerActivity.isElongatedCompactLandscape(720, 0, 400));
        assertFalse(PlayerActivity.isElongatedCompactLandscape(720, 1280, 0));
    }
}