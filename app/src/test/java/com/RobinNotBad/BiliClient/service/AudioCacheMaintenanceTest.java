package com.RobinNotBad.BiliClient.service;

import org.junit.Test;

import java.util.ArrayDeque;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;

import static org.junit.Assert.*;

public class AudioCacheMaintenanceTest {
    @Test
    public void repeatedDisabledStartsQueueOnlyOnePurgeUntilCacheIsUsedAgain() {
        ArrayDeque<Runnable> queue = new ArrayDeque<>();
        AudioCacheMaintenance maintenance = new AudioCacheMaintenance(queue::add);
        AtomicInteger calls = new AtomicInteger();
        maintenance.purgeWhenDisabled(() -> true, () -> calls.incrementAndGet() > 0);
        maintenance.purgeWhenDisabled(() -> true, () -> calls.incrementAndGet() > 0);
        assertEquals(1, queue.size());
        assertFalse("Playback never waits on a scheduled purge", maintenance.tryUse());
        queue.remove().run();
        maintenance.purgeWhenDisabled(() -> true, () -> calls.incrementAndGet() > 0);
        assertTrue(queue.isEmpty());
        assertEquals(1, calls.get());
        assertTrue(maintenance.tryUse());
        maintenance.markReenabled();
        maintenance.endUse();
        maintenance.purgeWhenDisabled(() -> true, () -> calls.incrementAndGet() > 0);
        assertEquals(1, queue.size());
    }

    @Test
    public void turningCacheBackOnBeforeWorkerStartsDoesNotDelete() {
        ArrayDeque<Runnable> queue = new ArrayDeque<>();
        AudioCacheMaintenance maintenance = new AudioCacheMaintenance(queue::add);
        AtomicBoolean disabled = new AtomicBoolean(true);
        AtomicInteger deleteCalls = new AtomicInteger();
        maintenance.purgeWhenDisabled(disabled::get, () -> deleteCalls.incrementAndGet() > 0);
        disabled.set(false);
        queue.remove().run();
        assertEquals(0, deleteCalls.get());
        assertTrue(maintenance.tryUse());
        maintenance.endUse();
    }

    @Test
    public void purgeWaitsForAnExistingLeaseWithoutBlockingNewPlayback() throws Exception {
        ArrayDeque<Runnable> queue = new ArrayDeque<>();
        AudioCacheMaintenance maintenance = new AudioCacheMaintenance(queue::add);
        AtomicInteger deleteCalls = new AtomicInteger();
        assertTrue(maintenance.tryUse());
        maintenance.purgeWhenDisabled(() -> true, () -> deleteCalls.incrementAndGet() > 0);
        Thread runner = new Thread(queue.remove());
        runner.start();
        try {
            assertFalse(maintenance.tryUse());
            assertEquals(0, deleteCalls.get());
        } finally {
            maintenance.endUse();
            runner.join(2000);
        }
        assertFalse(runner.isAlive());
        assertEquals(1, deleteCalls.get());
    }
}
