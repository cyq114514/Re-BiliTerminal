package com.RobinNotBad.BiliClient.activity.user;

import org.junit.Test;
import static org.junit.Assert.*;

public class WatchLaterLayoutGeometryTest {
    @Test public void measuredSmallViewportNeedsMoreSpaceWithoutChangingNormalPage() {
        assertTrue(WatchLaterLayoutGeometry.needsCompactBand(127,29,55));
        assertFalse(WatchLaterLayoutGeometry.needsCompactBand(200,29,55));
        assertFalse(WatchLaterLayoutGeometry.needsCompactBand(180,16,30));
    }

    @Test public void titleReflowKeepsRealCoverAndMeasuredTextWidth() {
        float fraction=WatchLaterLayoutGeometry.coverFraction(240,16,216,43f,90);
        assertTrue(fraction<.48f);
        assertTrue(fraction*240>=90f);
        assertTrue(240-16-fraction*240>=3*43);
        assertEquals(.48f,WatchLaterLayoutGeometry.coverFraction(240,16,50,43f,90),.001f);
    }

    @Test public void measuredLongestFilterLabelNeedsARealChord() {
        // Old heuristic used 3 * a line height even when the actual label
        // and padding were wider. A 210px label cannot fit the old top band.
        assertNull(WatchLaterLayoutGeometry.filterBand(0,30,240,60,8,8,225,
                0,0,240,240,120,120,119,true));
        assertNull(WatchLaterLayoutGeometry.filterBand(0,30,240,120,8,8,210,
                0,0,240,240,120,120,119,true)); // width fits rectangular display, not a tall circle band
        int[] shifted=WatchLaterLayoutGeometry.filterBand(0,5,240,32,8,8,180,
                0,0,240,240,120,120,119,true);
        assertNotNull(shifted);
        assertTrue(shifted[2]>5);
        assertTrue(240-shifted[0]-shifted[1]>=180);
        int[] wrapped=WatchLaterLayoutGeometry.filterBand(0,30,240,64,8,8,130,
                0,0,240,240,120,120,119,true);
        assertNotNull(wrapped);
        assertTrue(240-wrapped[0]-wrapped[1]>=130);
        // No lower safe band exists when the fixed heading occupies too much.
        assertNull(WatchLaterLayoutGeometry.filterBand(0,200,240,50,8,8,110,
                0,0,240,240,120,120,119,true));
        assertArrayEquals(new int[]{8,8,30},WatchLaterLayoutGeometry.filterBand(0,30,240,50,8,8,180,
                0,0,240,240,120,120,119,false));
    }

    @Test public void roundEmptyStateUsesActualSafeChordNotOnlyHeight() {
        // The original native round high-zoom message spans the lower circle,
        // although its line height alone is less than the measured parent.
        // Centering this box in the remaining list would clip its lower corners;
        // placing it against the widest currently available chord succeeds.
        assertEquals(233,WatchLaterLayoutGeometry.emptyTop(233,384,192,330,50,192,192,191,true));
        assertEquals(-1,WatchLaterLayoutGeometry.emptyTop(233,384,192,350,60,192,192,191,true));
        assertEquals(233,WatchLaterLayoutGeometry.emptyTop(233,384,192,214,104,192,192,191,true));
        assertEquals(283,WatchLaterLayoutGeometry.emptyTop(233,384,192,330,50,192,192,191,false));
        assertEquals(-1,WatchLaterLayoutGeometry.emptyTop(250,280,192,214,104,192,192,191,true));
    }
}
