package com.RobinNotBad.BiliClient.util;

import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import org.junit.Test;

/**
 * 表冠事件归属判定单测（修复「有水平和竖直滚动时表冠会同时滚动二者」）。
 */
public class RotaryScrollHelperTest {

    @Test
    public void ordinaryPageConsumesRotaryAlone() {
        // 普通页面 + 表冠 + 支持版本 + 已开启 → 独占消费（只滚竖直，不走 super 默认分发）
        assertTrue(RotaryScrollHelper.shouldConsumeRotaryAlone(true, true, true, false));
    }

    @Test
    public void neverConsumesAloneForNonRotaryOrDisabledOrSelfHandlingPages() {
        // 非表冠事件
        assertFalse(RotaryScrollHelper.shouldConsumeRotaryAlone(false, true, true, false));
        // 系统版本不支持
        assertFalse(RotaryScrollHelper.shouldConsumeRotaryAlone(true, false, true, false));
        // 未开启表冠滚动
        assertFalse(RotaryScrollHelper.shouldConsumeRotaryAlone(true, true, false, false));
        // 播放器/看图页自己处理（缩放画面），必须走 super
        assertFalse(RotaryScrollHelper.shouldConsumeRotaryAlone(true, true, true, true));
    }

    @Test
    public void refreshAtScrollEdgeUsesOffsetAndRange() {
        //顶部继续上滚（dy<0 且 offset<=0）→ 下拉刷新
        assertTrue(RotaryScrollHelper.shouldRefreshAtScrollEdge(-1, 0, 500, true));
        assertTrue(RotaryScrollHelper.shouldRefreshAtScrollEdge(-1, -3, 500, true)); //overscroll 负值
        //底部继续下滚（dy>0 且 offset>=range）→ 上拉加载
        assertTrue(RotaryScrollHelper.shouldRefreshAtScrollEdge(1, 500, 500, true));
        assertTrue(RotaryScrollHelper.shouldRefreshAtScrollEdge(1, 502, 500, true));
        //中间位置不触发
        assertFalse(RotaryScrollHelper.shouldRefreshAtScrollEdge(-1, 200, 500, true));
        assertFalse(RotaryScrollHelper.shouldRefreshAtScrollEdge(1, 200, 500, true));
        //dy=0 不触发
        assertFalse(RotaryScrollHelper.shouldRefreshAtScrollEdge(0, 0, 500, true));
        //页面无刷新入口（静态页）不触发，即便到边缘
        assertFalse(RotaryScrollHelper.shouldRefreshAtScrollEdge(-1, 0, 500, false));
        assertFalse(RotaryScrollHelper.shouldRefreshAtScrollEdge(1, 500, 500, false));
        //内容不满一屏（range=0，顶部=底部）：上滚/下滚都应触发
        assertTrue(RotaryScrollHelper.shouldRefreshAtScrollEdge(-1, 0, 0, true));
        assertTrue(RotaryScrollHelper.shouldRefreshAtScrollEdge(1, 0, 0, true));
    }

    @Test
    public void refreshOnCrownEdgeOnlyForFullListAtEdge() {
        //当前方向滚不动（无目标）+ 反方向还能滚（是列表页到头）→ 刷新
        assertTrue(RotaryScrollHelper.shouldRefreshOnCrownEdge(1, null, true));
        assertTrue(RotaryScrollHelper.shouldRefreshOnCrownEdge(-1, null, true));
        //反方向也不能滚：静态页（如设置页），不刷新
        assertFalse(RotaryScrollHelper.shouldRefreshOnCrownEdge(1, null, false));
        assertFalse(RotaryScrollHelper.shouldRefreshOnCrownEdge(-1, null, false));
        //dy=0：无有效滚动，不刷新
        assertFalse(RotaryScrollHelper.shouldRefreshOnCrownEdge(0, null, true));
    }

    @Test
    public void accumulatedOverflowTriggersOnlyAfterThreshold() {
        //用户自定义阈值 100：到顶部(dy<0,offset=0)每次累加 40
        int t = 100;
        org.junit.Assert.assertEquals(40,
                RotaryScrollHelper.accumulateEdgeOverflow(-40, 0, 500, true, 0, t));
        org.junit.Assert.assertEquals(80,
                RotaryScrollHelper.accumulateEdgeOverflow(-40, 0, 500, true, 40, t));
        org.junit.Assert.assertFalse(RotaryScrollHelper.overflowReached(80, t));
        org.junit.Assert.assertEquals(120,
                RotaryScrollHelper.accumulateEdgeOverflow(-40, 0, 500, true, 80, t));
        org.junit.Assert.assertTrue(RotaryScrollHelper.overflowReached(120, t));
        //不在边缘（offset 居中）不累加
        org.junit.Assert.assertEquals(50,
                RotaryScrollHelper.accumulateEdgeOverflow(-40, 200, 500, true, 50, t));
        //页面不可刷新不累加
        org.junit.Assert.assertEquals(50,
                RotaryScrollHelper.accumulateEdgeOverflow(-40, 0, 500, false, 50, t));
    }

    @Test
    public void crownRefreshThresholdIsClampedToSafeRange() {
        int def = SharedPreferencesUtil.CROWN_REFRESH_THRESHOLD_DEFAULT;
        int min = SharedPreferencesUtil.CROWN_REFRESH_THRESHOLD_MIN;
        int max = SharedPreferencesUtil.CROWN_REFRESH_THRESHOLD_MAX;
        //默认/合法值原样返回
        org.junit.Assert.assertEquals(def, RotaryScrollHelper.clampCrownRefreshThreshold(def));
        org.junit.Assert.assertEquals(150, RotaryScrollHelper.clampCrownRefreshThreshold(150));
        org.junit.Assert.assertEquals(min, RotaryScrollHelper.clampCrownRefreshThreshold(min));
        org.junit.Assert.assertEquals(max, RotaryScrollHelper.clampCrownRefreshThreshold(max));
        //过小/为负/为 0 回落到默认（避免一拨就刷新）
        org.junit.Assert.assertEquals(def, RotaryScrollHelper.clampCrownRefreshThreshold(0));
        org.junit.Assert.assertEquals(def, RotaryScrollHelper.clampCrownRefreshThreshold(-10));
        //越界夹取到边界
        org.junit.Assert.assertEquals(min, RotaryScrollHelper.clampCrownRefreshThreshold(1));
        org.junit.Assert.assertEquals(max, RotaryScrollHelper.clampCrownRefreshThreshold(99999));
    }

}
