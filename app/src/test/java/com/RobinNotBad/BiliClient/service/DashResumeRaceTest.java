package com.RobinNotBad.BiliClient.service;

import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.RobolectricTestRunner;


import java.io.BufferedReader;
import java.io.IOException;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.io.OutputStream;
import java.net.HttpURLConnection;
import java.net.InetAddress;
import java.net.ServerSocket;
import java.net.Socket;
import java.net.URL;
import java.nio.charset.StandardCharsets;
import java.util.Collections;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.FutureTask;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;

import static org.junit.Assert.*;


@RunWith(RobolectricTestRunner.class)
public class DashResumeRaceTest {
    @Test public void heldAudioCannotConsumeTheVideosHttp2Window() {
        okhttp3.OkHttpClient origin = new okhttp3.OkHttpClient.Builder()
                .followRedirects(false).followSslRedirects(false).build();
        okhttp3.OkHttpClient warm = DashResumeTransport.warmClient(origin);
        assertNotNull(warm);
        assertEquals(Collections.singletonList(okhttp3.Protocol.HTTP_1_1), warm.protocols());
        assertTrue(origin.protocols().contains(okhttp3.Protocol.HTTP_2));
        assertSame(origin.sslSocketFactory(), warm.sslSocketFactory());
        assertSame(origin.hostnameVerifier(), warm.hostnameVerifier());
        assertEquals(origin.certificatePinner(), warm.certificatePinner());
        assertSame(origin.dns(), warm.dns());
        assertFalse(warm.followRedirects());
        assertFalse(warm.followSslRedirects());
        assertSame(warm, DashResumeTransport.warmClient(warm));
        okhttp3.OkHttpClient h2Only = origin.newBuilder()
                .protocols(Collections.singletonList(okhttp3.Protocol.H2_PRIOR_KNOWLEDGE)).build();
        assertNull(DashResumeTransport.warmClient(h2Only));
    }

    @Test public void slowResumeUsesBackupAndDoesNotCutOffItsResponseBody() throws Exception {
        CountDownLatch releasePrimary = new CountDownLatch(1);
        try (Fixture cdn = new Fixture()) {
            FutureTask<Void> server = cdn.serve(() -> {
                cdn.opening();
                try (Socket primary = cdn.accept("/primary", "bytes=2-")) {
                    // Serve backup before primary sends any headers; send two body bytes apart.
                    try (Socket backup = cdn.accept("/backup", "bytes=2-")) {
                        partial(backup, "2-3/4", 2);
                        backup.getOutputStream().write(7);
                        Thread.sleep(DashResumeTransport.HEDGE_MS + 100);
                        backup.getOutputStream().write(8);
                    }
                    assertTrue(releasePrimary.await(3, TimeUnit.SECONDS));
                }
            });
            try (DashPlaybackProxy proxy = cdn.proxy()) {
                assertEquals(1, first(cdn.video(proxy), "bytes=0-"));
                proxy.armStartupResume(75_000);
                HttpURLConnection c = request(cdn.video(proxy), "bytes=2-");
                try (InputStream body = c.getInputStream()) {
                    assertEquals(206, c.getResponseCode());
                    assertEquals("bytes 2-3/4", c.getHeaderField("Content-Range"));
                    assertEquals(7, body.read());
                    assertEquals(8, body.read());
                    assertEquals(-1, body.read());
                } finally {
                    c.disconnect();
                    releasePrimary.countDown();
                }
                server.get(6, TimeUnit.SECONDS);
            } finally { releasePrimary.countDown(); }
        }
    }

