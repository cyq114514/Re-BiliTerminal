package com.RobinNotBad.BiliClient.service;

import java.util.concurrent.Executor;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.locks.ReentrantReadWriteLock;

/** Serialize one cache purge against proxy readers/writers without making playback wait for disk. */
final class AudioCacheMaintenance {
    interface Check { boolean get(); }

    private static final int IDLE = 0, PENDING = 1, PURGED = 2;
    private final AtomicInteger state = new AtomicInteger(IDLE);
    private final ReentrantReadWriteLock lock = new ReentrantReadWriteLock(true);
    private final Executor diskWorker;

    AudioCacheMaintenance(Executor diskWorker) {
        this.diskWorker = diskWorker;
    }

    boolean tryUse() {
        if (state.get() == PENDING || !lock.readLock().tryLock()) return false;
        if (state.get() == PENDING) {
            endUse();
            return false;
        }
        return true;
    }

    void endUse() {
        lock.readLock().unlock();
    }

    // Call only inside a cache-use lease, after checking that the cache has been enabled again.
    void markReenabled() {
        state.compareAndSet(PURGED, IDLE);
    }

    void purgeWhenDisabled(Check disabled, Check purge) {
        if (!disabled.get() || !state.compareAndSet(IDLE, PENDING)) return;
        try {
            diskWorker.execute(() -> {
                lock.writeLock().lock();
                try {
                    boolean done = disabled.get() && purge.get();
                    state.set(done ? PURGED : IDLE);
                } finally {
                    state.compareAndSet(PENDING, IDLE);
                    lock.writeLock().unlock();
                }
            });
        } catch (RuntimeException rejected) {
            state.compareAndSet(PENDING, IDLE);
            throw rejected;
        }
    }
}
