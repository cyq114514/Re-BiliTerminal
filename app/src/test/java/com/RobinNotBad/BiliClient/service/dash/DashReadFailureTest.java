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

    @Test public void ordinaryCompletionSelectsTheSameReopenPathAsStallWithoutOwningUserSeek() {
        DashReadFailure state = new DashReadFailure();
        long generation = state.generation();
        state.missing(generation, false, 59407);
        assertEquals(6128, state.resumeTarget(6128, 12000, 12000, -1, -1));
        assertTrue(state.stopIfInterrupted(6128, 12000, 12000));
        state.delivered(generation, false, 59407, 70000);
        assertEquals(6128, state.resumeTarget(0, 12000, 12000, -1, -1));
        assertEquals(-1, state.resumeTarget(0, 12000, 12000, 0, -1));
        assertEquals(-1, state.resumeTarget(0, 12000, 12000, 9240, -1));
        assertEquals(-1, state.resumeTarget(0, 12000, 12000, -1, 7000));
        state.reset();
        assertEquals(-1, state.resumeTarget(6128, 12000, 12000, -1, -1));
        assertFalse(state.stopIfInterrupted(12000, 12000, 12000));
    }

    @Test public void diagnosticSnapshotDoesNotConsumeOrResetDemand() {
        DashReadFailure demand = new DashReadFailure();
        long initial = demand.generation();
        demand.missing(initial,true,32753312);
        demand.missing(initial,false,1300);
        assertArrayEquals(new long[]{initial,32753312,1300},demand.diagnosticState());
        assertTrue(demand.interrupted(119750,404000,404000));
        assertEquals(initial,demand.generation());
        demand.delivered(initial,true,32753312,32770727);
        assertArrayEquals(new long[]{initial,-1,1300},demand.diagnosticState());
        demand.reset();
        demand.missing(initial,true,9999); // stale demand must not affect the current-generation summary
        demand.delivered(initial,false,0,10000);
        assertArrayEquals(new long[]{initial+1,-1,-1},demand.diagnosticState());
        assertFalse(demand.interrupted(119750,404000,404000));
    }
}
