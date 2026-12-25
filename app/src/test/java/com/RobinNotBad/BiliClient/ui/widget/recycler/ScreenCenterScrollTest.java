package com.RobinNotBad.BiliClient.ui.widget.recycler;

import org.junit.Test;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

/**
 * 屏幕正中滚动的 padding 计算（纯算术）。
 *
 * <p>核心：padding 以「屏幕物理中心」为基准，而非列表可视区中心。
 * 列表顶边因顶栏下移，若按列表中心算会偏下——本测试钉住正确口径。
 */
public class ScreenCenterScrollTest {

    @Test
    public void roundEdgeMinimumComposesWithoutDoublePadding() {
        assertEquals(40, ScreenCenterScroll.insetWithEdgeMinimum(6, 40, 20));
        assertEquals(34, ScreenCenterScroll.insetWithEdgeMinimum(6, 10, 40));
        assertEquals(34, ScreenCenterScroll.insetWithEdgeMinimum(6, 0, 40));
        assertEquals(0, ScreenCenterScroll.insetWithEdgeMinimum(6, 0, 4));
    }

    @Test
    public void firstItemTopEdgeCentersOnScreen() {
        //测29 边缘对齐：首卡「上边缘」落到屏幕中心。屏幕中心 240、列表顶边 60 → 顶 padding=180。
        //与卡片高度无关（不再减 card/2），因此不会出现「下方空白过大而上方无空白」。
        assertEquals(180, ScreenCenterScroll.computeTopPadding(240, 60, 120));
        assertEquals(180, ScreenCenterScroll.computeTopPadding(240, 60, 40));
    }

    @Test
    public void lastItemBottomEdgeCentersOnScreen() {
        //末卡「下边缘」落到屏幕中心：列表底边 460 - 屏幕中心 240 = 220，与卡片高无关。
        assertEquals(220, ScreenCenterScroll.computeBottomPadding(460, 240, 120));
        assertEquals(220, ScreenCenterScroll.computeBottomPadding(460, 240, 40));
    }

    @Test
    public void gapExpandsEdgeMargin() {
        //上下留白 dp 换算成像素后直接加到边缘 padding 上：正数让边缘离中心更远
        assertEquals(200, ScreenCenterScroll.computeTopPadding(240, 60, 120, 20));
        assertEquals(240, ScreenCenterScroll.computeBottomPadding(460, 240, 120, 20));
        //负留白按 0 处理
        assertEquals(180, ScreenCenterScroll.computeTopPadding(240, 60, 120, -20));
    }

    @Test
    public void noPaddingWhenAlreadyCenteredOrInvalid() {
        //边缘已越过屏幕中心（差值为负）→ 0：列表顶边(90) >= 屏幕中心(80)
        assertEquals(0, ScreenCenterScroll.computeTopPadding(80, 90, 120));
        //列表底边(120) <= 屏幕中心(240) → 0
        assertEquals(0, ScreenCenterScroll.computeBottomPadding(120, 240, 120));
        //无效输入 → 0
        assertEquals(0, ScreenCenterScroll.computeTopPadding(0, 60, 120));
        assertEquals(0, ScreenCenterScroll.computeTopPadding(240, -1, 120));
        assertEquals(0, ScreenCenterScroll.computeBottomPadding(0, 240, 120));
    }

    @Test
    public void estimateCardHeightTest() {
        assertEquals(0, ScreenCenterScroll.estimateCardHeight(0));
        assertEquals(0, ScreenCenterScroll.estimateCardHeight(-100));
        assertEquals(200, ScreenCenterScroll.estimateCardHeight(500)); // 40%
    }

    @Test
    public void pageTipsDefaultOffRestoresAutomaticSpacing() {
        assertFalse(ScreenCenterScroll.shouldInset(false, false, true, false));
        assertFalse(ScreenCenterScroll.shouldInset(false, false, false, false));
        assertTrue(ScreenCenterScroll.shouldInset(false, false, true, true));
        assertFalse(ScreenCenterScroll.shouldInset(false, false, false, true));
    }

    @Test
    public void explicitInsetIsIndependentOfPageTips() {
        assertTrue(ScreenCenterScroll.shouldInset(true, true, false, false));
        assertFalse(ScreenCenterScroll.shouldInset(true, false, true, true));
    }

    @Test
    public void fixedInsetIsConstantRegardlessOfGeometry() {
        //测32：padding 改为固定内缩，不再随屏幕中心/列表边界变化（「空白太大」修复）。
        assertEquals(16, ScreenCenterScroll.fixedInsetPadding(16));
        assertEquals(0, ScreenCenterScroll.fixedInsetPadding(0));
        //负数钳到 0
        assertEquals(0, ScreenCenterScroll.fixedInsetPadding(-20));
        //默认内缩需容纳一行 tips 文字（14sp≈20dp + 上下留白），且远小于旧半屏留白
        assertEquals(40, ScreenCenterScroll.DEFAULT_INSET_DP);
    }