    @Test public void fastCorrectPrimaryUsesNoBackupAndUnarmedRangesRemainUnchanged() throws Exception {
        try (Fixture cdn = new Fixture()) {
            FutureTask<Void> server = cdn.serve(() -> {
                cdn.opening();
                try (Socket c = cdn.accept("/primary", "bytes=2-")) {
                    partial(c, "2-3/4", 2);
                    c.getOutputStream().write(new byte[]{5, 6});
                }
                // A post-start seek still uses the old path; the one-shot state is consumed.
                try (Socket c = cdn.accept("/primary", "bytes=3-")) {
                    partial(c, "3-3/4", 1);
                    c.getOutputStream().write(6);
                }
            });
            try (DashPlaybackProxy proxy = cdn.proxy()) {
                assertEquals(1, first(cdn.video(proxy), "bytes=0-"));
                proxy.armStartupResume(75_000);
                assertEquals(5, first(cdn.video(proxy), "bytes=2-"));
                proxy.disarmStartupResume();
                assertEquals(6, first(cdn.video(proxy), "bytes=3-"));
                server.get(4, TimeUnit.SECONDS);
                assertEquals(3, cdn.requests.get());
            }
        }
    }

    @Test public void invalidRangeAndFullObjectAreNeverForwardedAsContinuation() throws Exception {
        try (Fixture cdn = new Fixture()) {
            FutureTask<Void> server = cdn.serve(() -> {
                cdn.opening();
                try (Socket c = cdn.accept("/primary", "bytes=2-")) {
                    partial(c, "1-3/4", 3);
                    c.getOutputStream().write(new byte[]{2,3,4});
                }
                try (Socket c = cdn.accept("/backup", "bytes=2-")) {
                    write(c, "HTTP/1.1 200 OK\r\nContent-Length: 4\r\nConnection: close\r\n\r\n");
                    c.getOutputStream().write(new byte[]{1,2,3,4});
                }
            });
            try (DashPlaybackProxy proxy = cdn.proxy()) {
                assertEquals(1, first(cdn.video(proxy), "bytes=0-"));
                proxy.armStartupResume(75_000);
                HttpURLConnection c = request(cdn.video(proxy), "bytes=2-");
                try { assertEquals(502, c.getResponseCode()); }
                finally { c.disconnect(); }
                server.get(4, TimeUnit.SECONDS);
            }
        }
    }

    @Test public void closingDuringFirstByteWaitDoesNotStartBackup() throws Exception {
        CountDownLatch primaryArrived = new CountDownLatch(1);
        CountDownLatch release = new CountDownLatch(1);
        try (Fixture cdn = new Fixture()) {
            FutureTask<Void> server = cdn.serve(() -> {
                cdn.opening();
                try (Socket primary = cdn.accept("/primary", "bytes=2-")) {
                    primaryArrived.countDown();
                    assertTrue(release.await(5, TimeUnit.SECONDS));
                }
                cdn.listener.setSoTimeout((int) DashResumeTransport.HEDGE_MS + 500);
                try (Socket unwanted = cdn.listener.accept()) {
                    fail("A closed proxy started a new upstream backup");
                } catch (java.net.SocketTimeoutException expected) { }
            });
            try (DashPlaybackProxy proxy = cdn.proxy()) {
                assertEquals(1, first(cdn.video(proxy), "bytes=0-"));
                proxy.armStartupResume(75_000);
                FutureTask<Boolean> result = new FutureTask<>(() -> {
                    try { first(cdn.video(proxy), "bytes=2-"); return false; }
                    catch (IOException closed) { return true; }
                });
                new Thread(result, "test-resume-local-client").start();
                assertTrue(primaryArrived.await(4, TimeUnit.SECONDS));
                proxy.close();
                release.countDown();
                assertTrue(result.get(5, TimeUnit.SECONDS));
                server.get(5, TimeUnit.SECONDS);
            } finally { release.countDown(); }
        }
    }

