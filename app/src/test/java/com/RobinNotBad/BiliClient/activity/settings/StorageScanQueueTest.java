package com.RobinNotBad.BiliClient.activity.settings;

import org.junit.Test;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.List;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;

import static org.junit.Assert.*;

/** The actual queue retains one worker even when the first scan is blocked in IO. */
public class StorageScanQueueTest {
    @Test public void blockedScanDoesNotLaunchAnotherWorkerAndOnlyNewestPendingRuns() throws Exception {
        List<Runnable> jobs = Collections.synchronizedList(new ArrayList<>());
        List<String> executed = Collections.synchronizedList(new ArrayList<>());
        StorageScanQueue queue = new StorageScanQueue(jobs::add);
        CountDownLatch entered = new CountDownLatch(1), release = new CountDownLatch(1);
        queue.submit(() -> {
            executed.add("first-start");
            entered.countDown();
            try {
                if (!release.await(5, TimeUnit.SECONDS)) throw new AssertionError("test latch timed out");
                executed.add("first-end");
            } catch (InterruptedException interrupted) {
                Thread.currentThread().interrupt();
                throw new AssertionError(interrupted);
            }
        });
        assertEquals(1, jobs.size());
        Thread worker = new Thread(jobs.remove(0), "synthetic-storage-scan");
        worker.start();
        try {
            assertTrue(entered.await(5, TimeUnit.SECONDS));
            queue.submit(() -> executed.add("obsolete"));
            queue.submit(() -> executed.add("newest"));
            assertTrue("no second executor job while first is in flight", jobs.isEmpty());
            assertEquals(Collections.singletonList("first-start"), executed);
        } finally {
            release.countDown();
            worker.join(5000);
        }
        assertFalse(worker.isAlive());
        assertEquals(Arrays.asList("first-start", "first-end", "newest"), executed);
        assertTrue(jobs.isEmpty());
        queue.submit(() -> executed.add("after-idle"));
        assertEquals(1, jobs.size());
        jobs.remove(0).run();
        assertEquals(Arrays.asList("first-start", "first-end", "newest", "after-idle"), executed);
    }
}