    @Test
    public void bottomOnlyInsetKeepsTopAtZero() {
        //视频详情页分区内缩：顶部恒为 0（英雄区交给几何收口，避免标题被顶出圆），
        //底部仍拿到完整内缩（末行滚到底不被圆角切）。钉住「两个都选」的纯算术口径。
        assertEquals(0, ScreenCenterScroll.bottomOnlyTopPadding());
        assertEquals(40, ScreenCenterScroll.bottomOnlyPadding(40));
        assertEquals(0, ScreenCenterScroll.bottomOnlyPadding(0));
        assertEquals(0, ScreenCenterScroll.bottomOnlyPadding(-20));
        //底部内缩与常规固定内缩同值：只砍顶部、不砍底部
        for (int gap : new int[]{0, 8, 40, 100}) {
            assertEquals(ScreenCenterScroll.fixedInsetPadding(gap),
                    ScreenCenterScroll.bottomOnlyPadding(gap));
        }
    }

    @Test
    public void readingInsetsClampScrollToRoundSafeBand() {
        //384 圆表整页详情：滚动区 y=53..384，内容列宽 344 的整宽安全带为 [107,277]。
        int[] showText = ScreenCenterScroll.readingInsets(true, 53, 331, 384, 107, 80, 32, 331, 110);
        assertEquals(54, showText[0]);   //107-53：顶边下推到安全带起点
        assertEquals(107, showText[1]);  //384-277：滚到底时不落入圆角

        //公告弹窗：滚动区 y=12..294，安全带 [116,268] → 顶部按几何 104，底部不足最小留白补到 32
        int[] dialog = ScreenCenterScroll.readingInsets(true, 12, 282, 384, 116, 80, 32, 282, 96);
        assertEquals(104, dialog[0]);
        assertEquals(32, dialog[1]);

        //顶栏已把视口推入安全带时，顶部仍保留最小可见留空，底部按几何补到安全带下沿
        int[] pushed = ScreenCenterScroll.readingInsets(true, 100, 284, 384, 79, 80, 32, 284, 96);
        assertEquals(32, pushed[0]);
        assertEquals(79, pushed[1]);
    }

    @Test
    public void readingInsetsKeepMinimumBandWhenScreenVerySmall() {
        //整屏视口 384 高、安全带要求上下各 150，但至少要露出 300 正文（预算只剩 84）：
        //上下按比例压到 42/42，正文带仍是 300，不被内缩挤没
        int[] tight = ScreenCenterScroll.readingInsets(true, 0, 384, 384, 150, 80, 32, 384, 300);
        assertEquals(42, tight[0]);
        assertEquals(42, tight[1]);
        assertEquals(300, 384 - tight[0] - tight[1]);
    }

    @Test
    public void readingInsetsFallBackToFixedGapOffRoundScreen() {
        //方屏：上下对称固定内缩，受最少可视内容约束
        int[] normal = ScreenCenterScroll.readingInsets(false, 0, 300, 300, 0, 80, 32, 300, 100);
        assertEquals(80, normal[0]);
        assertEquals(80, normal[1]);
        //gap 过大时压缩到预算的一半（300-100=200 → 各 100）
        int[] hugeGap = ScreenCenterScroll.readingInsets(false, 0, 300, 300, 0, 150, 32, 300, 100);
        assertEquals(100, hugeGap[0]);
        assertEquals(100, hugeGap[1]);
        //无效高度不内缩
        assertEquals(0, ScreenCenterScroll.readingInsets(false, 0, 0, 0, 0, 80, 32, 0, 0)[0]);
    }

    @Test
    public void readingSidePaddingCentersNarrowColumn() {
        //384 滚动区、子布局自带 24px 水平 padding、目标正文列 332：富余 28 → 左右各 14
        assertEquals(14, ScreenCenterScroll.readingSidePadding(384, 24, 332));
        //已经比目标还窄：不加边距
        assertEquals(0, ScreenCenterScroll.readingSidePadding(320, 24, 332));
        //刚好相等也不加
        assertEquals(0, ScreenCenterScroll.readingSidePadding(356, 24, 332));
        //可读带目标比例小于列表的 0.65，给正文列留更多高度
        assertEquals(0.5f, ScreenCenterScroll.READING_BAND_RATIO, 0.0001f);
        assertEquals(16, ScreenCenterScroll.READING_MIN_GAP_DP);
    }
}
