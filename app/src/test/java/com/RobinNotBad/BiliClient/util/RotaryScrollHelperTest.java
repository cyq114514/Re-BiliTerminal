package com.RobinNotBad.BiliClient.util;

import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.annotation.Config;

/**
 * 表冠事件归属判定单测（修复「有水平和竖直滚动时表冠会同时滚动二者」）。
 */
@RunWith(RobolectricTestRunner.class)
@Config(sdk = 33)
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
    public void crownEdgeRefreshOnlyWhenListAtEdge() {
        //到边缘：当前方向无目标 + 反方向还能滚（列表页到头）→ 触发刷新
        assertTrue(RotaryScrollHelper.shouldRefreshOnCrownEdge(1, null, true));
        assertTrue(RotaryScrollHelper.shouldRefreshOnCrownEdge(-1, null, true));
        //当前方向还能滚：不触发
        android.view.View fake = new android.view.View(org.robolectric.RuntimeEnvironment.application);
        assertFalse(RotaryScrollHelper.shouldRefreshOnCrownEdge(1, fake, true));
        //反方向也不能滚=静态页（设置页）：不触发
        assertFalse(RotaryScrollHelper.shouldRefreshOnCrownEdge(1, null, false));
        //dy=0（无有效滚动）：不触发
        assertFalse(RotaryScrollHelper.shouldRefreshOnCrownEdge(0, null, true));
    }

}
