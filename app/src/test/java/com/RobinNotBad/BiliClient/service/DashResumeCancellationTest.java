package com.RobinNotBad.BiliClient.service;

import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.RobolectricTestRunner;

import java.io.IOException;
import java.nio.ByteBuffer;
import java.util.Collections;
import java.util.List;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.FutureTask;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;

import okhttp3.HttpUrl;
import okhttp3.OkHttpClient;
import okhttp3.Protocol;
import okhttp3.Response;
import okhttp3.ResponseBody;
import okio.Buffer;
import okio.BufferedSource;
import okio.Okio;
import okio.Source;
import okio.Timeout;

import static org.junit.Assert.*;

@RunWith(RobolectricTestRunner.class)
public class DashResumeCancellationTest {
    @Test public void disarmDoesNotReadOrCloseHeldResponseOnTheCaller() throws Exception {
        verifyCloseOffCaller(false, false);
    }

    @Test public void closeDoesNotDrainHeldResponseOrWaitForCleanup() throws Exception {
        verifyCloseOffCaller(true, false);
    }

    @Test public void abortBeforeHeadersOrFirstByteLeavesFetchingWorkerAsOnlyCloser() throws Exception {
        verifyCloseOffCaller(false, true);
    }

    @Test public void failedCloseStillDisposesTheOtherResponseInTheBatch() throws Exception {
        List<HttpUrl> video = java.util.Arrays.asList(HttpUrl.parse("https://fixture.invalid/video"),
                HttpUrl.parse("https://fixture.invalid/backup"));
        List<HttpUrl> audio = Collections.singletonList(HttpUrl.parse("https://fixture.invalid/audio"));
        CountDownLatch bothReady = new CountDownLatch(2), workersCanExit = new CountDownLatch(1);
        CountDownLatch bothClosed = new CountDownLatch(2);
        AtomicInteger closeCount = new AtomicInteger();
        OkHttpClient client = new OkHttpClient.Builder().addInterceptor(chain -> {
            boolean opening = "bytes=0-".equals(chain.request().header("Range"));
            ResponseBody body = ResponseBody.create(null, new byte[4]);
            if (!opening) {
                BufferedSource source = Okio.buffer(new Source() {
                    boolean sent;
                    @Override public long read(Buffer buf, long n) {
                        if (sent) return -1;
                        sent = true;
                        buf.writeByte(1);
                        return 1;
                    }
                    @Override public Timeout timeout() { return Timeout.NONE; }
                    @Override public void close() {
                        int seq = closeCount.incrementAndGet();
                        bothClosed.countDown();
                        if (seq == 1) throw new IllegalStateException("first close failed");
                    }
                });
                body = new ResponseBody() {
                    @Override public okhttp3.MediaType contentType() { return null; }
                    @Override public long contentLength() { return 2; }
                    @Override public BufferedSource source() { return source; }
                };
            }
            return new Response.Builder().request(chain.request()).protocol(Protocol.HTTP_1_1)
                    .code(206).message("Partial Content").body(body)
                    .header("Content-Length", opening ? "4" : "2")
                    .header("Content-Range", opening ? "bytes 0-3/4" : "bytes 2-3/4").build();
        }).build();
        try (DashResumeTransport transport = new DashResumeTransport(client, video, audio, 120_000)) {
            transport.trace = line -> {
                if (!line.startsWith("event=ready track=video offset=2 ")) return;
                // Hold both unclaimed bodies before the winner queue is signalled.
                // Ignore shutdownNow's interrupt only for this test barrier.
                bothReady.countDown();
                while (workersCanExit.getCount() != 0) {
                    try {
                        if (!workersCanExit.await(6, TimeUnit.SECONDS)) return;
                    } catch (InterruptedException expected) { }
                }
            };
            try (DashResumeTransport.Transfer opening = transport.open(video, "bytes=0-")) {
                assertNotNull(opening);
            }
            transport.arm(75_000);
            FutureTask<DashResumeTransport.Transfer> opening = new FutureTask<>(() -> transport.open(video, "bytes=2-"));
            Thread worker = new Thread(opening, "waiting-for-range");
            worker.setDaemon(true);
            worker.start();
            try {
                assertTrue(bothReady.await(3, TimeUnit.SECONDS));
                transport.close();
                assertTrue("cleanup abandoned second response after first failed", bothClosed.await(3, TimeUnit.SECONDS));
                assertEquals(2, closeCount.get());
            } finally { workersCanExit.countDown(); }
            assertNull(opening.get(3, TimeUnit.SECONDS));
        } finally { workersCanExit.countDown(); }
    }

