package com.RobinNotBad.BiliClient.ui.widget;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertTrue;

import org.junit.Test;

/** qookie 右缘快捷面板几何纯函数单测（测37）。 */
public class QookieQuickPanelViewTest {

    @Test
    public void angleZeroPointsLeftFromOrbitCenter() {
        int[] p = QookieQuickPanelView.slotPosition(0f, 1000, 500, 200);
        assertEquals(800, p[0]);
        assertEquals(500, p[1]);
    }

    @Test
    public void positiveAngleGoesUpNegativeGoesDown() {
        int[] up = QookieQuickPanelView.slotPosition(30f, 1000, 500, 200);
        int[] down = QookieQuickPanelView.slotPosition(-30f, 1000, 500, 200);
        assertTrue("正角应在圆心上方", up[1] < 500);
        assertTrue("负角应在圆心下方", down[1] > 500);
        assertEquals("同一 |angle| 横坐标相同", up[0], down[0]);
    }

    @Test
    public void fadeWindowMatchesPlayerStyle() {
        assertEquals(1f, QookieQuickPanelView.slotFadeAlpha(0f, 40f, 58f), 0.001f);
        assertEquals(1f, QookieQuickPanelView.slotFadeAlpha(40f, 40f, 58f), 0.001f);
        assertEquals(0f, QookieQuickPanelView.slotFadeAlpha(58f, 40f, 58f), 0.001f);
        assertEquals(0f, QookieQuickPanelView.slotFadeAlpha(80f, 40f, 58f), 0.001f);
        float mid = QookieQuickPanelView.slotFadeAlpha(49f, 40f, 58f);
        assertTrue(mid > 0f && mid < 1f);
    }

    @Test
    public void sizeClamped() {
        assertEquals(60, QookieQuickPanelView.clampSizePercent(10));
        assertEquals(160, QookieQuickPanelView.clampSizePercent(999));
        assertEquals(100, QookieQuickPanelView.clampSizePercent(100));
        assertEquals(130, QookieQuickPanelView.clampSizePercent(130));
    }

    @Test
    public void stepAngleKeepsSlotsDistinct() {
        //相邻槽位 18° 步进，在 radius=200 上足够分开（弧长 > 60px）
        double arc = 200 * Math.toRadians(QookieQuickPanelView.SLOT_STEP_DEG);
        assertTrue("弧长应大于按钮半径级别", arc > 60);
    }

    @Test
    public void dragUpMovesButtonsUp_scrollDecreases() {
        //测38：手指向上滑 dy<0 → scroll 减小（与修复前相反），松手吸附前方向一致。
        float scrolled = QookieQuickPanelView.dragScrollAfter(2f, -50f, 50f, 4f);
        assertTrue("上滑应使 scroll 减小", scrolled < 2f);
        assertEquals(1f, scrolled, 0.001f);
        //下滑则 scroll 增大
        float down = QookieQuickPanelView.dragScrollAfter(2f, 50f, 50f, 4f);
        assertEquals(3f, down, 0.001f);
    }

    @Test
    public void crownAxisPositiveMovesScrollForward() {
        //本轮：真机表冠 axis 符号与旧假设相反，axis>0 应让 scroll 增大。
        assertEquals(3f, QookieQuickPanelView.crownScrollAfter(2f, 1f, 4f), 0.001f);
        assertEquals(1f, QookieQuickPanelView.crownScrollAfter(2f, -1f, 4f), 0.001f);
        //到头钳制
        assertEquals(4f, QookieQuickPanelView.crownScrollAfter(4f, 1f, 4f), 0.001f);
        assertEquals(0f, QookieQuickPanelView.crownScrollAfter(0f, -1f, 4f), 0.001f);
    }

    @Test
    public void orbitCenterMovedFurtherRight() {
        //测38：除数从 3 减到 2.2，圆心更靠右（同样 radius 下 x 更大）。
        int cx = QookieQuickPanelView.orbitCenterX(1000, 150);
        int oldCx = 1000 + Math.round(150f / 3f);
        assertTrue("圆心应比测37更靠右", cx > oldCx);
    }

