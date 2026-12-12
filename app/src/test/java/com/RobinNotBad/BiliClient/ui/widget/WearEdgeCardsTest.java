package com.RobinNotBad.BiliClient.ui.widget;

import org.junit.Test;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

public class WearEdgeCardsTest {
    @Test public void supportDependsOnlyOnAndroidVersion() {
        assertFalse(WearEdgeCards.supportsSdk(25));
        assertTrue(WearEdgeCards.supportsSdk(26));
        assertTrue(WearEdgeCards.supportsSdk(28));
        assertTrue(WearEdgeCards.supportsSdk(33));
    }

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

    @Test public void settingsKeepShapeDefaultsAndClampImportedValues() {
        assertEquals(10, WearEdgeCards.defaultScale(true));
        assertEquals(5, WearEdgeCards.defaultScale(false));
        assertEquals(45, WearEdgeCards.defaultFade(true));
        assertEquals(30, WearEdgeCards.defaultFade(false));
        assertEquals(0, WearEdgeCards.clampPercent(-4, WearEdgeCards.MAX_SCALE));
        assertEquals(17, WearEdgeCards.clampPercent(17, WearEdgeCards.MAX_SCALE));
        assertEquals(20, WearEdgeCards.clampPercent(400, WearEdgeCards.MAX_SCALE));
        assertEquals(50, WearEdgeCards.clampPercent(60, WearEdgeCards.MAX_FADE));
    }

    @Test public void staticShortListsAndRestingFirstOrLastRowsStayReadable() {
        assertEquals(0f, WearEdgeCards.edgeStrength(1, 0, 200, true, false), 0f);
        assertEquals(0f, WearEdgeCards.edgeStrength(199, 0, 200, false, true), 0f);
        assertEquals(0f, WearEdgeCards.edgeStrength(199, 0, 200, true, true), 0f);
        assertEquals(0f, WearEdgeCards.edgeStrength(0, 10, 10, false, false), 0f);
    }
}
