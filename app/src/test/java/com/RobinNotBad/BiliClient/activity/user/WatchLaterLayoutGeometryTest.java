package com.RobinNotBad.BiliClient.activity.user;

import org.junit.Test;
import static org.junit.Assert.*;

public class WatchLaterLayoutGeometryTest {
    @Test public void kitkatSquareKeepsAllThreeMeasuredLabelsVisible() {
        int inset=WatchLaterLayoutGeometry.squareInset(240,230,4,11);
        assertEquals(5,inset);
        assertArrayEquals(new int[]{5,5,44},WatchLaterLayoutGeometry.filterBand(
                0,44,240,73,inset,inset,230,0,0,240,240,120,120,119,false));
        assertEquals(11,WatchLaterLayoutGeometry.squareInset(240,200,4,11));
        assertEquals(11,WatchLaterLayoutGeometry.squareInset(240,233,4,11));
    }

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

    @Test public void naturalFilterWidthsAndMinimumConsumedBandBeatOneGlyphWrap() {
        // API19 small overflow: 220px of actual unequal labels can fit in
        // the 224px padded square; three equal 100px cells cannot.
        assertNotNull(WatchLaterLayoutGeometry.filterBand(0,50,240,39,8,8,220,
                0,0,240,240,120,120,119,false));
        assertNull(WatchLaterLayoutGeometry.filterBand(0,50,240,39,8,8,300,
                0,0,240,240,120,120,119,false));
        // Native round 384px (normal scale): fit three natural label widths
        // together at the current top rather than introducing needless overflow.
        int[] whole=WatchLaterLayoutGeometry.filterBand(0,84,384,56,16,16,280,
                0,0,384,384,192,192,191,true);
        assertNotNull(whole);assertEquals(84,whole[2]);assertTrue(384-whole[0]-whole[1]>=280);
        // Forced round preview on a tall 480x800 device: the centered circle
        // still applies, but advancing a little earlier to fit a one-glyph
        // cap can cost much more vertical height than a complete natural row.
        int[] narrow=WatchLaterLayoutGeometry.filterBand(0,60,480,146,10,10,40,
                0,0,480,800,240,400,239,true);
        int[] natural=WatchLaterLayoutGeometry.filterBand(0,60,480,58,10,10,140,
                0,0,480,800,240,400,239,true);
        assertNotNull(narrow);assertNotNull(natural);
        assertTrue(natural[2]>narrow[2]);
        assertTrue(WatchLaterLayoutGeometry.preferFilterBand(natural[2]-60,58,140,true,
                narrow[2]-60,146,40,true));
        assertFalse(WatchLaterLayoutGeometry.preferFilterBand(narrow[2]-60,146,40,true,
                natural[2]-60,58,140,true));
        assertTrue(WatchLaterLayoutGeometry.preferFilterBand(0,50,140,false,0,50,140,true));
        assertTrue(WatchLaterLayoutGeometry.preferFilterBand(10,50,140,true,10,50,100,true));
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