    @Test public void audioWaitsOnNeitherVideoNorAStalledPrimary() throws Exception {
        CountDownLatch release = new CountDownLatch(1);
        try (Fixture cdn = new Fixture()) {
            FutureTask<Void> server = cdn.serve(() -> {
                try (Socket s = cdn.accept("/audio", "bytes=0-")) {
                    partial(s, "0-3/4", 4);
                    s.getOutputStream().write(new byte[]{1,2,3,4});
                }
                try (Socket primary = cdn.accept("/audio", "bytes=2-");
                     Socket backup = cdn.accept("/audio2", "bytes=2-")) {
                    partial(backup, "2-3/4", 2);
                    backup.getOutputStream().write(new byte[]{7,8});
                    assertTrue(release.await(4, TimeUnit.SECONDS));
                }
            });
            try (DashPlaybackProxy proxy = cdn.proxy()) {
                String audio = cdn.audio(proxy);
                assertEquals(1, first(audio, "bytes=0-"));
                proxy.armStartupResume(75_000);
                assertEquals(7, first(audio, "bytes=2-"));
                release.countDown();
                server.get(5, TimeUnit.SECONDS);
            } finally { release.countDown(); }
        }
    }

    @Test public void validatedAudioIsPreopenedAndAdoptedBeforeVideoArrives() throws Exception {
        exerciseHint(true);
    }

    @Test public void wrongAudioPredictionNeverLeaksBytesIntoTheRealSeek() throws Exception {
        exerciseHint(false);
    }

    private void exerciseHint(boolean exact) throws Exception {
        try (Fixture cdn = new Fixture()) {
            CountDownLatch adopted = new CountDownLatch(1);
            FutureTask<Void> server = cdn.serve(() -> {
                cdn.opening();
                cdn.audioOpening();
                // Wait for BOTH target requests before delivering the first video byte:
                // a serial implementation cannot complete this fixture.
                try (Socket a = cdn.listener.accept(); Socket b = cdn.listener.accept()) {
                    String pathA = cdn.inspect(a);
                    String pathB = cdn.inspect(b);
                    Socket video = pathA.startsWith("/primary ") ? a : b;
                    Socket warm = video == a ? b : a;
                    assertEquals("/primary bytes=2-", video == a ? pathA : pathB);
                    assertEquals("/audio bytes=92-", warm == a ? pathA : pathB);
                    partial(video, "2-3/4", 2);
                    video.getOutputStream().write(new byte[]{5,6});
                    if (exact) {
                        // The consumer already wants the audio: keep the original Call alive.
                        assertTrue(adopted.await(3, TimeUnit.SECONDS));
                        partial(warm, "92-99/100", 8);
                        warm.getOutputStream().write(new byte[]{7,8,9,10,11,12,13,14});
                    } else {
                        try (Socket real = cdn.accept("/audio", "bytes=95-")) {
                            partial(real, "95-99/100", 5);
                            real.getOutputStream().write(new byte[]{21,22,23,24,25});
                        }
                        assertEquals("discarded guess must be cancelled", -1, warm.getInputStream().read());
                    }
                }
                if (exact) {
                    // A duplicate native GET must not reuse an already consumed body.
                    try (Socket again = cdn.accept("/audio", "bytes=92-")) {
                        partial(again, "92-99/100", 8);
                        again.getOutputStream().write(new byte[]{55,56,57,58,59,60,61,62});
                    }
                }
            });
            try (DashPlaybackProxy proxy = cdn.proxy()) {
                java.util.List<String> events = new java.util.concurrent.CopyOnWriteArrayList<>();
                proxy.setResumeTrace(line -> {
                    events.add(line);
                    if (line.startsWith("event=adopt track=audio ")) adopted.countDown();
                });
                assertEquals(1, first(cdn.video(proxy), "bytes=0-"));
                assertEquals(100, read(cdn.audio(proxy), "bytes=0-").length);
                proxy.armStartupResume(75_000);
                assertEquals(5, first(cdn.video(proxy), "bytes=2-"));
                if (exact) {
                    assertArrayEquals(new byte[]{7,8,9,10,11,12,13,14}, read(cdn.audio(proxy), "bytes=92-"));
                    assertEquals(55, first(cdn.audio(proxy), "bytes=92-"));
                } else {
                    assertEquals(21, first(cdn.audio(proxy), "bytes=95-"));
                    assertEquals(1, adopted.getCount());
                }
                server.get(5, TimeUnit.SECONDS);
                assertEquals(5, cdn.requests.get());
                for (String line : events) {
                    assertFalse(line.contains("http"));
                    assertFalse(line.contains("/audio"));
                    assertFalse(line.contains("127.0.0.1"));
                    assertTrue(line.matches("event=[a-z]+ track=[a-z]+ offset=-?[0-9]+ total=-?[0-9]+ route=-?[0-9]+ code=-?[0-9]+ ms=-?[0-9]+"));
                }
            }
        }
    }

