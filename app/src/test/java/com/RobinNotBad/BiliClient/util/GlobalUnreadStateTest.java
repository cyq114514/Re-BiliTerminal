package com.RobinNotBad.BiliClient.util;

import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

import org.junit.Test;

public class GlobalUnreadStateTest {
    private static final long INTERVAL = 20_000;

    @Test public void firstResponseIsSilentThenOnlyGrowthNotifies() {
        GlobalUnreadState s = new GlobalUnreadState();
        assertFalse(s.finish(s.begin(1, 0, 0, INTERVAL), true, 4));
        assertFalse(s.finish(s.begin(1, 0, INTERVAL, INTERVAL), true, 4));
        assertFalse(s.finish(s.begin(1, 0, 2 * INTERVAL, INTERVAL), true, 2));
        assertTrue(s.finish(s.begin(1, 0, 3 * INTERVAL, INTERVAL), true, 3));
    }

    @Test public void firstResponseForNewAccountAndReloginIsSilent() {
        GlobalUnreadState s = new GlobalUnreadState();
        s.finish(s.begin(1, 0, 0, INTERVAL), true, 1);
        assertFalse(s.finish(s.begin(2, 1, 1, INTERVAL), true, 10));
        assertFalse(s.finish(s.begin(2, 2, 2, INTERVAL), true, 15));
        assertTrue(s.finish(s.begin(2, 2, 2 + INTERVAL, INTERVAL), true, 16));
    }

    @Test public void pauseOrPageChangeInvalidatesQueuedAndLateResults() {
        GlobalUnreadState s = new GlobalUnreadState();
        GlobalUnreadState.Ticket stale = s.begin(1, 0, 0, INTERVAL);
        assertTrue(s.isCurrent(stale));
        s.invalidateHost();
        assertFalse(s.isCurrent(stale));
        assertNull(s.begin(1, 0, INTERVAL, INTERVAL));
        assertFalse(s.finish(stale, true, 100));
        assertFalse(s.finish(s.begin(1, 0, INTERVAL, INTERVAL), true, 1));
        assertTrue(s.finish(s.begin(1, 0, 2 * INTERVAL, INTERVAL), true, 2));
    }

    @Test public void oldAccountResponseCannotPolluteNewBaseline() {
        GlobalUnreadState s = new GlobalUnreadState();
        GlobalUnreadState.Ticket old = s.begin(1, 0, 0, INTERVAL);
        assertNull(s.begin(2, 1, INTERVAL, INTERVAL));
        assertFalse(s.finish(old, true, 100));
        assertFalse(s.finish(s.begin(2, 1, INTERVAL, INTERVAL), true, 1));
        assertTrue(s.finish(s.begin(2, 1, 2 * INTERVAL, INTERVAL), true, 2));
    }

    @Test public void failedAndDuplicateResponsesDoNotAdvanceBaseline() {
        GlobalUnreadState s = new GlobalUnreadState();
        GlobalUnreadState.Ticket first = s.begin(1, 0, 0, INTERVAL);
        assertFalse(s.finish(first, true, 6));
        assertNull(s.begin(1, 0, 1, INTERVAL));
        GlobalUnreadState.Ticket second = s.begin(1, 0, INTERVAL, INTERVAL);
        assertFalse(s.finish(first, true, 100));
        assertFalse(s.finish(second, false, 100));
        assertTrue(s.finish(s.begin(1, 0, 2 * INTERVAL, INTERVAL), true, 7));
    }

    @Test public void disablingInvalidatesPendingResultAndClearsBaseline() {
        GlobalUnreadState s = new GlobalUnreadState();
        s.finish(s.begin(1, 0, 0, INTERVAL), true, 1);
        GlobalUnreadState.Ticket stale = s.begin(1, 0, INTERVAL, INTERVAL);
        s.reset();
        assertFalse(s.isCurrent(stale));
        assertFalse(s.finish(stale, true, 100));
        assertNotNull(s.begin(1, 0, INTERVAL, INTERVAL));
    }
}
