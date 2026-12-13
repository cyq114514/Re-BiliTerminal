package com.RobinNotBad.BiliClient.activity.player;

import java.util.concurrent.ThreadPoolExecutor;

/**
 * Bounds how long an online player waits behind the process-wide native release FIFO.
 * Ownership methods run on the UI queue. Timing out removes only the restart marker:
 * it must never interrupt a native release or race a new decoder against that release.
 */
final class PlaybackReleaseWait {
    static final long TIMEOUT_MS = 12_000;

    interface UiQueue {
        void post(Runnable callback);
        void postDelayed(Runnable callback, long delayMs);
        void remove(Runnable callback);
    }

    private final ThreadPoolExecutor releases;
    private final UiQueue ui;
    private Wait active;

    PlaybackReleaseWait(ThreadPoolExecutor releases, UiQueue ui) {
        this.releases = releases;
        this.ui = ui;
    }

    void await(Runnable ready, Runnable timedOut) {
        cancel();
        Wait next = new Wait(ready, timedOut);
        active = next;
        ui.postDelayed(next.deadline, TIMEOUT_MS);
        releases.execute(next.marker);
    }

    void cancel() {
        Wait old = active;
        if (old == null) return;
        active = null;
        ui.remove(old.deadline);
        releases.remove(old.marker);
        old.ready = null;
        old.timedOut = null;
    }

    private void finish(Wait wait, boolean succeeded) {
        if (active != wait) return;
        Runnable callback = succeeded ? wait.ready : wait.timedOut;
        cancel();
        callback.run();
    }

    private final class Wait {
        private Runnable ready;
        private Runnable timedOut;

        Wait(Runnable ready, Runnable timedOut) {
            this.ready = ready;
            this.timedOut = timedOut;
        }

        private final Runnable marker = () -> ui.post(() -> finish(this, true));
        private final Runnable deadline = () -> finish(this, false);
    }
}
