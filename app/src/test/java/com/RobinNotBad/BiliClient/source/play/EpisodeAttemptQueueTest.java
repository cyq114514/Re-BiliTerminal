package com.RobinNotBad.BiliClient.source.play;

import org.junit.Test;
import static org.junit.Assert.*;
import java.util.Arrays;
import java.util.Collections;
import static com.RobinNotBad.BiliClient.source.play.EpisodeAttemptQueue.*;

public class EpisodeAttemptQueueTest {
    @Test public void skippedWebResolutionNeverPenalizesTheRoute() {
        for (Failure failure : new Failure[]{Failure.WEB_DISABLED, Failure.WEB_BUDGET, Failure.WEB_UNAVAILABLE}) {
            EpisodeAttemptQueue<String> queue = new EpisodeAttemptQueue<>(Collections.singletonList("a"), 0, 25);
            assertTrue(queue.fail(queue.take(0, 1), failure, 1));
            assertFalse(failure.countsAgainstRoute());
            assertTrue(queue.explanation().contains("网页解析") || queue.explanation().contains("WebView"));
            assertFalse(queue.explanation().contains(Failure.NO_MEDIA.label));
        }
        assertTrue(Failure.WEB_EMPTY.countsAgainstRoute());
        assertTrue(Failure.NOT_FOUND.countsAgainstRoute());
        assertFalse(Failure.DENIED.countsAgainstRoute());
    }

    @Test public void onlyCachedMissingRootsRefreshOnceInOriginalSlot() {
        for (int status : new int[]{404, 410}) {
            EpisodeAttemptQueue<String> q = new EpisodeAttemptQueue<>(Arrays.asList("a","b"), 0, 25);
            Ticket<String> t = q.take(0, 1);
            assertTrue(q.prepare(t, 1));
            for (int other : new int[]{0, 401, 403, 407, 416, 429, 451, 468, 503})
                assertFalse(q.refresh(t, true, true, other, 2));
            assertFalse(q.refresh(t, false, true, status, 3));
            assertFalse(q.refresh(t, true, false, status, 4));
            assertTrue(q.refresh(t, true, true, status, 5));
            assertFalse(q.win(t, 6));
            assertNull(q.take(6, 1));
            assertTrue(q.prepare(t, 7));
            assertFalse(q.refresh(t, true, true, status, 8));
            assertTrue(q.fail(t, Failure.NOT_FOUND, 9));
            assertEquals("b", q.take(10, 1).target);
        }
    }

    @Test public void refreshCannotReviveCancelledOrExpiredWork() {
        EpisodeAttemptQueue<String> q = new EpisodeAttemptQueue<>(Arrays.asList("a","b"), 0, 25);
        Ticket<String> a = q.take(0, 2), b = q.take(0, 2);
        assertTrue(q.prepare(a, 1)); assertTrue(q.prepare(b, 1));
        assertTrue(q.refresh(a, true, true, 404, 24));
        assertFalse(q.prepare(a, 25));
        assertFalse(q.refresh(b, true, true, 410, 25));
        q.stop();
        assertFalse(q.prepare(a, 24));
        assertFalse(q.refresh(b, true, true, 410, 24));
    }

    @Test public void prepFailureCanLoseToOtherProviderInSameSession() {
        EpisodeAttemptQueue<String> q = new EpisodeAttemptQueue<>(Arrays.asList("a", "b", "c"), 0, 25_000);
        Ticket<String> a = q.take(0, 2), b = q.take(1, 2);
        assertNull(q.take(2, 99));
        assertFalse(q.win(a, 2)); // resolver address alone is not playable
        assertTrue(q.prepare(a, 3));
        assertTrue(q.fail(a, Failure.PREPARATION, 4));
        Ticket<String> c = q.take(5, 2);
        assertNotNull(c);
        assertTrue(q.prepare(b, 6)); assertTrue(q.win(b, 7));
        assertFalse(q.prepare(c, 8)); assertFalse(q.fail(a, Failure.NETWORK, 9));
        assertNull(q.take(10, 2)); assertTrue(q.done());
    }
    @Test public void cancelledOrExpiredReplyCannotHandOffOrPenalize() {
        EpisodeAttemptQueue<String> q = new EpisodeAttemptQueue<>(Arrays.asList("a","b"), 100, 25);
        Ticket<String> a = q.take(101, 1);
        assertNull(q.take(102, 1));
        assertFalse(q.prepare(a, 125)); assertFalse(q.fail(a, Failure.NO_MEDIA, 125));
        assertNull(q.take(126, 2));
        q.record(Failure.TIMEOUT); q.stop();
        assertEquals(Failure.TIMEOUT.label, q.explanation());
        assertFalse(q.live(a, Stage.RESOLVE, 101));
    }
    @Test public void staleTicketsCannotMutateAnotherSession() {
        EpisodeAttemptQueue<String> old = new EpisodeAttemptQueue<>(Collections.singletonList("same"), 0, 100);
        EpisodeAttemptQueue<String> fresh = new EpisodeAttemptQueue<>(Collections.singletonList("same"), 0, 100);
        Ticket<String> stale = old.take(0, 1), live = fresh.take(0, 1);
        old.stop();
        assertFalse(fresh.fail(stale, Failure.DENIED, 2));
        assertFalse(fresh.prepare(stale, 2));
        assertTrue(fresh.prepare(live, 3)); assertTrue(fresh.win(live, 4));
        assertFalse(fresh.win(live, 5));
    }
    @Test public void exhaustionKeepsDistinctStagesAndSafeFixedMessages() {
        EpisodeAttemptQueue<String> q = new EpisodeAttemptQueue<>(Arrays.asList("raw-secret-a","raw-secret-b"), 0, 25);
        Ticket<String> a=q.take(0,1); assertTrue(q.fail(a,Failure.DENIED,1));
        Ticket<String> b=q.take(2,1); assertTrue(q.prepare(b,3)); assertTrue(q.fail(b,Failure.PREPARATION,4));
        assertTrue(q.done()); assertTrue(q.explanation().contains(Failure.PREPARATION.label));
        assertTrue(q.explanation().contains(Failure.DENIED.label));
        assertFalse(q.explanation().contains("raw-secret"));
    }
}
