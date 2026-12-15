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
        //搜索页 / 设置页 / 私信页不显示 tips（用户点名）
        assertFalse(CenterGapTipsDecoration.showTipsOn("SearchActivity"));
        assertFalse(CenterGapTipsDecoration.showTipsOn("SearchVideoFragment"));
        assertFalse(CenterGapTipsDecoration.showTipsOn("HotSearchActivity"));
        assertFalse(CenterGapTipsDecoration.showTipsOn("SettingMainActivity"));
        assertFalse(CenterGapTipsDecoration.showTipsOn("SettingQookiePageActivity"));
        //测33：私信页改为显示 tips（仅搜索/设置页不显示）
        assertTrue("私信页应显示 tips", CenterGapTipsDecoration.showTipsOn("PrivateMsgActivity"));
        //其他页面显示
        assertTrue(CenterGapTipsDecoration.showTipsOn("RecommendActivity"));
        assertTrue(CenterGapTipsDecoration.showTipsOn("VideoInfoActivity"));
        assertTrue(CenterGapTipsDecoration.showTipsOn(null));
    }
}
