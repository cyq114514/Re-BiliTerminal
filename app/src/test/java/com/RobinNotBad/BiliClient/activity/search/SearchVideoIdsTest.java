package com.RobinNotBad.BiliClient.activity.search;

import org.junit.Test;

import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

public class SearchVideoIdsTest {
    @Test public void keepsFirstOccurrenceAcrossPagesUntilRefresh() {
        SearchVideoIds ids = new SearchVideoIds();
        assertTrue(ids.accept("video", "BV1a"));
        assertFalse(ids.accept("video", "BV1a"));
        assertTrue(ids.accept("video", "BV1A"));
        assertFalse(ids.accept("video", "BV1a"));
        assertFalse(ids.accept("video", "BV1A"));
        ids.clear();
        assertTrue(ids.accept("video", "BV1a"));
    }

    @Test public void keepsMixedCardsAndMissingIds() {
        SearchVideoIds ids = new SearchVideoIds();
        for (int i = 0; i < 2; i++) {
            assertTrue(ids.accept("media_bangumi", "123"));
            assertTrue(ids.accept("video", null));
            assertTrue(ids.accept("video", ""));
            assertTrue(ids.accept("video", " "));
        }
        assertTrue(ids.accept("video", "123"));
    }
}
