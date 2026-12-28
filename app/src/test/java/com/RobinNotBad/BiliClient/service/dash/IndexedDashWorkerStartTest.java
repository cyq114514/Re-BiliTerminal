package com.RobinNotBad.BiliClient.service.dash;

import org.junit.Test;

import java.io.IOException;
import java.net.HttpURLConnection;
import java.net.Socket;
import java.net.URL;
import java.util.Collections;
import java.util.Map;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;

import okhttp3.HttpUrl;
import okhttp3.OkHttpClient;

import static org.junit.Assert.*;

/** Inject failure at Thread.start, not at connect/accept; never exhaust the test JVM. */
public class IndexedDashWorkerStartTest {
    @Test public void nativeWorkerUnavailableRetiresSessionWithoutUncaughtError() throws Exception {
        startFailure(new OutOfMemoryError("pthread_create (1040KB stack) failed: Try again"), true);
    }

    @Test public void unrelatedHeapErrorIsNotSwallowed() throws Exception {
        startFailure(new OutOfMemoryError("Failed to allocate a 4096 byte allocation"), false);
    }

    @Test public void otherNativeErrorsAndMalformedMessagesEscape() throws Exception {
        for (String reason : new String[]{null, "pthread_create (1040KB stack) failed: Permission denied",
                "pthread_create (xKB stack) failed: Try again", "pthread_create (KB stack) failed: Try again"})
            startFailure(new OutOfMemoryError(reason), false);
    }

    private static void startFailure(OutOfMemoryError failure, boolean handled) throws Exception {
        AtomicReference<Thread> listener = new AtomicReference<>();
        AtomicReference<Throwable> uncaught = new AtomicReference<>();
        AtomicInteger attempts = new AtomicInteger();
        CountDownLatch attempted = new CountDownLatch(1);
        try (IndexedDashCore core = core(null)) {
            core.workers.setThreadFactory(task -> {
                Thread caller = Thread.currentThread();
                listener.set(caller);
                caller.setUncaughtExceptionHandler((t, e) -> uncaught.set(e));
                return new Thread(task) {
                    @Override public synchronized void start() {
                        attempts.incrementAndGet();
                        attempted.countDown();
                        throw failure;
                    }
                };
            });
            try (Socket peer = new Socket("127.0.0.1", core.server.getLocalPort())) {
                peer.setSoTimeout(5000);
                assertTrue("listener did not submit a worker", attempted.await(5, TimeUnit.SECONDS));
                listener.get().join(5000);
                assertFalse("accept loop still running", listener.get().isAlive());
                assertEquals(1, attempts.get());
                if (handled) {
                    assertNull("worker failure escaped the session", uncaught.get());
                    assertTrue("unserved socket retained", core.peers.isEmpty());
                } else {
                    assertSame(failure, uncaught.get());
                }
                assertEquals("unserved socket was not closed", -1, peer.getInputStream().read());
                assertTrue(core.server.isClosed());
                assertTrue(core.workers.isShutdown());
                assertTrue(core.prep.isShutdown());
            }
        }
    }

    @Test public void ordinaryPoolSaturationDropsOnePeerButKeepsServing() throws Exception {
        CountDownLatch busy = new CountDownLatch(1);
        CountDownLatch release = new CountDownLatch(1);
        CountDownLatch finished = new CountDownLatch(8);
        try (IndexedDashCore core = core((name, v, id, x, y, z) -> {
            if ("worker_busy".equals(name)) busy.countDown();
        })) {
            try {
                // Four active workers and four queued requests fill the existing bounded pool.
                for (int i = 0; i < 8; i++) core.workers.execute(() -> {
                    try { release.await(); }
                    catch (InterruptedException e) { Thread.currentThread().interrupt(); }
                    finally { finished.countDown(); }
                });
                try (Socket peer = new Socket("127.0.0.1", core.server.getLocalPort())) {
                    peer.setSoTimeout(5000);
                    assertTrue(busy.await(5, TimeUnit.SECONDS));
                    assertEquals(-1, peer.getInputStream().read());
                }
            } finally {
                release.countDown();
            }
            assertTrue(finished.await(5, TimeUnit.SECONDS));
            HttpURLConnection manifest = (HttpURLConnection) new URL(core.url()).openConnection(java.net.Proxy.NO_PROXY);
            try {
                manifest.setConnectTimeout(5000);
                manifest.setReadTimeout(5000);
                assertEquals(200, manifest.getResponseCode());
                assertTrue(manifest.getContentType().startsWith("application/dash+xml"));
            } finally {
                manifest.disconnect();
            }
        }
    }

    private static IndexedDashCore core(IndexedDashCore.Listener listener) throws IOException {
        IndexedDashCore.Track track = new IndexedDashCore.Track(
                Collections.singletonList("https://fixture.invalid/stream"), 64000, "", null, null);
        OkHttpClient origin = new OkHttpClient.Builder().addInterceptor(chain -> {
            throw new IOException("offline fixture");
        }).build();
        return new IndexedDashCore(track, track, 1000, listener, origin, new IndexedTransport.Policy() {
            public boolean trusted(String host) { return false; }
            public Map<String, String> headers(HttpUrl url) { return Collections.emptyMap(); }
        });
    }
}
