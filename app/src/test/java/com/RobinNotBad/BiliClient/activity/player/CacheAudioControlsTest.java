package com.RobinNotBad.BiliClient.activity.player;

import org.junit.Test;
import static org.junit.Assert.*;

public class CacheAudioControlsTest {
    @Test public void cachedAudioGetsReachableControlsInCompactAndLandscapeWindows() {
        assertTrue(CacheAudioControls.pinFirst("/cache/video.mp4", 200, 200, 1f));
        assertTrue(CacheAudioControls.pinFirst("/cache/video.mp4", 720, 240, 2f));
        assertTrue(CacheAudioControls.pinFirst("/cache/video.mp4", 900, 800, 2f));
        assertEquals(69, CacheAudioControls.heightCap(240, 2f));
    }
    @Test public void onlyVerySmallStandaloneWindowsPinTheOriginalModeAndTransport() {
        assertTrue(CacheAudioControls.pinStandaloneFirst(true, 240, 240, 1.8f));
        assertTrue(CacheAudioControls.pinStandaloneFirst(true, 288, 288, 1.8f));
        assertFalse(CacheAudioControls.pinStandaloneFirst(true, 289, 288, 1.8f));
        assertTrue(CacheAudioControls.pinStandaloneFirst(true, 240, 240, 1.5f));
        assertFalse(CacheAudioControls.pinStandaloneFirst(true, 240, 240, 1f));
        assertFalse(CacheAudioControls.pinStandaloneFirst(false, 240, 240, 1.8f));
        assertFalse(CacheAudioControls.pinStandaloneFirst(true, 480, 720, 2f));
        assertFalse(CacheAudioControls.pinStandaloneFirst(true, 0, 240, 1.8f));
        assertFalse(CacheAudioControls.pinStandaloneFirst(true, 240, 240, 0f));
    }
    @Test public void onlineAudioAndTallCacheScreensKeepOriginalOrder() {
        assertFalse(CacheAudioControls.pinFirst(null, 200, 200, 1f));
        assertFalse(CacheAudioControls.pinFirst("", 200, 200, 1f));
        assertFalse(CacheAudioControls.pinFirst("/cache/audio.m4a", 480, 720, 2f));
    }
}
