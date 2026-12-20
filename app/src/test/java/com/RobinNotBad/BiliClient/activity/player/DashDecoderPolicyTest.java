package com.RobinNotBad.BiliClient.activity.player;

import org.junit.Test;

import static org.junit.Assert.assertEquals;

public class DashDecoderPolicyTest {
    @Test public void limitsHardware4kEvenWhenCurrentQualityIsStale() {
        assertEquals(2, DashDecoderPolicy.videoThreads(120, 80, true));
        assertEquals(2, DashDecoderPolicy.videoThreads(120, 120, true));
    }

    @Test public void usesCurrentQualityOnlyWhenActualTrackIsUnknown() {
        assertEquals(2, DashDecoderPolicy.videoThreads(0, 120, true));
        assertEquals(0, DashDecoderPolicy.videoThreads(0, 0, true));
        for (int qn : new int[]{16, 32, 64, 74, 80, 112, 116}) {
            assertEquals(0, DashDecoderPolicy.videoThreads(qn, 120, true));
        }
    }

    @Test public void explicitSoftwareRetryRetainsAutomaticThreading() {
        assertEquals(0, DashDecoderPolicy.videoThreads(120, 120, false));
    }
}