    private void verifyCloseOffCaller(boolean closeTransport, boolean abortBeforeReady) throws Exception {
        List<HttpUrl> video = Collections.singletonList(HttpUrl.parse("https://fixture.invalid/video"));
        List<HttpUrl> audio = Collections.singletonList(HttpUrl.parse("https://fixture.invalid/audio"));
        CountDownLatch audioRequested = new CountDownLatch(1), audioReady = new CountDownLatch(1);
        CountDownLatch firstByteAllowed = new CountDownLatch(abortBeforeReady ? 1 : 0);
        CountDownLatch closeEntered = new CountDownLatch(1), allowClose = new CountDownLatch(1);
        CountDownLatch closed = new CountDownLatch(1);
        AtomicReference<Thread> disposer = new AtomicReference<>();
        AtomicInteger closeCount = new AtomicInteger();

        OkHttpClient origin = new OkHttpClient.Builder().addInterceptor(chain -> {
            String path = chain.request().url().encodedPath(), range = chain.request().header("Range");
            boolean sound = path.equals("/audio"), opening = range.equals("bytes=0-");
            long offset = opening ? 0 : sound ? 92 : 2;
            byte[] bytes = sound ? opening ? openingAudio() : new byte[8] : opening ? new byte[4] : new byte[2];
            ResponseBody body = ResponseBody.create(null, bytes);
            if (sound && !opening) {
                Source held = new Source() {
                    boolean sent;
                    @Override public long read(Buffer target, long count) throws IOException {
                        audioRequested.countDown();
                        waitFor(firstByteAllowed);
                        if (sent) return -1;
                        sent = true;
                        target.writeByte(1);
                        return 1;
                    }
                    @Override public Timeout timeout() { return Timeout.NONE; }
                    @Override public void close() throws IOException {
                        closeCount.incrementAndGet();
                        disposer.set(Thread.currentThread());
                        closeEntered.countDown();
                        try { waitFor(allowClose); }
                        finally { closed.countDown(); }
                    }
                };
                BufferedSource buffer = Okio.buffer(held);
                body = new ResponseBody() {
                    @Override public okhttp3.MediaType contentType() { return null; }
                    @Override public long contentLength() { return 8; }
                    @Override public BufferedSource source() { return buffer; }
                };
            }
            return new Response.Builder().request(chain.request()).protocol(Protocol.HTTP_1_1)
                    .code(206).message("Partial Content").body(body)
                    .header("Content-Length", Integer.toString(bytes.length))
                    .header("Content-Range", "bytes " + offset + "-" + (offset + bytes.length - 1)
                            + "/" + (sound ? 100 : 4)).build();
        }).build();

        try (DashResumeTransport transport = new DashResumeTransport(origin, video, audio, 120_000)) {
            transport.trace = line -> { if (line.startsWith("event=ready track=audio ")) audioReady.countDown(); };
            try (DashResumeTransport.Transfer v = transport.open(video, "bytes=0-");
                 DashResumeTransport.Transfer a = transport.open(audio, "bytes=0-")) {
                assertNotNull(v);
                assertNotNull(a);
                byte[] bytes = a.response.body().bytes();
                a.hint.feed(bytes, bytes.length);
            }
            transport.arm(75_000);
            try (DashResumeTransport.Transfer v = transport.open(video, "bytes=2-")) {
                assertNotNull(v);
                assertEquals(2, v.response.body().bytes().length);
            }
            assertTrue(audioRequested.await(3, TimeUnit.SECONDS));
            if (!abortBeforeReady) assertTrue(audioReady.await(3, TimeUnit.SECONDS));

            FutureTask<Void> stop = new FutureTask<>(() -> {
                if (closeTransport) transport.close();
                else transport.disarm();
                // Redundant callbacks must not acquire the same body a second time.
                transport.disarm();
                return null;
            });
            Thread caller = new Thread(stop, "simulated-render-callback");
            caller.setDaemon(true);
            caller.start();

            try {
                stop.get(2, TimeUnit.SECONDS);
                firstByteAllowed.countDown();
                assertTrue("body was not closed by its owner", closeEntered.await(3, TimeUnit.SECONDS));
                assertNotSame("network-discard ran inline on the caller", caller, disposer.get());
                // Transport teardown must not wait on an already-detached body either.
                transport.close();
                assertEquals(1, closeCount.get());
            } finally {
                firstByteAllowed.countDown();
                allowClose.countDown();
            }
            assertTrue(closed.await(3, TimeUnit.SECONDS));
            assertEquals(1, closeCount.get());
        } finally {
            firstByteAllowed.countDown();
            allowClose.countDown();
        }
    }

    private static void waitFor(CountDownLatch latch) throws IOException {
        try {
            if (!latch.await(10, TimeUnit.SECONDS)) throw new IOException("fixture timeout");
        } catch (InterruptedException interrupted) {
            Thread.currentThread().interrupt();
            throw new IOException(interrupted);
        }
    }

    private static byte[] openingAudio() {
        ByteBuffer file = ByteBuffer.allocate(100);
        file.putInt(16).putInt(0x66747970).putLong(0);
        file.putInt(16).putInt(0x6d6f6f76).putLong(0);
        file.putInt(56).putInt(0x73696478).putInt(0).putInt(1).putInt(1000)
                .putInt(250).putInt(0).putInt(2);
        file.putInt(4).putInt(60_000).putInt(0);
        file.putInt(8).putInt(60_000).putInt(0);
        return file.array();
    }
}
