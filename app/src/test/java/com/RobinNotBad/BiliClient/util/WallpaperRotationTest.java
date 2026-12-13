package com.RobinNotBad.BiliClient.util;

import static org.junit.Assert.assertEquals;
import org.junit.Test;

public class WallpaperRotationTest {
    private static int mask(int... slots) {
        int result = 0;
        for (int slot : slots) result |= 1 << (slot - 1);
        return result;
    }

    @Test public void optOutAlwaysPreservesOriginalEvenWhenLibraryIsFull() {
        assertEquals(0, WallpaperRotation.nextSlot(0, 31, 31, 3));
        assertEquals(0, WallpaperRotation.nextSlot(-7, 31, 31, 3));
    }

    @Test public void fixedSelectionNeverRotatesAndMissingFileFallsBack() {
        assertEquals(3, WallpaperRotation.nextSlot(3, mask(1, 3), mask(1), 1));
        assertEquals(0, WallpaperRotation.nextSlot(3, mask(1, 2), mask(1, 3), 3));
    }

    @Test public void rotationSkipsMissingAndExcludedAndWrapsBySlot() {
        int rotate = WallpaperRotation.ROTATE;
        assertEquals(4, WallpaperRotation.nextSlot(rotate, mask(1, 4, 5), mask(1, 3, 4), 1));
        assertEquals(1, WallpaperRotation.nextSlot(rotate, mask(1, 4, 5), mask(1, 3, 4), 4));
        assertEquals(0, WallpaperRotation.nextSlot(rotate, mask(1, 4, 5), mask(2, 3), 4));
    }

    @Test public void singleIncludedSlotAndCorruptCursorAreDeterministic() {
        int rotate = WallpaperRotation.ROTATE;
        assertEquals(5, WallpaperRotation.nextSlot(rotate, mask(5), mask(4, 5), 100));
        assertEquals(5, WallpaperRotation.nextSlot(rotate, mask(5), mask(4, 5), 5));
    }

    @Test public void theAdderUsesFirstFreeSlotAndNeverSelectsOccupiedSlot() {
        int rotate = WallpaperRotation.ROTATE;
        assertEquals(2, WallpaperRotation.nextSlot(rotate, ~mask(1, 4), 31, 0));
        assertEquals(0, WallpaperRotation.nextSlot(rotate, ~31, 31, 0));
    }
}
