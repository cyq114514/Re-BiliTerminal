package com.RobinNotBad.BiliClient.util;

import org.junit.Test;

import static org.junit.Assert.assertEquals;

public class RoundSystemVolumeTest {

    @Test
    public void crownStepsOneSystemVolumeLevel() {
        assertEquals(1.0f, RoundSystemVolume.CROWN_AXIS_PER_STEP, 0.0001f);
    }

    @Test
    public void nextPercentStepsBySystemLevel() {
        //默认 15 档：60% → 第 9 档；表冠一格 = 一档
        assertEquals(67, RoundSystemVolume.nextPercent(60, 1));
        assertEquals(53, RoundSystemVolume.nextPercent(60, -1));
        assertEquals(93, RoundSystemVolume.nextPercent(60, 5));
    }

    @Test
    public void nextPercentRespectsMaxLevel() {
        //10 档：50% = 第 5 档，加一档 = 60%
        assertEquals(60, RoundSystemVolume.nextPercent(50, 1, 10));
        assertEquals(40, RoundSystemVolume.nextPercent(50, -1, 10));
    }

    @Test
    public void nextPercentClampsToValidRange() {
        assertEquals(100, RoundSystemVolume.nextPercent(99, 5));
        assertEquals(0, RoundSystemVolume.nextPercent(1, -5));
        assertEquals(0, RoundSystemVolume.nextPercent(-10, 0));
        assertEquals(100, RoundSystemVolume.nextPercent(110, 0));
        assertEquals(100, RoundSystemVolume.nextPercent(99, 5, 10));
    }

    @Test
    public void clampPercentLimitsRange() {
        assertEquals(0, RoundSystemVolume.clampPercent(-1));
        assertEquals(50, RoundSystemVolume.clampPercent(50));
        assertEquals(100, RoundSystemVolume.clampPercent(120));
    }
}
