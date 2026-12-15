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
}
