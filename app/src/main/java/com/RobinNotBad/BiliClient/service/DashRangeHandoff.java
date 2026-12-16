package com.RobinNotBad.BiliClient.service;

import java.io.Closeable;
import java.io.IOException;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executor;
import java.util.concurrent.RejectedExecutionException;
import java.util.concurrent.TimeUnit;

import okhttp3.Call;
import okhttp3.Response;

/** Owns one tentative upstream read. Its body has exactly one owner. */
final class DashRangeHandoff implements Closeable {
    private final String range;
    private final long offset, total;
    private final Call call;
    private final CountDownLatch completed = new CountDownLatch(1);
    private Response ready;
    private boolean stopped, transferred, waiting;

    DashRangeHandoff(String range, long offset, long total, Call call) {
        this.range = range;
        this.offset = offset;
        this.total = total;
        this.call = call;
    }

    void start(Executor executor) {
        try {
            executor.execute(this::read);
        } catch (RejectedExecutionException e) {
            close();
        }
    }

    private void read() {
        Response candidate = null;
        try {
            if (call.isCanceled()) return;
            candidate = call.execute();
            if (candidate.body() == null
                    || candidate.body().contentLength() != total - offset
                    || !DashResumeRange.accepts(candidate.code(), candidate.header("Content-Range"),
                        candidate.header("Content-Encoding"), candidate.body().contentLength(), offset, total)
                    || !candidate.body().source().request(1)) return;
            synchronized (this) {
                if (stopped) return;
                ready = candidate;
                candidate = null;
            }
        } catch (IOException unavailable) {
            // The original path may make its own request. No headers have been emitted.
        } finally {
            if (candidate != null) candidate.close();
            completed.countDown();
        }
    }

    Response take(String actualRange, long actualTotal, long waitMs) {
        synchronized (this) {
            if (stopped || transferred || waiting || actualTotal != total || !range.equals(actualRange)) return null;
            waiting = true;
        }
        try {
            completed.await(waitMs, TimeUnit.MILLISECONDS);
        } catch (InterruptedException ex) {
            Thread.currentThread().interrupt();
        }
        synchronized (this) {
            if (!stopped && ready != null && !Thread.currentThread().isInterrupted()) {
                transferred = true;
                Response result = ready;
                ready = null;
                return result;
            }
            close();
            return null;
        }
    }

    /** Force-stop even a transferred streaming body when the entire proxy is torn down. */
    synchronized void abort() {
        if (transferred) call.cancel();
        else close();
    }

    @Override public synchronized void close() {
        if (!transferred && !stopped) {
            stopped = true;
            call.cancel();
            if (ready != null) ready.close();
            ready = null;
            completed.countDown();
        }
    }
}
