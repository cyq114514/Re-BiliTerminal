package com.RobinNotBad.BiliClient.util;

import org.junit.Test;
import static org.junit.Assert.*;

public class FixedPlaybackQualityTest {
    @Test public void defaultAndInvalidIndexesDoNotForceAQuality() {
        assertEquals(0, FixedPlaybackQuality.qualityForIndex(0));
        assertEquals(0, FixedPlaybackQuality.qualityForIndex(-1));
        assertEquals(0, FixedPlaybackQuality.qualityForIndex(99));
    }

    @Test public void sixtyFramesIsDifferentFromHighBitrateAndFromPlain1080p() {
        assertEquals(80, FixedPlaybackQuality.qualityForIndex(5));
        assertEquals(112, FixedPlaybackQuality.qualityForIndex(6));
        assertEquals(116, FixedPlaybackQuality.qualityForIndex(7));
        assertEquals("1080P 60帧", FixedPlaybackQuality.labels()[7]);
        assertFalse(FixedPlaybackQuality.matches(116, 112));
        assertFalse(FixedPlaybackQuality.matches(116, 80));
        assertFalse(FixedPlaybackQuality.matches(116, 0));
        assertTrue(FixedPlaybackQuality.matches(116, 116));
    }

    @Test public void compatibleRetryAvoidsTheAlreadyFailedQuality() {
        assertEquals(112, FixedPlaybackQuality.compatibleQuality(116, 116));
        assertEquals(80, FixedPlaybackQuality.compatibleQuality(112, 120));
        assertEquals(64, FixedPlaybackQuality.compatibleQuality(116, 64));
        assertEquals(16, FixedPlaybackQuality.compatibleQuality(16, 16));
    }
}
