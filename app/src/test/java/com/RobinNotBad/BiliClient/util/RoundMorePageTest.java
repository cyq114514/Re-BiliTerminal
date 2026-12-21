package com.RobinNotBad.BiliClient.util;

import static org.junit.Assert.assertEquals;

import org.junit.Test;

/** 圆屏「更多」页按屏高自适应缩放的纯函数测试。 */
public class RoundMorePageTest {

    @Test
    public void layoutScaleFitsCommonRoundWatchHeights() {
        //233dp 圆屏（OPPO 等）：略放大到上限 1.10×
        assertEquals(1.10f, RoundMorePage.layoutScale(233f), 0.001f);
        //192dp 标准小圆屏：(192-70)/128 ≈ 0.95×，5 行总高仍落在标题与底部页码之间
        assertEquals(0.953f, RoundMorePage.layoutScale(192f), 0.001f);
        //异常/极小高度不至于缩到看不见
        assertEquals(0.60f, RoundMorePage.layoutScale(80f), 0.001f);
        assertEquals(1f, RoundMorePage.layoutScale(0f), 0.001f);
        assertEquals(1f, RoundMorePage.layoutScale(-10f), 0.001f);
    }
}
