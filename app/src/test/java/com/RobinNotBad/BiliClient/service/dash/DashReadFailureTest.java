package com.RobinNotBad.BiliClient.service.dash;

import org.junit.Test;
import static org.junit.Assert.*;

public class DashReadFailureTest {
    @Test public void onlyAnUnresolvedDemandAwayFromBothTailsCanInterrupt() {
        DashReadFailure state = new DashReadFailure();
        assertFalse(state.interrupted(7750, 12000, 12000));
        state.missing(state.generation(), true, 1024);
        assertTrue(state.interrupted(7750, 12000, 12000));
        assertFalse(state.interrupted(0, 12000, 12000));
        assertFalse(state.interrupted(7750, 0, 12000));
        assertFalse(state.interrupted(11000, 12000, 16000));
        assertFalse(state.interrupted(11000, 16000, 12000));
        assertFalse(state.interrupted(12000, 12000, 0));
    }

    @Test public void seekAndRetirementInvalidateLateReadsAndDeliveries() {
        DashReadFailure state = new DashReadFailure();
        long old = state.generation();
        state.missing(old, true, 32);
        state.reset();
        state.missing(old, false, 64);
        assertFalse(state.interrupted(7750, 12000, 12000));
        state.missing(state.generation(), true, 32);
        state.delivered(old, true, 0, 99);
        assertTrue(state.interrupted(7750, 12000, 12000));
        assertFalse(new DashReadFailure().interrupted(7750, 12000, 12000));
    }

    @Test public void bothTracksMustCoverTheirOwnMissingByte() {
        DashReadFailure state = new DashReadFailure();
        long n = state.generation();
        state.missing(n, true, 100);
        state.missing(n, false, 200);
        state.delivered(n, true, 0, 250);
        state.delivered(n, false, 0, 199);
        state.delivered(n, false, 201, 250);
        assertTrue(state.interrupted(7750, 12000, 12000));
        state.delivered(n, false, 200, 200);
        assertFalse(state.interrupted(7750, 12000, 12000));
    }
}
