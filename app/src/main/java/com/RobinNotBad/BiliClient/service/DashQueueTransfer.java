package com.RobinNotBad.BiliClient.service;

import com.RobinNotBad.BiliClient.util.CompletedDownload;
import com.RobinNotBad.BiliClient.util.NetworkCallScope;

/** Per-attempt owner for DASH and AU audio. Stopping preserves checkpoints; deleting also invalidates publication. */
final class DashQueueTransfer implements CompletedDownload.Active {
    final long id;
    private final CompletedDownload.Active running;
    private final NetworkCallScope calls = new NetworkCallScope();
    private volatile boolean deleted;
    private volatile boolean published;

    DashQueueTransfer(long id, CompletedDownload.Active running) {
        this.id = id;
        this.running = running;
    }

    NetworkCallScope.Binding bind() { return calls.bind(); }

    @Override public boolean get() { return !published && !calls.isCancelled() && running.get(); }

    @Override public void onPublished() { published = true; }

    synchronized void stop() { calls.cancel(); }

    synchronized void delete() {
        deleted = true;
        stop();
    }

    boolean isDeleted() { return deleted; }
}
