package com.RobinNotBad.BiliClient.service.dash;

import java.io.IOException;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executor;
import java.util.concurrent.TimeUnit;

/** One validated, streaming response per track. Never buffer a whole segment on the Java heap. */
final class StartupSegment {
    private final IndexedTransport transport;
    private final CountDownLatch opened = new CountDownLatch(1);
    private final CountDownLatch released = new CountDownLatch(1);
    private IndexedTransport.Reply pending;
    private long requestedFirst, requestedLast;
    private volatile int target = -1;

    StartupSegment(IndexedTransport transport) {
        this.transport = transport;
    }

    static int locate(DashIndex.Sidx index, long positionMs) {
        if (positionMs <= 0) return 0;
        double tick = positionMs * (double) index.timescale / 1000;
        long end = index.earliest;
        for (int i = 0; i < index.segments.size(); i++) {
            end += index.segments.get(i).duration;
            if (tick < end) return i;
        }
        return -1;
    }

    void start(Executor executor, IndexedTransport.Track track, int part, long first, long last) {
        requestedFirst = first;
        requestedLast = last;
        target = part;
        executor.execute(() -> prepare(track, first, last));
    }

    boolean probingBeforeResume(int part) {
        return part == 0 && target > 0 && released.getCount() != 0;
    }

    private void prepare(IndexedTransport.Track track, long first, long last) {
        try {
            IndexedTransport.Reply reply = transport.open(track, first, last);
            synchronized (this) { pending = reply; }
            opened.countDown();
            // Do not leave a response parked if IJK seeks elsewhere or never opens this track.
            released.await(3, TimeUnit.SECONDS);
        } catch (IOException ignored) {
            // A speculative failure must not prevent a normal range request.
        } catch (InterruptedException interrupted) {
            Thread.currentThread().interrupt();
        } finally {
            opened.countDown();
            IndexedTransport.Reply unused;
            synchronized (this) { unused = pending; pending = null; }
            if (unused != null) {
                unused.call.cancel();
                unused.close();
            }
        }
    }

    IndexedTransport.Reply take(int part, long first, long last) throws IOException {
        if (part < 0 || probingBeforeResume(part)) return null;
        if (part != target || first != requestedFirst || last != requestedLast) {
            cancelUnused();
            return null;
        }
        try {
            if (opened.await(1200, TimeUnit.MILLISECONDS)) {
                synchronized (this) {
                    if (released.getCount() == 0) return null;
                    if (pending != null && pending.first == first && pending.last == last) {
                        IndexedTransport.Reply result = pending;
                        pending = null;
                        released.countDown();
                        return result;
                    }
                }
            }
        } catch (InterruptedException interrupted) {
            Thread.currentThread().interrupt();
            throw new IOException("startup interrupted", interrupted);
        }
        cancelUnused();
        return null;
    }

    private synchronized void cancelUnused() {
        // A claimed response belongs to serveMedia until the session closes.
        if (released.getCount() != 0) close();
    }

    void close() {
        transport.close();
        opened.countDown();
        released.countDown();
    }
}
