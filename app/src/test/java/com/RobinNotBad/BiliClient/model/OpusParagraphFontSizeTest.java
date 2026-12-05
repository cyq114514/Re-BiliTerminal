package com.RobinNotBad.BiliClient.model;

import static org.junit.Assert.assertEquals;

import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.RobolectricTestRunner;

/**
 * 专栏/动态正文字号的换算测试。
 *
 * <p>回归背景：服务端会把超长正文整段下发 {@code font_size: 0}，按 0 挂
 * {@code RelativeSizeSpan} 后每个字形宽高都是 0，整段正文高度只剩几像素（表现为一片空白）。
 * 这里钉住 0/负数一律按 1.0 处理，正常字号仍按比例缩放。
 */
@RunWith(RobolectricTestRunner.class)
public class OpusParagraphFontSizeTest {

    private static final float DELTA = 0.0001f;

    @Test
    public void zeroAndNegativeFontSizeFallBackToOriginal() {
        assertEquals(1.0f, OpusParagraph.fontSizeScale(0), DELTA);
        assertEquals(1.0f, OpusParagraph.fontSizeScale(-3), DELTA);
    }

    @Test
    public void normalFontSizeKeepsRatio() {
        assertEquals(1.0f, OpusParagraph.fontSizeScale(17), DELTA);
        assertEquals(2.0f, OpusParagraph.fontSizeScale(34), DELTA);
        assertEquals(8f / 17f, OpusParagraph.fontSizeScale(8), DELTA);
    }
}
