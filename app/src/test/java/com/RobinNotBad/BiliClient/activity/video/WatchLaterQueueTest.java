package com.RobinNotBad.BiliClient.activity.video;

import org.junit.Test;

import java.util.ArrayList;
import java.util.Arrays;

import static org.junit.Assert.assertArrayEquals;
import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

public class WatchLaterQueueTest {
    @Test
    public void startsAtTheSelectedItemAndPreservesTheDisplayedOrder() {
        long[] queue = WatchLaterQueue.fromSelected(Arrays.asList(11L, 42L, 13L, 14L, 42L, 15L), 42);
        assertArrayEquals(new long[]{42, 13, 14, 15}, queue);
        assertTrue(WatchLaterQueue.contains(queue, 42));
        assertFalse(WatchLaterQueue.contains(queue, 11));
        assertEquals(13, WatchLaterQueue.next(queue, 42));
        assertEquals(0, WatchLaterQueue.next(queue, 15));
    }

    @Test
    public void skipsInvalidIdentityAndNeverGuessesTheFirstItem() {
        assertArrayEquals(new long[]{5, 9}, WatchLaterQueue.fromSelected(Arrays.asList(null, -1L, 5L, 0L, 9L), 5));
        assertArrayEquals(new long[0], WatchLaterQueue.fromSelected(Arrays.asList(1L, 2L), 7));
        assertEquals(0, WatchLaterQueue.next(new long[]{1L, 2L, 3L}, 7));
        assertEquals(0, WatchLaterQueue.next(new long[]{1L, 1L, 3L}, 1));
        assertEquals(0, WatchLaterQueue.next(null, 1));
    }

    @Test
    public void acceptsOnlyAnExplicitForegroundCompletionAndAdvancesFromTheCurrentVideo() {
        assertTrue(WatchLaterQueue.shouldAdvanceOnCompletion(true, true, true, true));
        assertFalse(WatchLaterQueue.shouldAdvanceOnCompletion(false, true, true, true));
        assertFalse(WatchLaterQueue.shouldAdvanceOnCompletion(true, false, true, true));
        assertFalse(WatchLaterQueue.shouldAdvanceOnCompletion(true, true, false, true));
        assertFalse(WatchLaterQueue.shouldAdvanceOnCompletion(true, true, true, false));

        long[] queue = WatchLaterQueue.fromSelected(Arrays.asList(11L, 42L, 13L, 14L), 42);
        assertEquals(0, WatchLaterQueue.nextAfterPlayerResult(queue, 42, true, false, true));
        assertEquals(0, WatchLaterQueue.nextAfterPlayerResult(queue, 42, false, true, true));
        assertEquals(0, WatchLaterQueue.nextAfterPlayerResult(queue, 42, true, true, false));
        assertEquals(13, WatchLaterQueue.nextAfterPlayerResult(queue, 42, true, true, true));
        assertEquals(14, WatchLaterQueue.nextAfterPlayerResult(queue, 13, true, true, true));
        assertEquals(0, WatchLaterQueue.nextAfterPlayerResult(queue, 14, true, true, true));
    }

    @Test
    public void keepsLargeWatchLaterListsWithinTheIntentBudget() {
        ArrayList<Long> aids = new ArrayList<>();
        for (long aid = 1; aid <= 1000; aid++) aids.add(aid);
        long[] queue = WatchLaterQueue.fromSelected(aids, 501);
        assertEquals(200, queue.length);
        assertEquals(501, queue[0]);
        assertEquals(700, queue[199]);
        assertFalse(WatchLaterQueue.contains(new long[201], 1));
    }
}
