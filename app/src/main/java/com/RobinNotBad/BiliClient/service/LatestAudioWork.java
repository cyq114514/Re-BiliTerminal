package com.RobinNotBad.BiliClient.service;

import com.RobinNotBad.BiliClient.util.NetworkCallScope;

import java.util.concurrent.ArrayBlockingQueue;
import java.util.concurrent.FutureTask;
import java.util.concurrent.ThreadPoolExecutor;
import java.util.concurrent.TimeUnit;

/** Each lane retains one active invocation and only the newest queued replacement. */
final class LatestAudioWork {
    interface Job { void run(NetworkCallScope scope); }

    static ThreadPoolExecutor executor(String name, int threads, int backlog) {
        ThreadPoolExecutor executor = new ThreadPoolExecutor(threads, threads, 30, TimeUnit.SECONDS,
                new ArrayBlockingQueue<>(backlog), work -> {
                    Thread thread = new Thread(work, name);
                    thread.setDaemon(true);
                    return thread;
                });
        executor.allowCoreThreadTimeOut(true);
        return executor;
    }

    private final ThreadPoolExecutor executor;
    private NetworkCallScope scope;
    private FutureTask<Void> task;

    LatestAudioWork(ThreadPoolExecutor executor) {
        this.executor = executor;
    }

    // Lane ownership lives on the service main handler; the scope itself is thread-safe.
    void submit(Job job) {
        cancel();
        final NetworkCallScope nextScope = new NetworkCallScope();
        scope = nextScope;
        task = new FutureTask<>(() -> {
            try {
                if (!nextScope.isCancelled()) job.run(nextScope);
            } finally {
                nextScope.finish();
            }
            return null;
        });
        try {
            executor.execute(task);
        } catch (RuntimeException rejected) {
            cancel();
            throw rejected;
        }
    }

    void cancel() {
        if (scope != null) {
            scope.cancel();
            scope = null;
        }
        if (task != null) {
            task.cancel(true);
            executor.remove(task);
            task = null;
        }
    }
}
