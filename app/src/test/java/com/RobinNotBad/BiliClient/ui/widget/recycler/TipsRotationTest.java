package com.RobinNotBad.BiliClient.ui.widget.recycler;

import static org.junit.Assert.assertArrayEquals;

import org.junit.Test;

/** tips 轮换：已展示下标串解析的纯逻辑单测（容错非法片段、去重、保序）。 */
public class TipsRotationTest {

    @Test
    public void parsesIndicesInOrder() {
        assertArrayEquals(new int[]{3, 1, 7}, ScreenCenterScroll.parseShownTipIndices("3,1,7"));
    }

    @Test
    public void toleratesBlankAndInvalid() {
        assertArrayEquals(new int[]{2, 5},
                ScreenCenterScroll.parseShownTipIndices(" 2 , x ,5,,abc, "));
    }

    @Test
    public void dedupesKeepingFirstOccurrence() {
        assertArrayEquals(new int[]{4, 9}, ScreenCenterScroll.parseShownTipIndices("4,9,4,9"));
    }

    @Test
    public void emptyInputReturnsEmpty() {
        assertArrayEquals(new int[0], ScreenCenterScroll.parseShownTipIndices(null));
        assertArrayEquals(new int[0], ScreenCenterScroll.parseShownTipIndices(""));
    }
}