    @Test
    public void labelSitsToTheRightOfButton() {
        //测39：名称贴在图标右侧、与图标垂直居中对齐；撤销了旧的右侧收起按钮。
        //icon(中心 500,500) buttonPx=48 labelW=96 labelH=20 gap=4
        int[] p = QookieQuickPanelView.labelPosition(500, 500, 48, 96, 20, 4);
        assertEquals("名称左缘 = 图标右缘 + 间距", 500 + 24 + 4, p[0]);
        assertEquals("名称垂直居中 = 图标中心 - 半高", 500 - 10, p[1]);
        assertTrue("名称应在图标右侧", p[0] > 500);
    }

    @Test
    public void horizontalOffsetMovesOrbitCenter() {
        int base = QookieQuickPanelView.orbitCenterX(1000, 150);
        assertEquals(base + 30, QookieQuickPanelView.orbitCenterX(1000, 150, 30));
        assertEquals(base - 30, QookieQuickPanelView.orbitCenterX(1000, 150, -30));
        assertTrue("正数应右移", QookieQuickPanelView.orbitCenterX(1000, 150, 30) > base);
        assertTrue("负数应左移", QookieQuickPanelView.orbitCenterX(1000, 150, -30) < base);
    }

    @Test
    public void offsetAndLabelSizeAreClamped() {
        //开发者复核意见：偏移从 ±240dp 收紧到 ±80dp，避免把按钮推出屏幕
        assertEquals(80f, QookieQuickPanelView.clampHorizontalOffsetDp(999f), 0.001f);
        assertEquals(-80f, QookieQuickPanelView.clampHorizontalOffsetDp(-999f), 0.001f);
        assertEquals(0f, QookieQuickPanelView.clampHorizontalOffsetDp(0f), 0.001f);
        assertEquals(8f, QookieQuickPanelView.clampLabelTextSizeSp(1f), 0.001f);
        assertEquals(24f, QookieQuickPanelView.clampLabelTextSizeSp(99f), 0.001f);
        assertEquals(11f, QookieQuickPanelView.clampLabelTextSizeSp(11f), 0.001f);
    }

    @Test
    public void popScaleInterpolatesFromStartToFull() {
        //测39补充：弹出动画缩放从 0.86 插值到 1，并钳制越界进度。
        assertEquals(QookieQuickPanelView.POP_SCALE_START,
                QookieQuickPanelView.popScaleAt(0f), 0.001f);
        assertEquals(1f, QookieQuickPanelView.popScaleAt(1f), 0.001f);
        assertEquals(0.93f, QookieQuickPanelView.popScaleAt(0.5f), 0.001f);
        assertEquals(QookieQuickPanelView.POP_SCALE_START,
                QookieQuickPanelView.popScaleAt(-1f), 0.001f);
        assertEquals(1f, QookieQuickPanelView.popScaleAt(2f), 0.001f);
    }

    @Test
    public void unreadBadgeTextFoldsLargeCounts() {
        assertEquals(null, QookieQuickPanelView.unreadBadgeText(0));
        assertEquals(null, QookieQuickPanelView.unreadBadgeText(-3));
        assertEquals("1", QookieQuickPanelView.unreadBadgeText(1));
        assertEquals("9", QookieQuickPanelView.unreadBadgeText(9));
        assertEquals("99", QookieQuickPanelView.unreadBadgeText(99));
        assertEquals("99+", QookieQuickPanelView.unreadBadgeText(100));
        assertEquals("99+", QookieQuickPanelView.unreadBadgeText(9999));
    }

    @Test
    public void overlayBoundsIsNarrowStripNotFullScreen() {
        //本轮：判定区缩到右侧弧槽窄条，不再是全屏：宽度远小于屏宽，且覆盖可见按钮与竖向弧。
        int[] b = QookieQuickPanelView.overlayBounds(1000, 800, 150, 48, 0, 12, 120);
        int stripW = b[2] - b[0];
        assertTrue("判定区应远窄于全屏", stripW < 1000 / 3);
        assertTrue("判定区宽度不小于下限", stripW >= 120);
        assertEquals("右缘到屏幕右缘", 1000, b[2]);
        assertTrue("判定区应覆盖中点竖向", b[1] < 400 && b[3] > 400);
        assertTrue("判定区应落在屏内", b[0] >= 0 && b[1] >= 0 && b[3] <= 800);
    }

