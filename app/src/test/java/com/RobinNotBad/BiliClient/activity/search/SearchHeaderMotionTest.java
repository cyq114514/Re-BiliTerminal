package com.RobinNotBad.BiliClient.activity.search;

import org.junit.Test;
import static org.junit.Assert.*;

public class SearchHeaderMotionTest {
    @Test public void middleOfListUsesSignedDistanceAndOneTogglePerDrag() {
        SearchHeaderMotion m = new SearchHeaderMotion();
        assertTrue(m.next(true, 32, true, false, 48));
        assertFalse(m.next(true, 16, true, false, 48));
        assertFalse(m.next(false, -60, true, false, 48)); // same gesture
        m.newGesture();
        assertFalse(m.next(false, -30, true, false, 48));
        assertFalse(m.next(false, 3, true, false, 48));   // reverse: reset accumulator
        assertFalse(m.next(false, -44, true, false, 48));
        assertTrue(m.next(false, -4, true, false, 48));
    }

    @Test public void flingOrCrownRevealsOnlyOnPhysicalArrivalAtTheTop() {
        SearchHeaderMotion m = new SearchHeaderMotion();
        assertFalse(m.next(false, 0, false, true, 48));
        assertFalse(m.next(false, -150, false, false, 48));
        assertTrue(m.next(false, -1, false, true, 48));
        assertTrue(m.next(true, 75, true, false, 48)); // no collapse in same gesture
        m.newGesture();
        assertFalse(m.next(true, 48, true, false, 48));
    }
}