    @Test public void validCappedTailCannotWinButRemainsSerialFallback() throws Exception {
        for (boolean fullBackup : new boolean[]{true, false}) try (Fixture cdn = new Fixture()) {
            FutureTask<Void> server = cdn.serve(() -> {
                cdn.opening();
                try (Socket s = cdn.accept("/primary", "bytes=2-")) {
                    partial(s, "2-2/4", 1);
                    s.getOutputStream().write(3);
                }
                try (Socket s = cdn.accept("/backup", "bytes=2-")) {
                    if (fullBackup) {
                        partial(s, "2-3/4", 2);
                        s.getOutputStream().write(new byte[]{7,8});
                    } else {
                        write(s, "HTTP/1.1 503 Unavailable\r\nContent-Length: 0\r\nConnection: close\r\n\r\n");
                    }
                }
                if (!fullBackup) try (Socket s = cdn.accept("/primary", "bytes=2-")) {
                    partial(s, "2-2/4", 1);
                    s.getOutputStream().write(9);
                }
            });
            try (DashPlaybackProxy proxy = cdn.proxy()) {
                assertEquals(1, first(cdn.video(proxy), "bytes=0-"));
                proxy.armStartupResume(75_000);
                assertEquals(fullBackup ? 7 : 9, first(cdn.video(proxy), "bytes=2-"));
                server.get(4, TimeUnit.SECONDS);
            }
        }
    }

    @Test public void wrongETagAndUnsafeRedirectAreRejected() throws Exception {
        try (Fixture cdn = new Fixture()) {
            FutureTask<Void> server = cdn.serve(() -> {
                try (Socket c = cdn.accept("/primary", "bytes=0-")) {
                    tagged(c, "original", "0-3/4", new byte[]{1,2,3,4});
                }
                try (Socket c = cdn.accept("/primary", "bytes=2-")) {
                    write(c, "HTTP/1.1 302 Found\r\nLocation: " + cdn.base()
                            + "/not-a-candidate\r\nContent-Length: 0\r\nConnection: close\r\n\r\n");
                }
                try (Socket c = cdn.accept("/backup", "bytes=2-")) {
                    tagged(c, "another", "2-3/4", new byte[]{7,8});
                }
            });
            try (DashPlaybackProxy proxy = cdn.proxy()) {
                assertEquals(1, first(cdn.video(proxy), "bytes=0-"));
                proxy.armStartupResume(75_000);
                HttpURLConnection c = request(cdn.video(proxy), "bytes=2-");
                try { assertEquals(502, c.getResponseCode()); }
                finally { c.disconnect(); }
                server.get(4, TimeUnit.SECONDS);
            }
        }
    }

