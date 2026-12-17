package com.RobinNotBad.BiliClient.service;

import org.junit.Test;

import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;

import static org.junit.Assert.*;

public class DashQueueTransferTest {
    @Test public void serviceStopIsNotAnExplicitDeleteAndRetryGetsNewOwner() {
        DashQueueTransfer attempt = new DashQueueTransfer(42, () -> true);
        assertTrue(attempt.get());
        attempt.stop();
        assertFalse(attempt.get());
        assertFalse(attempt.isDeleted());
        DashQueueTransfer retry = new DashQueueTransfer(attempt.id, () -> true);
        assertTrue(retry.get());
        assertFalse(retry.isDeleted());
    }

    @Test public void deletionUsesSameLockAsFinalPublish() throws Exception {
        DashQueueTransfer attempt = new DashQueueTransfer(42, () -> true);
        CountDownLatch deleting = new CountDownLatch(1), deleted = new CountDownLatch(1);
        Thread delete = new Thread(() -> {
            deleting.countDown();
            attempt.delete();
            deleted.countDown();
        });
        synchronized (attempt) {
            delete.start();
            assertTrue(deleting.await(2, TimeUnit.SECONDS));
            assertEquals("Delete cannot pass the publish lock", 1, deleted.getCount());
            assertTrue(attempt.get());
            attempt.onPublished();
            assertFalse(attempt.get());
        }
        assertTrue(deleted.await(2, TimeUnit.SECONDS));
        assertTrue(attempt.isDeleted());
        assertFalse(attempt.get());
        delete.join();
    }

    @Test public void deleteBeforeFinalPublishInvalidatesOnlyThatAttempt() {
        DashQueueTransfer removed = new DashQueueTransfer(42, () -> true);
        DashQueueTransfer other = new DashQueueTransfer(43, () -> true);
        removed.delete();
        assertTrue(removed.isDeleted());
        assertFalse(removed.get());
        assertTrue(other.get());
    }
}
