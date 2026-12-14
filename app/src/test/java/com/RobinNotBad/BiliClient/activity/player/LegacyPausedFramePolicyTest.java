package com.RobinNotBad.BiliClient.activity.player;

import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import org.junit.Test;

public class LegacyPausedFramePolicyTest {
    @Test public void retainedDecoderAtPausePositionMayAvoidRepeatingTheSeek() {
        assertTrue(LegacyPausedFramePolicy.isEligible(19, true, true, true, -1));
        assertTrue(LegacyPausedFramePolicy.isNearTarget(73218, 73240));
    }

    @Test public void earlyKeyframeAndUnknownClockAreNotAcceptedAsFreshFrame() {
        assertFalse(LegacyPausedFramePolicy.isNearTarget(73218, 64333));
        assertFalse(LegacyPausedFramePolicy.isNearTarget(0, -1));
    }

    @Test public void doesNotReplaceExplicitTargetsOnlineOrModernSurfaceRecovery() {
        assertFalse(LegacyPausedFramePolicy.isEligible(19, true, true, true, 73218));
        assertFalse(LegacyPausedFramePolicy.isEligible(19, false, true, true, -1));
        assertFalse(LegacyPausedFramePolicy.isEligible(19, true, false, true, -1));
        assertFalse(LegacyPausedFramePolicy.isEligible(19, true, true, false, -1));
        assertFalse(LegacyPausedFramePolicy.isEligible(23, true, true, true, -1));
    }
}
