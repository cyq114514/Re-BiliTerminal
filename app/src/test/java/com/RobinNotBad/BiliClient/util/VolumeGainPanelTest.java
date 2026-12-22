package com.RobinNotBad.BiliClient.util;

import org.junit.Test;

import static org.junit.Assert.assertEquals;

public class VolumeGainPanelTest {

    @Test
    public void crownStepsByOnePercent() {
        assertEquals(0.25f, VolumeGainPanel.CROWN_AXIS_PER_PERCENT, 0.0001f);
        assertEquals(61, VolumeGainPanel.nextPercent(60, 1));
        assertEquals(59, VolumeGainPanel.nextPercent(60, -1));
        assertEquals(65, VolumeGainPanel.nextPercent(60, 5));
    }

    @Test
    public void nextPercentClampsToValidRange() {
        assertEquals(100, VolumeGainPanel.nextPercent(99, 5));
        assertEquals(0, VolumeGainPanel.nextPercent(1, -5));
        assertEquals(0, VolumeGainPanel.nextPercent(-10, 0));
        assertEquals(100, VolumeGainPanel.nextPercent(110, 0));
    }
}
