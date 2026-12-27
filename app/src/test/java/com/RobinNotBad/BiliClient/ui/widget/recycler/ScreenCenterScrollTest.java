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
    public void roundEdgePaddingStaysStableWhenListHeightChanges() {
        // 表冠触底加载更多提示条显隐会改变列表高度；圆屏内缩不能跟着高度跳动。
        int[] first = ScreenCenterScroll.resolveRoundEdgePadding(0, 0, 80, 80, 185, 40, 600);
        int[] second = ScreenCenterScroll.resolveRoundEdgePadding(0, 0, 80, 80, 185, 40, 560);
        assertEquals(145, first[0]);
        assertEquals(185, first[1]);
        assertEquals(first[0], second[0]);
        assertEquals(first[1], second[1]);
    }

    @Test
    public void roundEdgePaddingKeepsFixedMinimumNearTop() {
        int[] padding = ScreenCenterScroll.resolveRoundEdgePadding(0, 0, 80, 80, 100, 40, 600);
        // 顶部安全区已覆盖到列表顶时仍保留固定内缩，不缩回 0；
        // 底部按圆屏安全区取值，不受列表位置影响。
        assertEquals(80, padding[0]);
        assertEquals(100, padding[1]);
    }

    @Test
    public void roundEdgePaddingScalesDownOnlyWhenListIsTooShort() {
        int[] padding = ScreenCenterScroll.resolveRoundEdgePadding(0, 0, 80, 80, 185, 40, 200);
        assertTrue(padding[0] > 0);
        assertTrue(padding[1] > padding[0]);
        assertTrue("不能把列表可视区压没", padding[0] + padding[1] <= 199);
    }
}
