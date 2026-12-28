package com.RobinNotBad.BiliClient.activity.settings;

import java.util.concurrent.Executor;

/** One in-flight storage traversal, with only the most recent pending request retained.
 * Reopening a page while a legacy file listing is blocked does not start another scan. */
final class StorageScanQueue {
    private final Executor executor;
    private Runnable pending;
    private boolean running;

    StorageScanQueue(Executor executor) {
        this.executor = executor;
    }

    void submit(Runnable work) {
        synchronized (this) {
            pending = work;
            if (running) return;
            running = true;
        }
        launch();
    }

    private void launch() {
        try {
            executor.execute(this::drain);
        } catch (RuntimeException rejected) {
            synchronized (this) { running = false; pending = null; }
            throw rejected;
        }
    }

    private void drain() {
        boolean drained = false;
        try {
            while (true) {
                Runnable next;
                synchronized (this) {
                    next = pending;
                    pending = null;
                    if (next == null) {
                        running = false;
                        drained = true;
                        return;
                    }
                }
                next.run();
            }
        } finally {
            if (!drained) {
                boolean resume;
                synchronized (this) {
                    resume = pending != null;
                    running = resume;
                }
                if (resume) launch();
            }
        }
    }
}
