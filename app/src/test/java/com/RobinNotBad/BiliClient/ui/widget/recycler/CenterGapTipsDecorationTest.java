package com.RobinNotBad.BiliClient.ui.widget.recycler;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import android.graphics.Rect;

import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.annotation.Config;

/**
 * 测32：随内容滚动 tips 的纯逻辑单测（命中判定 + 页面显隐）。
 * 需 Robolectric：returnDefaultValues=true 下 android.graphics.Rect 方法返回默认值，必须真实现。
 */
@RunWith(RobolectricTestRunner.class)
@Config(sdk = 33)
public class CenterGapTipsDecorationTest {

    @Test
    public void hitTestFindsTopAndBottomTips() {
        Rect top = new Rect(0, 0, 360, 40);
        Rect bottom = new Rect(0, 800, 360, 840);
        assertEquals(CenterGapTipsDecoration.TOP,
                CenterGapTipsDecoration.hitTest(180, 20, top, bottom));
        assertEquals(CenterGapTipsDecoration.BOTTOM,
                CenterGapTipsDecoration.hitTest(180, 820, top, bottom));
        assertEquals(CenterGapTipsDecoration.NONE,
                CenterGapTipsDecoration.hitTest(180, 400, top, bottom));
        //命中矩形外的 x 不算
        assertEquals(CenterGapTipsDecoration.NONE,
                CenterGapTipsDecoration.hitTest(400, 20, top, bottom));
    }

    @Test
    public void fitToWidthTruncatesLongText() {
        assertEquals("原文", CenterGapTipsDecoration.fitToWidth("原文", 40f, 100f));
        assertEquals("", CenterGapTipsDecoration.fitToWidth("", 0f, 100f));
        String longText = "这是一段很长很长的回声洞文案需要被截断";
        String fitted = CenterGapTipsDecoration.fitToWidth(longText, 200f, 100f);
        assertTrue("应截断并加省略号，实际=" + fitted, fitted.endsWith("…"));
        assertTrue("截断后应更短", fitted.length() < longText.length());
    }

    @Test
    public void emptyRectNeverHits() {
        Rect empty = new Rect();
        Rect bottom = new Rect(0, 800, 360, 840);
        assertEquals(CenterGapTipsDecoration.NONE,
                CenterGapTipsDecoration.hitTest(180, 20, empty, bottom));
        assertEquals(CenterGapTipsDecoration.NONE,
                CenterGapTipsDecoration.hitTest(180, 20, null, null));
    }

    @Test
    public void hiddenPagesDoNotShowTips() {
        //搜索页 / 设置页 / 发私信页不显示 tips（测36）
        assertFalse(CenterGapTipsDecoration.showTipsOn("SearchActivity"));
        assertFalse(CenterGapTipsDecoration.showTipsOn("SearchVideoFragment"));
        assertFalse(CenterGapTipsDecoration.showTipsOn("HotSearchActivity"));
        assertFalse(CenterGapTipsDecoration.showTipsOn("SettingMainActivity"));
        assertFalse(CenterGapTipsDecoration.showTipsOn("SettingQookiePageActivity"));
        assertFalse("发私信页不显示 tips",
                CenterGapTipsDecoration.showTipsOn("PrivateMsgActivity"));
        //测36：消息页显示 tips
        assertTrue("消息页应显示 tips", CenterGapTipsDecoration.showTipsOn("MessageActivity"));
        //其他页面显示
        assertTrue(CenterGapTipsDecoration.showTipsOn("RecommendActivity"));
        assertTrue(CenterGapTipsDecoration.showTipsOn("VideoInfoActivity"));
        assertTrue(CenterGapTipsDecoration.showTipsOn(null));
    }

    @Test
    public void marqueeStartsWithoutWaitingForScroll() {
        //本轮：超长文案应主动启动跑马灯，不依赖用户滚动页面；短文案不空转。
        assertTrue("超长文案应启动", CenterGapTipsDecoration.needsMarquee(300f, 200, 16));
        assertFalse("放得下就不启动", CenterGapTipsDecoration.needsMarquee(100f, 200, 16));
        assertFalse("未测量宽度不启动", CenterGapTipsDecoration.needsMarquee(300f, 0, 16));
    }

    @Test
    public void tipsOnlyAnimateWhenSomeOfTheirAreaIsVisible() {
        assertFalse(CenterGapTipsDecoration.overlapsViewport(new Rect(), 320));
        assertFalse(CenterGapTipsDecoration.overlapsViewport(new Rect(0, -40, 320, 0), 320));
        assertFalse(CenterGapTipsDecoration.overlapsViewport(new Rect(0, 320, 320, 360), 320));
        assertTrue(CenterGapTipsDecoration.overlapsViewport(new Rect(0, 310, 320, 360), 320));
    }

    @Test
    public void dragIsNotTreatedAsTipTap() {
        assertTrue(CenterGapTipsDecoration.withinTapSlop(2f, -3f, 8));
        assertFalse(CenterGapTipsDecoration.withinTapSlop(6f, 6f, 8));
        assertFalse(CenterGapTipsDecoration.withinTapSlop(0f, 20f, 8));
    }

    @Test
    public void marqueeScrollsOnlyWhenTextTooWide() {
        //短文案：不滚动，返回 0，起点由 tipStartX 居中
        assertEquals(0f, CenterGapTipsDecoration.marqueeX(0.3f, 100f, 200f), 0.001f);
        assertEquals(50f, CenterGapTipsDecoration.tipStartX(0.3f, 100f, 200f, true), 0.001f);
        //超长文案：phase=0 文字左缘在视图右缘（=viewWidth），随相位增大向左移
        float at0 = CenterGapTipsDecoration.marqueeX(0f, 300f, 200f);
        float half = CenterGapTipsDecoration.marqueeX(0.5f, 300f, 200f);
        float threeQ = CenterGapTipsDecoration.marqueeX(0.75f, 300f, 200f);
        assertEquals(200f, at0, 0.001f);
        assertTrue("相位增大应向左移动", half < at0 && threeQ < half);
        assertEquals("相位 1 等价于 0（无缝循环）", at0,
                CenterGapTipsDecoration.marqueeX(1f, 300f, 200f), 0.001f);
        //关闭跑马灯时超长文案不滚动（返回 0，走 fitToWidth 截断）
        assertEquals(0f, CenterGapTipsDecoration.tipStartX(0.5f, 300f, 200f, false), 0.001f);
        assertEquals(half, CenterGapTipsDecoration.tipStartX(0.5f, 300f, 200f, true), 0.001f);
    }
}
