package com.RobinNotBad.BiliClient.util;

import org.junit.Test;
import static org.junit.Assert.*;

public class RoundLyricFocusTest {
    @Test public void touchAnchorDoesNotMoveAndDeadlineStartsOnRelease() {
        RoundLyricFocus focus = new RoundLyricFocus();
        focus.touch(2, 12, 2, 100);
        assertEquals(4, focus.center(9, 12, 6100));
        assertTrue(focus.isManual(6100));
        focus.endTouch(6200);
        assertEquals(4, focus.center(9, 12, 11199));
        assertEquals(9, focus.center(9, 12, 11200));
        assertFalse(focus.isManual(11200));
    }

    @Test public void fractionalAndClampedEventsStillRefreshTheClock() {
        RoundLyricFocus focus = new RoundLyricFocus();
        focus.crown(10, 12, 3, 0);
        assertEquals(11, focus.center(1, 12, 4900));
        focus.crown(1, 12, 1, 4900);
        focus.crown(2, 12, 0, 9800);
        assertEquals(11, focus.center(3, 12, 14799));
        assertEquals(3, focus.center(3, 12, 14800));
        focus.touch(5, 12, 0, 16000);
        assertEquals(5, focus.center(6, 12, 22000));
        focus.endTouch(23000);
        focus.endTouch(25000); // stale second UP must not move the deadline
        assertEquals(6, focus.center(6, 12, 28000));
    }

    @Test public void acceptedSeekClearsManualAndUsesObservedClockOrBoundedFallback() {
        RoundLyricFocus focus = new RoundLyricFocus();
        focus.crown(1, 12, 3, 0);
        focus.acceptedSeek(8000, 300);
        assertFalse(focus.isManual(300));
        assertEquals(8000, focus.position(8000, 300)); // initial requested-position publication
        assertEquals(8000, focus.position(1200, 500)); // stale sample cannot immediately undo focus
        assertEquals(8100, focus.position(8100, 801));
        assertEquals(9000, focus.position(9000, 900));
        focus.acceptedSeek(10000, 1500);
        assertEquals(10000, focus.position(900, 3499));
        assertEquals(1200, focus.position(1200, 3500)); // not a fake completed seek
        focus.acceptedSeek(8000, 4000);
        focus.reset();
        assertEquals(0, focus.position(0, 4100));
    }
}
