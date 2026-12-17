package com.RobinNotBad.BiliClient.ui.widget.recycler;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertTrue;

import org.junit.Test;

/**
 * 正中滚动留白示例 tips 单测：钉死「文字绘制在上下留白区竖直中点」。
 */
public class CenterGapTipsDrawableTest {

    @Test
    public void tipBaselinesAreCenteredInTheGap() {
        // 顶部留白 [0,200) → 中点 100；基线 = 100 - offset
        assertEquals(100f - 5f, CenterGapTipsDrawable.topBaselineY(0, 200, 5f), 0.001f);
        // 底部留白 (800,1000] → 中点 900；基线 = 900 - offset
        assertEquals(900f - 5f, CenterGapTipsDrawable.bottomBaselineY(1000, 200, 5f), 0.001f);
        // bounds 非 0 起点同样正确
        assertEquals(50f + 40f, CenterGapTipsDrawable.topBaselineY(50, 80, 0f), 0.001f);
    }

    @Test
    public void defaultsAreNonEmptyPlaceholders() {
        assertTrue(CenterGapTipsDrawable.DEFAULT_TOP_TIP.length() > 0);
        assertTrue(CenterGapTipsDrawable.DEFAULT_BOTTOM_TIP.length() > 0);
    }
}
