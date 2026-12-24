package com.RobinNotBad.BiliClient.util;

import org.junit.Test;
import static org.junit.Assert.*;

public class UnreadPollStateTest {
    @Test public void validFirstAndFallingObservationsAreDistinguishedFromStale() {
        UnreadPollState state = new UnreadPollState(10);
        assertEquals(UnreadPollState.Result.OBSERVED, state.finishResult(state.begin(0, 1, 1), true, 1, 1, 5));
        assertEquals(UnreadPollState.Result.OBSERVED, state.finishResult(state.begin(10, 1, 1), true, 1, 1, 1));
        assertEquals(UnreadPollState.Result.INCREASED, state.finishResult(state.begin(20, 1, 1), true, 1, 1, 2));
        assertEquals(UnreadPollState.Result.INVALID, state.finishResult(state.begin(30, 1, 1), true, 2, 2, 99));
    }

    @Test public void rejectsOverlapAndDuplicateOlderFinish() {
        UnreadPollState state = new UnreadPollState(20_000);
        UnreadPollState.Ticket first = state.begin(0, 1, 1);
        assertNotNull(first);
        assertNull(state.begin(30_000, 1, 1));
        assertFalse(state.finish(first, true, 1, 1, 4));
        UnreadPollState.Ticket next = state.begin(30_000, 1, 1);
        assertTrue(state.finish(next, true, 1, 1, 6));
        assertFalse(state.finish(first, true, 1, 1, 3));
        assertFalse(state.finish(state.begin(60_000, 1, 1), true, 1, 1, 6));
    }

    @Test public void pauseRejectsResponseEvenIfSameHostResumesAndKeepsBaseline() {
        UnreadPollState state = new UnreadPollState(100);
        assertFalse(state.finish(state.begin(0, 1, 1), true, 1, 1, 2));
        UnreadPollState.Ticket pending = state.begin(100, 1, 1);
        state.invalidate(false);
        assertFalse(state.finish(pending, true, 1, 1, 3));
        assertTrue(state.finish(state.begin(200, 1, 1), true, 1, 1, 3));
    }

    @Test public void accountRoundTripAndPreferenceChangeRebaseline() {
        UnreadPollState state = new UnreadPollState(100);
        assertFalse(state.finish(state.begin(0, 1, 1), true, 1, 1, 2));
        UnreadPollState.Ticket pending = state.begin(100, 1, 1);
        assertFalse(state.finish(pending, true, 1, 3, 20));
        assertFalse(state.finish(state.begin(101, 1, 3), true, 1, 3, 20));
        pending = state.begin(201, 1, 3);
        state.invalidate(true);
        assertFalse(state.finish(pending, true, 1, 3, 21));
        assertFalse(state.finish(state.begin(202, 1, 3), true, 1, 3, 21));
    }

    @Test public void errorReleasesFlightAndDoesNotSetBaseline() {
        UnreadPollState state = new UnreadPollState(10);
        assertFalse(state.finish(state.begin(0, 1, 1), true, 1, 1, null));
        assertFalse(state.finish(state.begin(10, 1, 1), true, 1, 1, 3));
        assertTrue(state.finish(state.begin(20, 1, 1), true, 1, 1, 4));
    }
}
