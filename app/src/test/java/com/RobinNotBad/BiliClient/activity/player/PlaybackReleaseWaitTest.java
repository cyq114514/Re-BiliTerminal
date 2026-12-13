package com.RobinNotBad.BiliClient.activity.player;

import org.junit.After;
import org.junit.Test;

import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.BlockingQueue;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.LinkedBlockingQueue;
import java.util.concurrent.ThreadPoolExecutor;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;

import static org.junit.Assert.*;

public class PlaybackReleaseWaitTest {
    private final ThreadPoolExecutor releases = new ThreadPoolExecutor(1, 1, 0L,
            TimeUnit.MILLISECONDS, new LinkedBlockingQueue<>());
    private final TestUi ui = new TestUi();
    private final PlaybackReleaseWait wait = new PlaybackReleaseWait(releases, ui);

    @After public void stop() throws InterruptedException {
        wait.cancel();
        releases.shutdownNow();
        assertTrue(releases.awaitTermination(3, TimeUnit.SECONDS));
    }

    @Test public void hungReleaseTimesOutAndOnlyRemovesQueuedRecreation() throws InterruptedException {
        CountDownLatch unlock = blockRelease();
        AtomicInteger created = new AtomicInteger();
        AtomicInteger errors = new AtomicInteger();

        wait.await(created::incrementAndGet, errors::incrementAndGet);
        assertEquals(1, releases.getQueue().size());
        ui.expire();

        assertEquals(0, created.get());
        assertEquals(1, errors.get());
        assertEquals(0, releases.getQueue().size());
        assertEquals(1, releases.getActiveCount());

        unlock.countDown();
        // Explicit retry after the old release recovers stays behind the same queue.
        wait.await(created::incrementAndGet, errors::incrementAndGet);
        ui.nextReady().run();
        assertEquals(1, created.get());
        assertEquals(1, errors.get());
        assertTrue(ui.deadlines.isEmpty());
    }

    @Test public void closingBeforeDelayedContinuationDoesNotCreateOrReport() throws Exception {
        CountDownLatch unlock = blockRelease();
        AtomicInteger sideEffects = new AtomicInteger();
        wait.await(sideEffects::incrementAndGet, sideEffects::incrementAndGet);
        wait.cancel();

        assertTrue(ui.deadlines.isEmpty());
        assertEquals(0, releases.getQueue().size());
        assertEquals(1, releases.getActiveCount()); // cancel must not interrupt native release
        unlock.countDown();
        releases.submit(() -> {}).get(3, TimeUnit.SECONDS);
        assertTrue(ui.ready.isEmpty());
        assertEquals(0, sideEffects.get());
    }

    @Test public void switchingDiscardsAlreadyPostedOldContinuation() throws InterruptedException {
        List<String> events = new ArrayList<>();
        wait.await(() -> events.add("old"), () -> events.add("old timeout"));
        Runnable postedOld = ui.nextReady();

        wait.await(() -> events.add("new"), () -> events.add("new timeout"));
        postedOld.run();
        assertTrue(events.isEmpty());

        ui.nextReady().run();
        assertEquals(java.util.Collections.singletonList("new"), events);
        assertTrue(ui.deadlines.isEmpty());
    }

    @Test public void timeoutTakesPrecedenceOverLateMainThreadContinuationExactlyOnce() throws InterruptedException {
        List<String> events = new ArrayList<>();
        wait.await(() -> events.add("ready"), () -> events.add("timeout"));
        Runnable delayed = ui.nextReady();
        ui.expire();

        delayed.run();
        delayed.run();
        assertEquals(java.util.Collections.singletonList("timeout"), events);
        assertTrue(ui.deadlines.isEmpty());
    }

    private CountDownLatch blockRelease() throws InterruptedException {
        CountDownLatch entering = new CountDownLatch(1);
        CountDownLatch unlock = new CountDownLatch(1);
        releases.execute(() -> {
            entering.countDown();
            try {
                unlock.await();
            } catch (InterruptedException exitTest) {
                Thread.currentThread().interrupt();
            }
        });
        assertTrue(entering.await(3, TimeUnit.SECONDS));
        return unlock;
    }

    private static final class TestUi implements PlaybackReleaseWait.UiQueue {
        final BlockingQueue<Runnable> ready = new LinkedBlockingQueue<>();
        final List<Runnable> deadlines = new ArrayList<>();

        @Override public void post(Runnable callback) { ready.add(callback); }
        @Override public void postDelayed(Runnable callback, long delayMs) {
            assertEquals(PlaybackReleaseWait.TIMEOUT_MS, delayMs);
            deadlines.add(callback);
        }
        @Override public void remove(Runnable callback) { deadlines.remove(callback); }

        void expire() {
            assertEquals(1, deadlines.size());
            deadlines.get(0).run();
        }

        Runnable nextReady() throws InterruptedException {
            Runnable callback = ready.poll(3, TimeUnit.SECONDS);
            assertNotNull(callback);
            return callback;
        }
    }
}