    @Test public void disarmPreservesClaimedStreamButCloseCancelsItsNetworkRead() throws Exception {
        try (Fixture cdn = new Fixture()) {
            CountDownLatch canWrite = new CountDownLatch(1);
            FutureTask<Void> server = cdn.serve(() -> {
                cdn.opening();
                try (Socket c = cdn.accept("/primary", "bytes=1-")) {
                    partial(c, "1-3/4", 3);
                    c.getOutputStream().write(5);
                    assertTrue(canWrite.await(3, TimeUnit.SECONDS));
                    c.getOutputStream().write(6);
                    assertEquals("teardown must interrupt blocked body read", -1, c.getInputStream().read());
                }
            });
            try (DashPlaybackProxy proxy = cdn.proxy()) {
                assertEquals(1, first(cdn.video(proxy), "bytes=0-"));
                proxy.armStartupResume(75_000);
                HttpURLConnection c = request(cdn.video(proxy), "bytes=1-");
                try (InputStream body = c.getInputStream()) {
                    assertEquals(5, body.read());
                    proxy.disarmStartupResume();
                    canWrite.countDown();
                    assertEquals(6, body.read());
                    proxy.close();
                    server.get(4, TimeUnit.SECONDS);
                } finally { c.disconnect(); }
            } finally { canWrite.countDown(); }
        }
    }

    @Test public void mp4AndOutOfScopePositionsDoNotArm() throws Exception {
        for (long target : new long[]{-1, 0, 59_999, 110_000, 125_000, 75_000}) try (Fixture cdn = new Fixture()) {
            boolean mp4 = target == 75_000;
            try (DashPlaybackProxy proxy = mp4
                    ? new DashPlaybackProxy(cdn.base() + "/primary", null, 120_000) : cdn.proxy()) {
                AtomicInteger armed = new AtomicInteger();
                proxy.setResumeTrace(s -> { if (s.startsWith("event=arm ")) armed.incrementAndGet(); });
                proxy.armStartupResume(target);
                proxy.disarmStartupResume();
                assertEquals(0, armed.get());
            }
        }
    }

    @Test public void movFooterAndHeaderProbesDoNotConsumeStartupRange() throws Exception {
        try (Fixture cdn = new Fixture()) {
            FutureTask<Void> server = cdn.serve(() -> {
                for (int offset : new int[]{0, 8188, 1780, 6144}) {
                    try (Socket s = cdn.accept("/primary", "bytes=" + offset + "-")) {
                        int length = offset == 6144 ? 2048 : 4;
                        partial(s, offset + "-" + (offset + length - 1) + "/8192", length);
                        s.getOutputStream().write(new byte[length]);
                    }
                }
            });
            try (DashPlaybackProxy proxy = cdn.proxy()) {
                AtomicInteger ranges = new AtomicInteger();
                proxy.setResumeTrace(s -> {
                    if (s.startsWith("event=range track=video ")) ranges.incrementAndGet();
                });
                assertEquals(0, first(cdn.video(proxy), "bytes=0-"));
                proxy.armStartupResume(75_000);
                assertEquals(0, first(cdn.video(proxy), "bytes=8188-"));
                assertEquals(0, first(cdn.video(proxy), "bytes=1780-"));
                assertEquals(0, ranges.get());
                assertEquals(2048, read(cdn.video(proxy), "bytes=6144-").length);
                server.get(4, TimeUnit.SECONDS);
                assertEquals(1, ranges.get());
            }
        }
    }

