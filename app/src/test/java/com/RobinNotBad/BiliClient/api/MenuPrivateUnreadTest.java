package com.RobinNotBad.BiliClient.api;

import org.junit.Test;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

public class MenuPrivateUnreadTest {
    @Test public void defaultKeepsCombinedAndQuietKeepsInteractionsOnly() {
        assertEquals(11, MenuPrivateUnread.visibleCount(false, 3, 11));
        assertEquals(3, MenuPrivateUnread.visibleCount(true, 3, 11));
        assertEquals(0, MenuPrivateUnread.visibleCount(true, 0, 11));
    }

    @Test public void requestAndResponseGateRejectQuietLoggedOutAndAccountChange() {
        assertTrue(MenuPrivateUnread.shouldPoll(false, 6, 6));
        assertFalse(MenuPrivateUnread.shouldPoll(true, 6, 6));
        assertFalse(MenuPrivateUnread.shouldPoll(false, 6, 7));
        assertFalse(MenuPrivateUnread.shouldPoll(false, 0, 0));
    }
}
