package com.RobinNotBad.BiliClient.util;

import static org.junit.Assert.assertEquals;

import org.junit.Test;

public class WallpaperFitTest {
    @Test public void existingAndUnsupportedPreferencesStillFillTheScreen() {
        assertEquals(WallpaperFit.COVER, WallpaperFit.fromId(0));
        assertEquals(WallpaperFit.COVER, WallpaperFit.fromId(-1));
        assertEquals(WallpaperFit.COVER, WallpaperFit.fromId(Integer.MAX_VALUE));
    }

    @Test public void onlyExplicitContainKeepsTheWholeImage() {
        assertEquals(WallpaperFit.CONTAIN, WallpaperFit.fromId(1));
        assertEquals(WallpaperFit.CONTAIN, WallpaperFit.fromId(WallpaperFit.CONTAIN.id));
    }
}