    @Test public void speculativeFailureCannotExhaustTheOnlyAudioRoute() throws Exception {
        try (Fixture cdn = new Fixture()) {
            CountDownLatch rejected = new CountDownLatch(1);
            FutureTask<Void> server = cdn.serve(() -> {
                cdn.opening();
                cdn.audioOpening();
                try (Socket a = cdn.listener.accept(); Socket b = cdn.listener.accept()) {
                    String pathA = cdn.inspect(a), pathB = cdn.inspect(b);
                    Socket video = pathA.startsWith("/primary ") ? a : b;
                    Socket warm = video == a ? b : a;
                    assertEquals("/primary bytes=2-", video == a ? pathA : pathB);
                    assertEquals("/audio bytes=92-", warm == a ? pathA : pathB);
                    write(warm, "HTTP/1.1 503 Unavailable\r\nContent-Length: 0\r\nConnection: close\r\n\r\n");
                    assertTrue(rejected.await(2, TimeUnit.SECONDS));
                    partial(video, "2-3/4", 2);
                    video.getOutputStream().write(new byte[]{5,6});
                }
                try (Socket real = cdn.accept("/audio", "bytes=92-")) {
                    partial(real, "92-99/100", 8);
                    real.getOutputStream().write(new byte[]{7,8,9,10,11,12,13,14});
                }
            });
            try (DashPlaybackProxy proxy = new DashPlaybackProxy(cdn.base() + "/primary", cdn.base() + "/audio", 120000)) {
                proxy.setResumeTrace(s -> {
                    if (s.startsWith("event=reject track=audio ")) rejected.countDown();
                });
                assertEquals(1, first(cdn.video(proxy), "bytes=0-"));
                assertEquals(100, read(cdn.audio(proxy), "bytes=0-").length);
                proxy.armStartupResume(75_000);
                assertEquals(5, first(cdn.video(proxy), "bytes=2-"));
                assertEquals(7, first(cdn.audio(proxy), "bytes=92-"));
                server.get(4, TimeUnit.SECONDS);
                assertEquals(5, cdn.requests.get());
            }
        }
    }

    @Test public void ambiguousResponseAndConflictingStrongTagYieldToUntouchedCandidate() throws Exception {
        try (Fixture cdn = new Fixture()) {
            FutureTask<Void> server = cdn.serve(() -> {
                try (Socket c = cdn.accept("/primary", "bytes=0-")) {
                    tagged(c, "original", "0-3/4", new byte[]{1,2,3,4});
                }
                try (Socket c = cdn.accept("/primary", "bytes=2-")) {
                    write(c, "HTTP/1.1 206 Partial Content\r\nContent-Range: bytes 1-3/4\r\n"
                            + "Content-Range: bytes 2-3/4\r\nContent-Length: 2\r\nConnection: close\r\n\r\n");
                    c.getOutputStream().write(new byte[]{13,14});
                }
                try (Socket c = cdn.accept("/backup", "bytes=2-")) {
                    tagged(c, "another", "2-3/4", new byte[]{7,8});
                }
                try (Socket c = cdn.accept("/third", "bytes=2-")) {
                    tagged(c, "original", "2-3/4", new byte[]{10,11});
                }
            });
            try (DashPlaybackProxy proxy = new DashPlaybackProxy(cdn.base() + "/primary", cdn.base() + "/audio",
                    120000, java.util.Arrays.asList(cdn.base() + "/backup", cdn.base() + "/third"), null)) {
                assertEquals(1, first(cdn.video(proxy), "bytes=0-"));
                proxy.armStartupResume(75_000);
                assertEquals(10, first(cdn.video(proxy), "bytes=2-"));
                server.get(4, TimeUnit.SECONDS);
                assertEquals(4, cdn.requests.get());
            }
        }
    }

    private static void tagged(Socket s, String tag, String range, byte[] bytes) throws IOException {
        write(s, "HTTP/1.1 206 Partial Content\r\nETag: \"" + tag + "\"\r\nContent-Range: bytes " + range
                + "\r\nContent-Length: " + bytes.length + "\r\nConnection: close\r\n\r\n");
        s.getOutputStream().write(bytes);
    }

    private static byte[] read(String url, String range) throws IOException {
        HttpURLConnection c = request(url, range);
        try (InputStream stream = c.getInputStream()) {
            java.io.ByteArrayOutputStream result = new java.io.ByteArrayOutputStream();
            int b;
            while ((b = stream.read()) != -1) result.write(b);
            return result.toByteArray();
        } finally { c.disconnect(); }
    }

