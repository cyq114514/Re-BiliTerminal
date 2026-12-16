package com.RobinNotBad.BiliClient.util;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertSame;

import org.junit.Test;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.List;

public class WallpaperDecodeFallbackTest {
    @Test public void coldStartKeepsSelectedSlotIfItDecodes() {
        int slot = WallpaperRotation.nextSlot(WallpaperRotation.ROTATE, 0b101, 0b101, 1);
        List<Integer> attempts = new ArrayList<>();
        Object image = new Object();
        WallpaperDecodeFallback.Result<Object> result = WallpaperDecodeFallback.decode(slot, requested -> {
            attempts.add(requested);
            return image;
        });
        assertEquals(3, result.slot);
        assertSame(image, result.value);
        assertEquals(Collections.singletonList(3), attempts);
    }

    @Test public void corruptOrMissingSlotFallsBackToTheOriginal() {
        int slot = WallpaperRotation.nextSlot(WallpaperRotation.ROTATE, 0b101, 0b101, 1);
        List<Integer> attempts = new ArrayList<>();
        Object original = new Object();
        WallpaperDecodeFallback.Result<Object> result = WallpaperDecodeFallback.decode(slot, requested -> {
            attempts.add(requested);
            return requested == WallpaperRotation.ORIGINAL ? original : null;
        });
        assertEquals(WallpaperRotation.ORIGINAL, result.slot);
        assertSame(original, result.value);
        assertEquals(Arrays.asList(3, 0), attempts);
        // The recorded rotation selection, rather than the display fallback, determines next boot.
        assertEquals(1, WallpaperRotation.nextSlot(WallpaperRotation.ROTATE, 0b101, 0b101, slot));
    }

    @Test public void unreadableSlotDoesNotPreventTryingOriginal() {
        Object original = new Object();
        WallpaperDecodeFallback.Result<Object> result = WallpaperDecodeFallback.decode(3, requested -> {
            if (requested != 0) throw new SecurityException("unreadable");
            return original;
        });
        assertEquals(0, result.slot);
        assertSame(original, result.value);
    }

    @Test public void originalModeAttemptsExactlyOneDecode() {
        List<Integer> attempts = new ArrayList<>();
        WallpaperDecodeFallback.Result<Object> result = WallpaperDecodeFallback.decode(0, requested -> {
            attempts.add(requested);
            return null;
        });
        assertNull(result.value);
        assertEquals(Collections.singletonList(0), attempts);
    }
}
