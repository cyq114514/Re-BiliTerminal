package com.RobinNotBad.BiliClient.util;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import org.junit.Test;

import java.util.Arrays;

public class MenuVisibilityTest {
    @Test public void coreDestinationsStayFixed() {
        for (String key : new String[]{"recommend", "local", "search", "settings"})
            assertTrue(MenuVisibility.fixed(key));
        assertFalse(MenuVisibility.fixed("live"));
    }

    @Test public void legacyVisibilityDefaultsStayTheSame() {
        for (String key : new String[]{"bangumi", "short_video", "popular", "hotsearch",
                "dynamic", "myspace", "message"})
            assertTrue(MenuVisibility.defaultEnabled(key));
        for (String key : new String[]{"live", "precious", "ranking", "timeline"})
            assertFalse(MenuVisibility.defaultEnabled(key));
    }

    @Test public void signedOutUsersNeverSeeMemberDestinationsViaMore() {
        for (String key : new String[]{"dynamic", "myspace", "message", "follow_videos"}) {
            assertTrue(MenuVisibility.allowed(key, true));
            assertFalse(MenuVisibility.allowed(key, false));
        }
        assertTrue(MenuVisibility.allowed("live", false));
        assertTrue(MenuVisibility.allowed("announcement", false));
    }

    @Test public void movieRemainsOffAndFollowedUploadsRemainsEnabled() {
        assertFalse(MenuVisibility.defaultEnabled("movie"));
        assertTrue(MenuVisibility.defaultEnabled("follow_videos"));
        assertTrue(MenuVisibility.allowed("movie", false));
        assertFalse(MenuVisibility.allowed("follow_videos", false));
    }

    @Test public void originalStartupOptionsDoNotShift() {
        String[] legacy = {"", "recommend", "bangumi", "short_video", "popular", "hotsearch",
                "precious", "ranking", "live", "timeline", "search", "dynamic", "myspace",
                "message", "local", "settings", MenuVisibility.LAUNCH_MENU};
        for (int i = 0; i < legacy.length; i++) {
            assertEquals(legacy[i], MenuVisibility.launchKey(i));
            assertEquals(i, MenuVisibility.launchId(legacy[i]));
        }
        assertEquals(17, MenuVisibility.launchId("movie"));
        assertEquals(18, MenuVisibility.launchId("follow_videos"));
        assertEquals(19, MenuVisibility.launchId("music"));
        assertEquals(20, MenuVisibility.launchId("announcement"));
        assertEquals("", MenuVisibility.launchKey(-1));
        assertEquals("", MenuVisibility.launchKey(Integer.MAX_VALUE));
    }

    @Test public void musicEntryIsAppendedEnabledAndAvailableSignedOut() {
        assertTrue(MenuVisibility.defaultEnabled("music"));
        assertTrue(MenuVisibility.allowed("music", false));
        assertFalse(MenuVisibility.fixed("music"));
    }

    @Test public void orderIgnoresMissingAndDuplicateEntriesWithoutResettingKnownEntries() {
        assertEquals(Arrays.asList("search", "recommend", "movie", "follow_videos"),
                MenuVisibility.sortedKeys("search;legacy;search;recommend",
                        Arrays.asList("recommend", "movie", "search", "follow_videos")));
    }
}
