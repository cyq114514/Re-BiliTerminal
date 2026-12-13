package com.RobinNotBad.BiliClient.activity.player;

import org.junit.Test;

import static org.junit.Assert.*;

public class SquareWatchButtonPositionTest {
    @Test public void acceptsSmallSquareOnly() {
        assertTrue(SquareWatchButtonPosition.isSmallSquare(360, 360, 2f));
        assertTrue(SquareWatchButtonPosition.isSmallSquare(320, 325, 2f));
        assertTrue(SquareWatchButtonPosition.isSmallSquare(440, 420, 2f));
        assertFalse(SquareWatchButtonPosition.isSmallSquare(720, 720, 2f));
        assertFalse(SquareWatchButtonPosition.isSmallSquare(360, 640, 2f));
        assertFalse(SquareWatchButtonPosition.isSmallSquare(640, 360, 2f));
        assertFalse(SquareWatchButtonPosition.isSmallSquare(0, 0, 2f));
        assertFalse(SquareWatchButtonPosition.isSmallSquare(360, 360, 0f));
    }

    @Test public void compactRectangleIncludesTheTallWatchWithoutChangingSquareSemantics() {
        assertTrue(SquareWatchButtonPosition.isCompactWatchRectangle(372, 430, 1.5f));
        assertTrue(SquareWatchButtonPosition.isCompactWatchRectangle(372, 430, 2f));
        assertFalse(SquareWatchButtonPosition.isSmallSquare(372, 430, 2f));
        assertFalse(SquareWatchButtonPosition.isCompactWatchRectangle(360, 640, 2f));
        assertFalse(SquareWatchButtonPosition.isCompactWatchRectangle(600, 720, 2f));
    }

    @Test public void rowBudgetFitsAboveReadoutAtLargeWatchUiScale() {
        // Representative 320x320 profile: 120 px between a tall header and the readout,
        // with three 56px stock buttons and two 8px margins at 2x density.
        int size = SquareWatchButtonPosition.fitRows(120, 56, 3, 16);
        assertEquals(34, size);
        assertTrue(3 * size + 16 <= 120);
        assertEquals(56, SquareWatchButtonPosition.fitRows(188, 56, 3, 16));
        assertEquals(56, SquareWatchButtonPosition.fitRows(120, 56, 2, 8));
    }

    @Test public void preservesCenteredPositionWhenItFits() {
        assertEquals(0f, SquareWatchButtonPosition.offset(43, 118, 34, 120, 4), 0f);
    }

    @Test public void adjustsOnlyEnoughToClearAnEdge() {
        assertEquals(-3f, SquareWatchButtonPosition.offset(46, 123, 34, 120, 4), 0f);
        assertEquals(2f, SquareWatchButtonPosition.offset(32, 108, 34, 120, 4), 0f);
        assertEquals(-4f, SquareWatchButtonPosition.offset(48, 124, 34, 120, 4), 0f);
    }

    @Test public void doesNotMoveWhenGapCannotBeRestoredWithinLimit() {
        assertEquals(0f, SquareWatchButtonPosition.offset(45, 126, 34, 120, 4), 0f);
        assertEquals(0f, SquareWatchButtonPosition.offset(32, 121, 34, 120, 4), 0f);
        assertEquals(0f, SquareWatchButtonPosition.offset(46, 46, 34, 120, 4), 0f);
        assertEquals(0f, SquareWatchButtonPosition.offset(40, 45, 34, 34, 4), 0f);
    }
}
