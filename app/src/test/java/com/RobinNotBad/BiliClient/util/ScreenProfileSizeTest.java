package com.RobinNotBad.BiliClient.util;

import static org.junit.Assert.assertEquals;

import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.RobolectricTestRunner;

/**
 * 屏幕尺寸来源的合并规则测试。
 *
 * <p>物理尺寸与 resources 尺寸取小值：ROM 把 resources 重算得比真实屏幕更大时以物理值为准，
 * 多窗口下 resources 更小则以它为准。这条规则决定圆屏内缩的基准，改之前先看这里。
 */
@RunWith(RobolectricTestRunner.class)
public class ScreenProfileSizeTest {

    @Test
    public void picksSmallerOfPhysicalAndResource() {
        // ROM 重算把 resources 撑大（RE 记录的弹窗被切场景）：取物理值
        assertEquals(384, ScreenProfile.smallerValid(384, 499));
        // 多窗口下窗口比屏幕小：取 resources
        assertEquals(300, ScreenProfile.smallerValid(384, 300));
        // 一样时取哪个都一样
        assertEquals(384, ScreenProfile.smallerValid(384, 384));
    }

    @Test
    public void fallsBackWhenOneSideIsInvalid() {
        assertEquals(384, ScreenProfile.smallerValid(384, 0));
        assertEquals(300, ScreenProfile.smallerValid(0, 300));
        assertEquals(0, ScreenProfile.smallerValid(0, 0));
        assertEquals(384, ScreenProfile.smallerValid(384, -1));
    }
}
