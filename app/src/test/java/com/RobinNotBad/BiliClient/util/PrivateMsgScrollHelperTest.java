package com.RobinNotBad.BiliClient.util;

import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import org.junit.Test;

/**
 * 私信「加载更多」触发条件单测（修复「滚动一点就加载更多并跳回、永远滚不上去」）。
 */
public class PrivateMsgScrollHelperTest {

    @Test
    public void loadsOnlyAtHistoryTopDraggingUp() {
        // 首项可见、贴顶、向上拖(dy<0) → 触发
        assertTrue(PrivateMsgScrollHelper.shouldLoadMoreOnDrag(0, 4, 40, -12));
        assertTrue(PrivateMsgScrollHelper.shouldLoadMoreOnDrag(0, 0, 40, -3));
        assertTrue(PrivateMsgScrollHelper.shouldLoadMoreOnDrag(-1, 10, 40, -6));
    }

    @Test
    public void neverLoadsWhenScrollingDownOrNotAtTop() {
        // 向下拖(看新消息) → 不触发
        assertFalse(PrivateMsgScrollHelper.shouldLoadMoreOnDrag(0, 0, 40, 8));
        assertFalse(PrivateMsgScrollHelper.shouldLoadMoreOnDrag(0, 0, 40, 0));
        // 顶部还有旧消息(position>0) → 不触发
        assertFalse(PrivateMsgScrollHelper.shouldLoadMoreOnDrag(3, 0, 40, -12));
        // 首项离顶部还远(超出容差) → 不触发（避免滚动一点就误判到顶）
        assertFalse(PrivateMsgScrollHelper.shouldLoadMoreOnDrag(0, 120, 40, -12));
    }

    @Test
    public void thresholdClampsNegativeToZero() {
        // 负容差按 0 处理：仅当首项 top<=0 才触发
        assertFalse(PrivateMsgScrollHelper.shouldLoadMoreOnDrag(0, 1, -10, -5));
        assertTrue(PrivateMsgScrollHelper.shouldLoadMoreOnDrag(0, 0, -10, -5));
    }

    @Test
    public void programmaticScrollNeverHidesComposer() {
        // 测37：新消息插入/自动置底的程序性滚动，dy 再大也不收起输入区
        assertFalse(PrivateMsgScrollHelper.shouldHideComposerOnScroll(30, true));
        assertFalse(PrivateMsgScrollHelper.shouldHideComposerOnScroll(-30, true));
        assertFalse(PrivateMsgScrollHelper.shouldHideComposerOnScroll(1, true));
    }

    @Test
    public void userScrollHidesComposerButZeroDoesNot() {
        // 用户真实滚动任一方向都收起；dy=0 不收起
        assertTrue(PrivateMsgScrollHelper.shouldHideComposerOnScroll(6, false));
        assertTrue(PrivateMsgScrollHelper.shouldHideComposerOnScroll(-2, false));
        assertFalse(PrivateMsgScrollHelper.shouldHideComposerOnScroll(0, false));
        assertFalse(PrivateMsgScrollHelper.shouldHideComposerOnScroll(0, true));
    }

    @Test
    public void nearBottomUsesThreshold() {
        // 距底部在阈值内算「在底部」（含边界），超出则不算
        assertTrue(PrivateMsgScrollHelper.isNearBottom(0, 60));
        assertTrue(PrivateMsgScrollHelper.isNearBottom(60, 60));
        assertTrue(PrivateMsgScrollHelper.isNearBottom(45, 60));
        assertFalse(PrivateMsgScrollHelper.isNearBottom(61, 60));
        // 负距离与负阈值按 0 处理：阈值 0 时只有贴底(true)，否则 false
        assertTrue(PrivateMsgScrollHelper.isNearBottom(-5, 0));
        assertFalse(PrivateMsgScrollHelper.isNearBottom(1, -10));
    }
    @Test
    public void followUsesRealDecoratedTailAndNeverEstimatedScrollbarUnits() {
        assertFalse(PrivateMsgScrollHelper.followTail(true, 10, true, 325, 340, 15, 0));
        assertTrue(PrivateMsgScrollHelper.followTail(false, 10, true, 325, 340, 15, 0));
        assertFalse(PrivateMsgScrollHelper.followTail(false, 10, false, 0, 340, 15, 60));
        assertFalse(PrivateMsgScrollHelper.followTail(false, 10, true, 390, 340, 15, 60));
        assertTrue(PrivateMsgScrollHelper.followTail(true, 10, true, 385, 340, 15, 60));
    }
}
