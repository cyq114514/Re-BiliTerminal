package com.RobinNotBad.BiliClient.activity.player;

import org.junit.Test;
import static org.junit.Assert.*;

public class PausedSurfaceRenderTailTest {
    @Test public void appliesOnlyToModernPausedLocalForegroundSurface() {
        PausedSurfaceRenderTail tail = new PausedSurfaceRenderTail();
        tail.begin(19, true, true);
        assertFalse(tail.isActive());
        tail.begin(30, true, false);
        assertFalse(tail.isActive());
        tail.begin(30, false, true);
        assertFalse(tail.isActive());
        tail.begin(24, true, true);
        assertTrue(tail.isActive());
    }

    @Test public void seekAndAttemptAreRequiredAndDuplicatesCannotExtendTheTail() {
        PausedSurfaceRenderTail tail = new PausedSurfaceRenderTail();
        tail.begin(30, true, true);
        assertFalse(tail.afterSeek());
        assertTrue(tail.afterRenderAttempt());
        assertFalse(tail.afterRenderAttempt());
        assertFalse(tail.afterSeek());
        assertEquals(180, PausedSurfaceRenderTail.DRAIN_MS);
    }

    @Test public void callbackOrderDoesNotDropTheFirstEligibleAttempt() {
        PausedSurfaceRenderTail tail = new PausedSurfaceRenderTail();
        tail.begin(30, true, true);
        assertFalse(tail.afterRenderAttempt());
        assertTrue(tail.afterSeek());
        assertFalse(tail.afterSeek());
    }

    @Test public void lateRepaintCompletionCannotLoopButRealPlaybackCompletionIsAllowed() {
        assertTrue(PausedSurfaceRenderTail.isRepaintCompletion(true, false, false));
        assertTrue(PausedSurfaceRenderTail.isRepaintCompletion(false, true, false));
        assertFalse(PausedSurfaceRenderTail.isRepaintCompletion(false, false, false));
        assertFalse(PausedSurfaceRenderTail.isRepaintCompletion(false, true, true));
    }

    @Test public void cancellationAndNewRepaintResetBothMilestones() {
        PausedSurfaceRenderTail tail = new PausedSurfaceRenderTail();
        tail.begin(30, true, true);
        assertFalse(tail.afterSeek());
        tail.clear();
        assertFalse(tail.afterRenderAttempt());
        assertFalse(tail.afterSeek());
        tail.begin(30, true, true);
        assertFalse(tail.afterRenderAttempt());
        assertTrue(tail.afterSeek());
    }
}
