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
    @Test public void onlineAudioAndTallCacheScreensKeepOriginalOrder() {
        assertFalse(CacheAudioControls.pinFirst(null, 200, 200, 1f));
        assertFalse(CacheAudioControls.pinFirst("", 200, 200, 1f));
        assertFalse(CacheAudioControls.pinFirst("/cache/audio.m4a", 480, 720, 2f));
    }
}
