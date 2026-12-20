package com.RobinNotBad.BiliClient.util;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import org.junit.Test;

/** 进入视频默认缩放倍率判定单测。 */
public class PlayerZoomDefaultsTest {

    @Test
    public void clampKeepsValidRange() {
        assertEquals(1.0f, PlayerZoomDefaults.clamp(1.0f), 0f);
        assertEquals(2.5f, PlayerZoomDefaults.clamp(2.5f), 0f);
        assertEquals(5.0f, PlayerZoomDefaults.clamp(5.0f), 0f);
    }

    @Test
    public void clampFallsBackForInvalidValues() {
        //未设置(0)/负数/越界/NaN/Inf 都回落到 1.0，避免脏值放大到看不见
        assertEquals(PlayerZoomDefaults.DEFAULT_ZOOM, PlayerZoomDefaults.clamp(0f), 0f);
        assertEquals(PlayerZoomDefaults.DEFAULT_ZOOM, PlayerZoomDefaults.clamp(-1f), 0f);
        assertEquals(PlayerZoomDefaults.DEFAULT_ZOOM, PlayerZoomDefaults.clamp(Float.NaN), 0f);
        assertEquals(PlayerZoomDefaults.DEFAULT_ZOOM, PlayerZoomDefaults.clamp(Float.POSITIVE_INFINITY), 0f);
        assertEquals(PlayerZoomDefaults.MAX_ZOOM, PlayerZoomDefaults.clamp(99f), 0f);
    }

    @Test
    public void shouldApplyOnlyWhenNotOne() {
        assertFalse(PlayerZoomDefaults.shouldApply(1.0f));
        assertFalse(PlayerZoomDefaults.shouldApply(0f));      //回落 1.0
        assertFalse(PlayerZoomDefaults.shouldApply(1.0f));    //恰好 1.0
        assertTrue(PlayerZoomDefaults.shouldApply(1.5f));
        assertTrue(PlayerZoomDefaults.shouldApply(9f));       //钳制到 5.0
    }
}