    @Test
    public void overlayBoundsCoversVisibleSlotsUnderOffset() {
        //负偏移把按钮往左移时，判定区左缘应跟着左移，仍覆盖最左可见按钮(cx-radius)。
        int[] base = QookieQuickPanelView.overlayBounds(1000, 800, 150, 48, 0, 12, 120);
        int[] shifted = QookieQuickPanelView.overlayBounds(1000, 800, 150, 48, -80, 12, 120);
        assertTrue("左移偏移应扩大判定区左缘", shifted[0] < base[0]);
        int cx = QookieQuickPanelView.orbitCenterX(1000, 150, -80);
        assertTrue("判定区应覆盖最左可见按钮", shifted[0] <= cx - 150);
        assertTrue("判定区右缘仍到屏幕右缘", shifted[2] == 1000);
    }

    @Test
    public void overlayBoundsClampsOnSmallScreen() {
        //小屏上各边钳进屏内，不越界、不出现 top>bottom。
        int[] b = QookieQuickPanelView.overlayBounds(400, 400, 150, 48, 0, 12, 120);
        assertTrue(b[0] >= 0 && b[1] >= 0 && b[2] <= 400 && b[3] <= 400);
        assertTrue(b[3] >= b[1]);
        assertTrue(b[2] >= b[0]);
    }

    @Test
    public void trackColorKeepsHueButLowersAlpha() {
        //测38：轨道背景保留主题色 RGB，仅把 alpha 压到约 22%。
        int primary = 0xFF336699;
        int track = QookieQuickPanelView.trackColor(primary);
        assertEquals("R 分量应保持", 0x33, (track >>> 16) & 0xFF);
        assertEquals("G 分量应保持", 0x66, (track >>> 8) & 0xFF);
        assertEquals("B 分量应保持", 0x99, track & 0xFF);
        assertTrue("轨道 alpha 应明显低于不透明", ((track >>> 24) & 0xFF) < 80);
    }

    @Test
    public void dismissGestureClassifiesTapScrollAndRightSwipe() {
        float slop = 10f, right = 60f;
        //几乎没动 → TAP（点击空白收起）
        assertEquals(QookieQuickPanelView.DismissGesture.TAP,
                QookieQuickPanelView.classifyDismissGesture(2f, 3f, slop, right));
        //纵向滑动 → SCROLL（收起并放行滚动）
        assertEquals(QookieQuickPanelView.DismissGesture.SCROLL,
                QookieQuickPanelView.classifyDismissGesture(3f, 40f, slop, right));
        //左滑 → SCROLL
        assertEquals(QookieQuickPanelView.DismissGesture.SCROLL,
                QookieQuickPanelView.classifyDismissGesture(-40f, 2f, slop, right));
        //右滑且横向占优 → RIGHT_SWIPE（收起并消费，阻止窗口右滑退出）
        assertEquals(QookieQuickPanelView.DismissGesture.RIGHT_SWIPE,
                QookieQuickPanelView.classifyDismissGesture(80f, 10f, slop, right));
        //斜向右下、横向不占优 → 不算右滑，按滑动处理
        assertEquals(QookieQuickPanelView.DismissGesture.SCROLL,
                QookieQuickPanelView.classifyDismissGesture(70f, 70f, slop, right));
    }

    @Test
    public void consumedDismissGesturesMustCancelUnderlyingPress() {
        //本轮修复：消费手势（TAP/RIGHT_SWIPE）前必须补发 CANCEL，
        //否则底层 View 因 DOWN 放行而残留长按计时器，误触发 onLongClick。
        assertTrue("点空白消费手势需补 CANCEL",
                QookieQuickPanelView.shouldCancelUnderlyingOnDismiss(
                        QookieQuickPanelView.DismissGesture.TAP));
        assertTrue("右滑消费手势需补 CANCEL",
                QookieQuickPanelView.shouldCancelUnderlyingOnDismiss(
                        QookieQuickPanelView.DismissGesture.RIGHT_SWIPE));
        //SCROLL 是放行、底层自己处理，不补 CANCEL（否则会打断页面滚动）。
        org.junit.Assert.assertFalse("滑动放行手势不补 CANCEL",
                QookieQuickPanelView.shouldCancelUnderlyingOnDismiss(
                        QookieQuickPanelView.DismissGesture.SCROLL));
        org.junit.Assert.assertFalse("NONE 不补 CANCEL",
                QookieQuickPanelView.shouldCancelUnderlyingOnDismiss(
                        QookieQuickPanelView.DismissGesture.NONE));
    }
}
