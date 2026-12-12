package com.RobinNotBad.BiliClient.util;

import org.junit.Test;
import static org.junit.Assert.*;

public class BackgroundDecodeCacheTest {
    @Test public void staleDecoderCannotReplaceNewPicture() {
        BackgroundManager.DecodeCache<String> cache = new BackgroundManager.DecodeCache<>();
        long beforeClear = cache.read().generation;
        cache.invalidate();
        long newGeneration = cache.read().generation;
        assertTrue(cache.publish(newGeneration, "new"));
        assertFalse(cache.publish(beforeClear, "old"));
        assertEquals("new", cache.read().value);
    }

    @Test public void pageSnapshotCannotHoldUpOrChangeCurrentPublication() {
        BackgroundManager.DecodeCache<String> cache = new BackgroundManager.DecodeCache<>();
        BackgroundManager.DecodeCache.Snapshot<String> waiting = cache.read();
        assertNull(waiting.value);
        assertTrue(cache.publish(waiting.generation, "decoded once"));
        assertFalse(cache.publish(waiting.generation, "duplicate"));
        BackgroundManager.DecodeCache.Snapshot<String> visible = cache.read();
        cache.invalidate();
        assertNull(cache.read().value);
        assertEquals("decoded once", visible.value);
        assertNotSame(visible, cache.read());
    }
}
