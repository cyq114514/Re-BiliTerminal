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
    public void crownUpScrollsSameDirectionAsDrag() {
        //测38：表冠 axis>0（上滚）→ scroll 减小，与手指向上滑同向。
        assertEquals(1f, QookieQuickPanelView.crownScrollAfter(2f, 1f, 4f), 0.001f);
        assertEquals(3f, QookieQuickPanelView.crownScrollAfter(2f, -1f, 4f), 0.001f);
        //到头钳制
        assertEquals(0f, QookieQuickPanelView.crownScrollAfter(0f, 1f, 4f), 0.001f);
        assertEquals(4f, QookieQuickPanelView.crownScrollAfter(4f, -1f, 4f), 0.001f);
    }

    @Test
    public void orbitCenterMovedFurtherRight() {
        //测38：除数从 3 减到 2.2，圆心更靠右（同样 radius 下 x 更大）。
        int cx = QookieQuickPanelView.orbitCenterX(1000, 150);
        int oldCx = 1000 + Math.round(150f / 3f);
        assertTrue("圆心应比测37更靠右", cx > oldCx);
    }

    @Test
    public void dismissButtonSitsAtRightEdgeMiddle() {
        //测38：收起按钮 x 在圆心左侧 r*0.72（即靠屏幕右缘），y 与轨道中心齐平。
        int[] p = QookieQuickPanelView.dismissButtonPosition(1000, 500, 150);
        assertEquals(500, p[1]);
        assertTrue("收起按钮应在屏幕右缘附近", p[0] > 800);
        assertTrue("收起按钮不应超出屏幕", p[0] < 1000);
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
}
