package com.RobinNotBad.BiliClient.activity.player;

import org.junit.Test;
import static org.junit.Assert.*;

public class ZoomBoundaryFeedbackTest {
    @Test public void pulsesOnceWhileContinuingToPushPastUpperLimit() {
        ZoomBoundaryFeedback feedback = new ZoomBoundaryFeedback();
        assertFalse(feedback.shouldPulse(5f, 1f, 5f));
        assertTrue(feedback.shouldPulse(5.1f, 1f, 5f));
        assertFalse(feedback.shouldPulse(5.2f, 1f, 5f));
        assertFalse(feedback.shouldPulse(5f, 1f, 5f));
        assertFalse(feedback.shouldPulse(5.1f, 1f, 5f));
        assertFalse(feedback.shouldPulse(4.9f, 1f, 5f));
        assertTrue(feedback.shouldPulse(5.1f, 1f, 5f));
    }

    @Test public void lowerLimitAndNewGestureAllowNewPulse() {
        ZoomBoundaryFeedback feedback = new ZoomBoundaryFeedback();
        assertFalse(feedback.shouldPulse(1f, 1f, 5f));
        assertTrue(feedback.shouldPulse(0.9f, 1f, 5f));
        assertFalse(feedback.shouldPulse(0.95f, 1f, 5f));
        feedback.reset();
        assertTrue(feedback.shouldPulse(0.99f, 1f, 5f));
    }
}
