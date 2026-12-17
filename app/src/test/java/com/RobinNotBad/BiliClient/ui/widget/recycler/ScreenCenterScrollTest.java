package com.RobinNotBad.BiliClient.ui.widget.recycler;

import org.junit.Test;

import static org.junit.Assert.assertEquals;

/**
 * 屏幕正中滚动的 padding 计算（纯算术）。
 *
 * <p>核心：padding 以「屏幕物理中心」为基准，而非列表可视区中心。
 * 列表顶边因顶栏下移，若按列表中心算会偏下——本测试钉住正确口径。
 */
public class ScreenCenterScrollTest {

    @Test
    public void insetsRequireOptInAndQookieOnRoundScreen() {
        for (int mask = 0; mask < 8; mask++) {
            assertEquals(mask == 7, ScreenCenterScroll.insetAllowed(
                    (mask & 1) != 0, (mask & 2) != 0, (mask & 4) != 0));
        }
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
    public void fixedInsetIsConstantRegardlessOfGeometry() {
        //测32：padding 改为固定内缩，不再随屏幕中心/列表边界变化（「空白太大」修复）。
        assertEquals(16, ScreenCenterScroll.fixedInsetPadding(16));
        assertEquals(0, ScreenCenterScroll.fixedInsetPadding(0));
        //负数钳到 0
        assertEquals(0, ScreenCenterScroll.fixedInsetPadding(-20));
        //默认内缩需容纳一行 tips 文字（14sp≈20dp + 上下留白），且远小于旧半屏留白
        assertEquals(40, ScreenCenterScroll.DEFAULT_INSET_DP);
    }
}
