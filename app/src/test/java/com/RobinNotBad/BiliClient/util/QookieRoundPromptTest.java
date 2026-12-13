package com.RobinNotBad.BiliClient.util;

import org.junit.Test;

import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

/** 圆屏用户首次提示启用 qookie 主题的触发条件（纯逻辑，不碰 Android 框架）。 */
public class QookieRoundPromptTest {

    @Test
    public void roundAdaptWithoutQookie_shows() {
        //开启圆屏适配但未开 qookie，且没弹过 → 弹
        assertTrue(QookieRoundPrompt.shouldShow(true, false, false, false));
    }

    @Test
    public void deviceRoundWithoutQookie_shows() {
        //设备自动识别为圆屏但未开 qookie → 弹
        assertTrue(QookieRoundPrompt.shouldShow(false, true, false, false));
    }

    @Test
    public void alreadyShown_neverShowsAgain() {
        //弹过一次后即使条件仍满足也不再弹
        assertFalse(QookieRoundPrompt.shouldShow(true, true, false, true));
    }

    @Test
    public void qookieEnabled_neverShows() {
        //已经开了 qookie 主题就没必要提示
        assertFalse(QookieRoundPrompt.shouldShow(true, true, true, false));
    }

    @Test
    public void neitherRoundNorAdapt_noShow() {
        //方屏且未开圆屏适配 → 不弹
        assertFalse(QookieRoundPrompt.shouldShow(false, false, false, false));
    }
}
