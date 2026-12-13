package com.RobinNotBad.BiliClient.util;

import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import org.junit.Test;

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
        for (String key : new String[]{"dynamic", "myspace", "message"}) {
            assertTrue(MenuVisibility.allowed(key, true));
            assertFalse(MenuVisibility.allowed(key, false));
        }
        assertTrue(MenuVisibility.allowed("live", false));
    }
}
