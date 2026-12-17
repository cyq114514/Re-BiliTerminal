package com.RobinNotBad.BiliClient.service;

import org.junit.Test;
import static org.junit.Assert.*;

public class DownloadWorkerGateTest {
    @Test public void stickyRedeliveryDoesNotCreateAnotherWorker() {
        DownloadWorkerGate<Object> lease = new DownloadWorkerGate<>();
        Object service = new Object();
        assertTrue(lease.acquire(service));
        assertFalse(lease.acquire(service));
        assertFalse(lease.hasSuccessor());
        assertSame(service, lease.owner());
        assertNull(lease.finish(service, false));
    }

    @Test public void keepsItsLeaseWhenInsertionRacesWithEmptySelection() {
        DownloadWorkerGate<Object> lease = new DownloadWorkerGate<>();
        Object service = new Object();
        assertTrue(lease.acquire(service));
        assertSame(service, lease.finish(service, true));
        assertFalse("No second start is needed", lease.acquire(service));
        assertNull(lease.finish(service, false));
    }

    @Test public void stoppingOldServiceDoesNotLoseNewStart() {
        DownloadWorkerGate<Object> lease = new DownloadWorkerGate<>();
        Object old = new Object(), replacement = new Object();
        assertTrue(lease.acquire(old));
        assertFalse(lease.acquire(replacement));
        assertTrue(lease.hasSuccessor());
        assertSame(old, lease.owner());
        assertSame(replacement, lease.finish(old, false));
        assertFalse(lease.hasSuccessor());
        assertNull(lease.finish(replacement, false));
    }

    @Test public void destroyedWaitingServiceDoesNotRestart() {
        DownloadWorkerGate<Object> lease = new DownloadWorkerGate<>();
        Object old = new Object(), rejected = new Object(), replacement = new Object();
        assertTrue(lease.acquire(old));
        assertFalse(lease.acquire(rejected));
        lease.stopWaiting(rejected);
        assertFalse(lease.hasSuccessor());
        assertFalse(lease.acquire(replacement));
        lease.stopWaiting(rejected);
        assertSame(replacement, lease.finish(old, false));
    }
}
