package com.RobinNotBad.BiliClient.ui.widget;

import org.junit.Test;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertTrue;

public class WearEdgeCardsTest {
    @Test public void viewportCenterAndBandBoundaryStayUntouched() {
        assertEquals(0f, WearEdgeCards.edgeStrength(100, 0, 200, false, false), 0f);
        assertEquals(0f, WearEdgeCards.edgeStrength(30, 0, 200, false, false), 0f);
    }

    @Test public void bothEdgesHaveTheSameClampedStrength() {
        assertEquals(1f, WearEdgeCards.edgeStrength(-5, 0, 200, false, false), 0f);
        assertEquals(1f, WearEdgeCards.edgeStrength(205, 0, 200, false, false), 0f);
        assertEquals(0.5f, WearEdgeCards.edgeStrength(15, 0, 200, false, false), 0.001f);
        assertEquals(0.5f, WearEdgeCards.edgeStrength(185, 0, 200, false, false), 0.001f);
        assertTrue(WearEdgeCards.edgeStrength(8, 0, 200, false, false)
                > WearEdgeCards.edgeStrength(15, 0, 200, false, false));
    }

    @Test public void staticShortListsAndRestingFirstOrLastRowsStayReadable() {
        assertEquals(0f, WearEdgeCards.edgeStrength(1, 0, 200, true, false), 0f);
        assertEquals(0f, WearEdgeCards.edgeStrength(199, 0, 200, false, true), 0f);
        assertEquals(0f, WearEdgeCards.edgeStrength(199, 0, 200, true, true), 0f);
        assertEquals(0f, WearEdgeCards.edgeStrength(0, 10, 10, false, false), 0f);
    }
}
