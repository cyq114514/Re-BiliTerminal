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

    private static void playingSample(DashReadFailure state, long ticket, long seek, int position) {
        state.observeIndexedPosition(ticket, seek, position - 250, 1000, 1010);
        state.observeIndexedPosition(ticket, seek, position, 1250, 1260);
    }

    @Test public void nativeCompletionFarBeforeBothDurationsLatchesWithoutInventingMissingBytes() {
        DashReadFailure state = new DashReadFailure();
        state.reset(); // same generation position as the observed interrupted stream
        long ticket = state.generation();
        long seek = 3;
        playingSample(state, ticket, seek, 119754);
        assertFalse("old Range-gap predicate cannot detect this completion",
                state.stopIfInterrupted(119754, 404000, 404667));
        assertEquals(119754, state.stopIfPrematureIndexedCompletion(ticket, seek, 404000, 404667, 1300));
        assertTrue(state.isPrematureNativeStop());
        assertFalse(state.interrupted(119754, 404000, 404667));
        assertEquals(119754, state.resumeTarget(0, 404000, 404667, -1, -1));
        assertEquals(119754, state.prematureResumeTarget(-1, -1));
        // Duplicate native completion and late read/transfer do not turn the stop into an episode end.
        state.observeIndexedPosition(ticket, seek, 0, 1301, 1302);
        state.delivered(ticket, false, 0, Long.MAX_VALUE);
        assertEquals(-1, state.stopIfPrematureIndexedCompletion(ticket, seek, 404000, 404667, 1303));
        assertEquals(119754, state.prematureResumeTarget(-1, -1));
        // User intent owns the manual rebuild, including a seek to zero.
        assertEquals(0, state.prematureResumeTarget(0, -1));
        assertEquals(125000, state.prematureResumeTarget(125000, 30000));
        assertEquals(30000, state.prematureResumeTarget(-1, 30000));
        state.reset();
        assertFalse(state.isPrematureNativeStop());
        assertEquals(-1, state.prematureResumeTarget(-1, -1));
    }

    @Test public void normalEndAndUnreliableDurationsNeverLatch() {
        int[][] cases = {
                {397000, 404000, 404667}, {383800, 404000, 404667},
                {119754, 0, 404667}, {119754, 404000, 0},
                {119754, -1, 404667}, {119754, 404000, -1},
                {119754, 404000, 200000}, {400, 404000, 404667},
                {2500, 12000, 12000}
        };
        for (int[] c : cases) {
            DashReadFailure state = new DashReadFailure();
            playingSample(state, state.generation(), 1, c[0]);
            assertEquals(-1, state.stopIfPrematureIndexedCompletion(state.generation(), 1, c[1], c[2], 1300));
            assertFalse(state.isPrematureNativeStop());
        }
        DashReadFailure state = new DashReadFailure();
        playingSample(state, state.generation(), 1, 119754);
        assertEquals(-1, state.stopIfPrematureIndexedCompletion(state.generation(), 1, 404000, Long.MAX_VALUE, 1300));
        // Even a mid-video sampled value cannot authorize a recovery after it has aged out.
        assertEquals(-1, state.stopIfPrematureIndexedCompletion(state.generation(), 1, 404000, 404667, 2751));
    }

    @Test public void startupSeekEpochAndUnsettledOrDiscontinuousSamplesAreNotPlaybackProof() {
        DashReadFailure state = new DashReadFailure();
        long old = state.generation();
        state.observeIndexedPosition(old, 1, 119754, 1000, 1010);
        state.observeIndexedPosition(old, 1, 119754, 1250, 1260);
        assertEquals(-1, state.stopIfPrematureIndexedCompletion(old, 1, 404000, 404667, 1300));
        state.discardIndexedPosition(old);
        playingSample(state, old, 1, 119754);
        assertEquals(-1, state.stopIfPrematureIndexedCompletion(old, 2, 404000, 404667, 1300));
        state.reset();
        playingSample(state, old, 1, 119754); // retired old source/seek reads
        assertEquals(-1, state.stopIfPrematureIndexedCompletion(old, 1, 404000, 404667, 1300));
        assertEquals(-1, state.stopIfPrematureIndexedCompletion(state.generation(), 1, 404000, 404667, 1300));
        long current = state.generation();
        playingSample(state, current, 2, 119754);
        state.discardIndexedPosition(current);
        assertEquals(-1, state.stopIfPrematureIndexedCompletion(current, 2, 404000, 404667, 1300));
        playingSample(state, current, 2, 119754);
        state.observeIndexedPosition(current, 2, 90000, 1500, 1510);
        assertEquals(-1, state.stopIfPrematureIndexedCompletion(current, 2, 404000, 404667, 1520));
        state.observeIndexedPosition(current, 2, 200000, 1750, 1760);
        assertEquals(-1, state.stopIfPrematureIndexedCompletion(current, 2, 404000, 404667, 1770));
        state.discardIndexedPosition(current);
        playingSample(state, current, 2, 119754);
        state.observeIndexedPosition(current, 2, 120004, 1500, 2300); // native read took too long
        assertEquals(-1, state.stopIfPrematureIndexedCompletion(current, 2, 404000, 404667, 2301));
    }

    @Test public void existingMissingRangeRecoveryIsNotMislabeledAsGaplessNativeCompletion() {
        DashReadFailure state = new DashReadFailure();
        long ticket = state.generation();
        playingSample(state, ticket, 1, 119837);
        state.missing(ticket, true, 43813562L);
        assertEquals(-1, state.stopIfPrematureIndexedCompletion(ticket, 1, 404000, 404667, 1300));
        assertTrue(state.stopIfInterrupted(119837, 404000, 404667));
        assertFalse(state.isPrematureNativeStop());
        assertEquals(-1, state.prematureResumeTarget(-1, -1));
        assertEquals(119837, state.resumeTarget(0, 404000, 404667, -1, -1));
    }
}
