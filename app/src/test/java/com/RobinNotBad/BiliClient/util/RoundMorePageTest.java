package com.RobinNotBad.BiliClient.util;

import static org.junit.Assert.assertEquals;

import org.junit.Test;

/** 圆屏「更多」页滚轮几何与连续滚动函数的纯函数测试。 */
public class RoundMorePageTest {

    @Test
    public void layoutScaleFitsCommonRoundWatchHeights() {
        //233dp 圆屏（OPPO 等）：(233-46)/180 ≈ 1.04×，菜单整体放大到合适大小
        assertEquals(1.039f, RoundMorePage.layoutScale(233f), 0.001f);
        //192dp 标准小圆屏：(192-46)/180 ≈ 0.81×，5 行仍落在标题与底部之间
        assertEquals(0.811f, RoundMorePage.layoutScale(192f), 0.001f);
        //异常/极小高度不至于缩到看不见
        assertEquals(0.60f, RoundMorePage.layoutScale(80f), 0.001f);
        assertEquals(1f, RoundMorePage.layoutScale(0f), 0.001f);
        assertEquals(1f, RoundMorePage.layoutScale(-10f), 0.001f);
    }

    @Test
    public void positionMapsContinuouslyAcrossSlots() {
        //中心距离 0/1/2 对应 0/42/74dp，区间内线性插值、区间外按每项 32dp 外推
        assertEquals(0f, RoundMorePage.offsetDpForPosition(0f), 0.001f);
        assertEquals(42f, RoundMorePage.offsetDpForPosition(1f), 0.001f);
        assertEquals(74f, RoundMorePage.offsetDpForPosition(2f), 0.001f);
        assertEquals(-42f, RoundMorePage.offsetDpForPosition(-1f), 0.001f);
        assertEquals(21f, RoundMorePage.offsetDpForPosition(0.5f), 0.001f);
        assertEquals(58f, RoundMorePage.offsetDpForPosition(1.5f), 0.001f);
        assertEquals(90f, RoundMorePage.offsetDpForPosition(2.5f), 0.001f);
        //偏移随位置单调递增，拖动过程中不会回跳
        float last = -1000f;
        for (float rel = -2.5f; rel <= 2.5f; rel += 0.1f) {
            float y = RoundMorePage.offsetDpForPosition(rel);
            if (rel > -2.5f) {
                org.junit.Assert.assertTrue("偏移必须单调递增", y > last - 0.0001f);
            }
            assertEquals("偏移应左右对称", y, -RoundMorePage.offsetDpForPosition(-rel), 0.001f);
            last = y;
        }
    }

    @Test
    public void scaleAndAlphaChangeContinuously() {
        //中心最大，向外连续缩小/变淡，到 2.6 处完全淡出
        assertEquals(1f, RoundMorePage.scaleForPosition(0f), 0.001f);
        assertEquals(0.86f, RoundMorePage.scaleForPosition(1f), 0.001f);
        assertEquals(0.70f, RoundMorePage.scaleForPosition(2f), 0.001f);
        assertEquals(0.62f, RoundMorePage.scaleForPosition(3f), 0.001f);
        assertEquals(0.93f, RoundMorePage.scaleForPosition(0.5f), 0.001f);

        assertEquals(1f, RoundMorePage.alphaForPosition(0f), 0.001f);
        assertEquals(0.90f, RoundMorePage.alphaForPosition(1f), 0.001f);
        assertEquals(0.55f, RoundMorePage.alphaForPosition(2f), 0.001f);
        assertEquals(0f, RoundMorePage.alphaForPosition(2.6f), 0.001f);
        assertEquals(0f, RoundMorePage.alphaForPosition(4f), 0.001f);
        //相邻位置之间没有跳变（相邻 0.05 项的差值都很小）
        float prevScale = RoundMorePage.scaleForPosition(0f);
        float prevAlpha = RoundMorePage.alphaForPosition(0f);
        for (float rel = 0.05f; rel <= 2.6f; rel += 0.05f) {
            float s = RoundMorePage.scaleForPosition(rel);
            float a = RoundMorePage.alphaForPosition(rel);
            org.junit.Assert.assertTrue("缩放不应跳变", prevScale - s < 0.03f);
            org.junit.Assert.assertTrue("透明度不应跳变", prevAlpha - a < 0.05f);
            prevScale = s;
            prevAlpha = a;
        }
    }
}
