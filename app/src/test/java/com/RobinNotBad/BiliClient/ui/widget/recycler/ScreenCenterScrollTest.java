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
    public void firstItemCentersOnScreen() {
        //屏幕高 480 → 中心 240；列表顶边 60（顶栏占 60）；卡片高 120
        //顶部 padding = 240 - 60 - 60 = 120 → 首卡中心落在 60+120+60=240（屏幕正中）
        assertEquals(120, ScreenCenterScroll.computeTopPadding(240, 60, 120));
    }

    @Test
    public void lastItemCentersOnScreen() {
        //列表底边 460（顶栏 60 + 列表高 400）；屏幕中心 240；卡片高 120
        //底部 padding = 460 - 240 - 60 = 160 → 末卡中心落在 460-160-60=240（屏幕正中）
        assertEquals(160, ScreenCenterScroll.computeBottomPadding(460, 240, 120));
    }

    @Test
    public void distinctFromListCenter() {
        //证明与旧版「列表可视区中心」不同：列表 60~460 可视中心=260，屏幕中心=240。
        //顶部 padding=120（屏幕口径）；旧版会按列表高 400 算 (400-120)/2=140，偏下 20px。
        assertEquals(120, ScreenCenterScroll.computeTopPadding(240, 60, 120));
        assertEquals(140, (400 - 120) / 2);
    }

    @Test
    public void noPaddingWhenAlreadyCenteredOrInvalid() {
        //卡片中心已在屏幕中心附近（差值为负）→ 0
        assertEquals(0, ScreenCenterScroll.computeTopPadding(100, 90, 120));
        assertEquals(0, ScreenCenterScroll.computeBottomPadding(120, 240, 120));
        //无效输入 → 0
        assertEquals(0, ScreenCenterScroll.computeTopPadding(0, 60, 120));
        assertEquals(0, ScreenCenterScroll.computeTopPadding(240, -1, 120));
        assertEquals(0, ScreenCenterScroll.computeBottomPadding(0, 240, 120));
    }

    @Test
    public void cardHeightClampedToZero() {
        //卡片高度未知/非法（<=0）按 0 处理，padding = 中心 - 顶边
        assertEquals(180, ScreenCenterScroll.computeTopPadding(240, 60, 0));
        assertEquals(180, ScreenCenterScroll.computeTopPadding(240, 60, -10));
    }

    @Test
    public void combineTopPaddingTakesMaxNotSum() {
        //刷新 chip 预留 42dp*密度，取像素示例 126；屏幕正中所需 200 → 取较大 200，不累加
        assertEquals(200, ScreenCenterScroll.combineTopPadding(200, 126));
        //屏幕正中关闭（0）时至少留 chip 空间，chip 不会压住第一张卡片
        assertEquals(126, ScreenCenterScroll.combineTopPadding(0, 126));
        //两者都 0
        assertEquals(0, ScreenCenterScroll.combineTopPadding(0, 0));
        //负数按 0
        assertEquals(126, ScreenCenterScroll.combineTopPadding(-5, 126));
    }

    @Test
    public void estimateCardHeightTest() {
        assertEquals(0, ScreenCenterScroll.estimateCardHeight(0));
        assertEquals(0, ScreenCenterScroll.estimateCardHeight(-100));
        assertEquals(200, ScreenCenterScroll.estimateCardHeight(500)); // 40%
    }

    @Test
    public void chipReserveOnlyWhenChipPresent() {
        //测27：chip 是 swipeRefreshLayout 的兄弟（非列表直接兄弟），旧版只看直接父容器
        //导致预留恒为 0、刷新按钮压住下方内容。策略：同一内容容器里有 chip 就预留。
        int reserve = 126; // 42dp * density 3
        assertEquals(126, ScreenCenterScroll.chipReserve(true, reserve));
        assertEquals(0, ScreenCenterScroll.chipReserve(false, reserve));
        assertEquals(0, ScreenCenterScroll.chipReserve(true, -5));
    }

    @Test
    public void chipReserveStillAppliesWhenCenterScrollOff() {
        //屏幕正中关闭（centerPadding=0）时，chip 预留仍须生效，否则 chip 压第一张卡片
        assertEquals(126, ScreenCenterScroll.combineTopPadding(0,
                ScreenCenterScroll.chipReserve(true, 126)));
        //无 chip 且正中关闭：顶 padding 为 0，列表回到原始位置
        assertEquals(0, ScreenCenterScroll.combineTopPadding(0,
                ScreenCenterScroll.chipReserve(false, 126)));
    }
}
