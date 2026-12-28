package com.RobinNotBad.BiliClient.service;

import org.junit.Test;

import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicReference;

import static org.junit.Assert.*;

/** Identity and concurrency checks for the exact registry used by the audio proxy. */
public class AudioCacheOwnershipTest {
    @Test public void sameCidOldReleaseCannotRetireNewSourceOrInFlightRange() {
        AudioCacheOwnership ownership = new AudioCacheOwnership();
        AudioCacheOwnership.Lease a = ownership.tryPin(7);
        AudioCacheOwnership.Lease b = ownership.tryPin(8);
        AudioCacheOwnership.Lease nextA = ownership.tryPin(7);
        AudioCacheOwnership.Lease oldRange = a.relatedUse();
        assertSame(a.writeLock(), nextA.writeLock());
        assertSame(a.writeLock(), oldRange.writeLock());
        assertNotSame(a.writeLock(), b.writeLock());
        assertNull(ownership.tryReserve(7));
        a.close();
        a.close();
        assertNull("stale source cannot open a new request", a.relatedUse());
        assertNull("next source and old in-flight fd are still protected", ownership.tryReserve(7));
        nextA.close();
        assertNull("old range owns its file until response closes", ownership.tryReserve(7));
        oldRange.close();
        try (AudioCacheOwnership.Reservation reservation = ownership.tryReserve(7)) {
            assertNotNull(reservation);
            assertNull(ownership.tryPin(7));
            assertNull(ownership.tryUse(7));
            assertNull(ownership.tryReserve(7));
            assertNull("different active source remains pinned", ownership.tryReserve(8));
        }
        AudioCacheOwnership.Lease freshA = ownership.tryPin(7);
        assertNotNull(freshA);
        assertNotSame(a.writeLock(), freshA.writeLock());
        a.close();
        assertNull(ownership.tryReserve(7));
        freshA.close();
        b.close();
        assertFalse(ownership.hasPins());
    }

    @Test public void reservedFileRejectsNewClaimsWithoutWaitingAndSkipsPrefetchInFlight() throws Exception {
        AudioCacheOwnership ownership = new AudioCacheOwnership();
        CountDownLatch held = new CountDownLatch(1), release = new CountDownLatch(1);
        AtomicReference<Throwable> failure = new AtomicReference<>();
        Thread prefetch = new Thread(() -> {
            try (AudioCacheOwnership.Lease use = ownership.tryUse(19)) {
                assertNotNull(use);
                held.countDown();
                assertTrue(release.await(5, TimeUnit.SECONDS));
            } catch (Throwable error) {
                failure.set(error);
            }
        });
        prefetch.start();
        try {
            assertTrue(held.await(5, TimeUnit.SECONDS));
            assertNull(ownership.tryReserve(19));
            try (AudioCacheOwnership.Reservation other = ownership.tryReserve(20)) {
                assertNotNull(other);
                assertNull(ownership.tryPin(20));
                assertNull(ownership.tryUse(20));
            }
        } finally {
            release.countDown();
            prefetch.join(5000);
        }
        assertNull(failure.get());
        assertFalse(prefetch.isAlive());
        try (AudioCacheOwnership.Reservation free = ownership.tryReserve(19)) {
            assertNotNull(free);
        }
    }

    @Test public void unprovenNativeRetirementDisablesMutationWithoutLeakingPins() {
        AudioCacheOwnership ownership = new AudioCacheOwnership();
        AudioCacheOwnership.Lease uncertain = ownership.tryPin(1);
        AudioCacheOwnership.Lease existing = ownership.tryPin(2);
        ownership.quarantine();
        uncertain.close();
        assertTrue(ownership.isQuarantined());
        assertNull(ownership.tryReserve(1));
        assertNull(ownership.tryPin(3));
        assertNull(ownership.tryUse(3));
        // Existing source can serve upstream during quarantine.
        AudioCacheOwnership.Lease passthrough = existing.relatedUse();
        assertNotNull(passthrough);
        passthrough.close();
        existing.close();
        assertFalse(ownership.hasPins());
        assertNull(ownership.tryReserve(2));
    }
}
