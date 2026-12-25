package com.RobinNotBad.BiliClient.util;

import org.junit.Test;
import static org.junit.Assert.*;

public class PlayerMoreHoldTest {
    @Test public void thresholdAndSingleFireNeverClickAgain() {
        PlayerMoreHold.Gate g = new PlayerMoreHold.Gate();
        long t = g.begin(100);
        assertFalse(g.fire(t, 4999 + 100, true));
        assertTrue(g.fire(t, 5000 + 100, true));
        assertFalse(g.fire(t, 6000 + 100, true));
        assertFalse(g.release(t, true));
    }

    @Test public void shortReleaseCancelsQueuedLongPress() {
        PlayerMoreHold.Gate g = new PlayerMoreHold.Gate();
        long t = g.begin(100);
        assertTrue(g.release(t, true));
        assertFalse(g.fire(t, 5200, true));
    }

    @Test public void shortUpWithLateDeliveryStillCancelsTimer() {
        PlayerMoreHold.Gate g = new PlayerMoreHold.Gate();
        long t = g.begin(1000);
        // The real UP occurred at 4.9s; its processing may be later than the deadline.
        assertFalse(g.fire(t, 5900, true));
        assertTrue(g.release(t, true));
        assertFalse(g.fire(t, 6100, true));
    }

    @Test public void cancelOrLostOwnerRejectsOldGestureAndCannotCancelNewOne() {
        PlayerMoreHold.Gate g = new PlayerMoreHold.Gate();
        long old = g.begin(100);
        g.cancel();
        long newer = g.begin(200);
        assertFalse(g.fire(old, 6000, true));
        assertFalse(g.release(old, true));
        assertFalse(g.fire(newer, 5200, false));
        assertFalse(g.fire(newer, 5300, true));
        assertFalse(g.release(newer, true));
        long latest = g.begin(6000);
        assertTrue(g.fire(latest, 11000, true));
    }
}
