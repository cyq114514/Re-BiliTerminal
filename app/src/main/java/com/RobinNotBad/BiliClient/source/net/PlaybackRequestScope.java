package com.RobinNotBad.BiliClient.source.net;

import java.io.InterruptedIOException;
import java.util.ArrayList;
import java.util.concurrent.TimeUnit;
import okhttp3.Call;

/** Per-worker binding; the owning chooser directly cancels every active hop on supersede. */
public final class PlaybackRequestScope {
    private static final ThreadLocal<PlaybackRequestScope> LOCAL = new ThreadLocal<>();
    private final long deadline;
    private final boolean speculative;
    private final ArrayList<Call> calls = new ArrayList<>();
    private boolean cancelled;
    public PlaybackRequestScope(long ms, boolean speculative) {
        deadline = System.nanoTime() + TimeUnit.MILLISECONDS.toNanos(Math.max(0, ms));
        this.speculative = speculative;
    }
    public static boolean metadataOnly() {
        PlaybackRequestScope s = LOCAL.get(); return s != null && s.speculative;
    }
    public void run(Runnable task) {
        LOCAL.set(this);
        try { synchronized (this) { if (cancelled) return; } task.run(); }
        finally { synchronized (this) { calls.clear(); } LOCAL.remove(); }
    }
    public void cancel() {
        Call[] pending;
        synchronized (this) { cancelled = true; pending = calls.toArray(new Call[0]); calls.clear(); }
        for (Call call : pending) call.cancel();
    }
    public static void bind(Call call, long ms) throws InterruptedIOException {
        PlaybackRequestScope s = LOCAL.get();
        if (s != null) synchronized (s) {
            long left = TimeUnit.NANOSECONDS.toMillis(s.deadline - System.nanoTime());
            if (s.cancelled || left <= 0 || Thread.currentThread().isInterrupted())
                throw new InterruptedIOException("selection ended");
            ms = ms > 0 ? Math.min(ms, left) : left;
            s.calls.add(call);
        }
        if (ms > 0) call.timeout().timeout(ms, TimeUnit.MILLISECONDS);
    }
}