    private static class Fixture implements AutoCloseable {
        final ServerSocket listener;
        final AtomicInteger requests = new AtomicInteger();
        Fixture() throws IOException {
            listener = new ServerSocket(0, 8, InetAddress.getByName("127.0.0.1"));
            listener.setSoTimeout(5000);
        }
        FutureTask<Void> serve(Scenario scenario) {
            FutureTask<Void> task = new FutureTask<>(() -> { scenario.run(); return null; });
            Thread t = new Thread(task, "dash-resume-fixture");
            t.setDaemon(true);
            t.start();
            return task;
        }
        String base() { return "http://127.0.0.1:" + listener.getLocalPort(); }
        DashPlaybackProxy proxy() throws IOException {
            return new DashPlaybackProxy(base() + "/primary", base() + "/audio", 120000,
                    Collections.singletonList(base() + "/backup"), Collections.singletonList(base() + "/audio2"));
        }
        String audio(DashPlaybackProxy proxy) { return proxy.url().replace("manifest.mpd", "audio.m4a"); }
        void audioOpening() throws IOException {
            try (Socket c = accept("/audio", "bytes=0-")) {
                // A tiny AAC-like fMP4 fixture, two 60 s entries, non-zero origin.
                java.nio.ByteBuffer file = java.nio.ByteBuffer.allocate(100);
                file.putInt(16).putInt(0x66747970).putLong(0);
                file.putInt(16).putInt(0x6d6f6f76).putLong(0);
                file.putInt(56).putInt(0x73696478).putInt(0).putInt(1).putInt(1000)
                        .putInt(250).putInt(0).putInt(2);
                file.putInt(4).putInt(60_000).putInt(0);
                file.putInt(8).putInt(60_000).putInt(0);
                partial(c, "0-99/100", 100);
                c.getOutputStream().write(file.array());
            }
        }
        String inspect(Socket s) throws IOException {
            requests.incrementAndGet();
            s.setSoTimeout(5000);
            BufferedReader reader = new BufferedReader(new InputStreamReader(s.getInputStream(), StandardCharsets.US_ASCII));
            String path = reader.readLine().split(" ")[1];
            String range = null;
            for (String line; (line = reader.readLine()) != null && !line.isEmpty();) {
                if (line.startsWith("Range: ")) range = line.substring(7);
                assertFalse(line.toLowerCase(java.util.Locale.ROOT).startsWith("cookie:"));
            }
            return path + " " + range;
        }
        String video(DashPlaybackProxy proxy) { return proxy.url().replace("manifest.mpd", "video.mp4"); }
        Socket accept(String path, String range) throws IOException {
            Socket s = listener.accept();
            boolean accepted = false;
            try {
                assertEquals(path + " " + range, inspect(s));
                accepted = true;
                return s;
            } finally { if (!accepted) s.close(); }
        }
        void opening() throws IOException {
            try (Socket c = accept("/primary", "bytes=0-")) {
                partial(c, "0-3/4", 4);
                c.getOutputStream().write(new byte[]{1,2,3,4});
            }
        }
        @Override public void close() throws IOException { listener.close(); }
    }
    private interface Scenario { void run() throws Exception; }
    private static void partial(Socket s, String bytes, int length) throws IOException {
        write(s, "HTTP/1.1 206 Partial Content\r\nContent-Range: bytes " + bytes
                + "\r\nContent-Length: " + length + "\r\nConnection: close\r\n\r\n");
    }
    private static void write(Socket s, String value) throws IOException {
        OutputStream out = s.getOutputStream();
        out.write(value.getBytes(StandardCharsets.US_ASCII));
        out.flush();
    }
    private static HttpURLConnection request(String url, String range) throws IOException {
        HttpURLConnection c = (HttpURLConnection) new URL(url).openConnection();
        c.setConnectTimeout(4000);
        c.setReadTimeout(6000);
        c.setRequestProperty("Range", range);
        return c;
    }
    private static int first(String url, String range) throws IOException {
        HttpURLConnection c = request(url, range);
        try (InputStream body = c.getInputStream()) { return body.read(); }
        finally { c.disconnect(); }
    }
}
