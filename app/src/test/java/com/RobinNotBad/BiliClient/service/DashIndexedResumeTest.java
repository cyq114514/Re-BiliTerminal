package com.RobinNotBad.BiliClient.service;

import org.junit.Test;
import com.RobinNotBad.BiliClient.util.PlaybackStartupDiagnostics;
import com.RobinNotBad.BiliClient.util.PlaybackStartupDiagnostics.Track;

import java.io.BufferedReader;
import java.io.IOException;
import java.io.InputStreamReader;
import java.net.InetAddress;
import java.net.ServerSocket;
import java.net.Socket;
import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.util.Arrays;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;

import okhttp3.HttpUrl;
import okhttp3.OkHttpClient;

import static org.junit.Assert.*;

public class DashIndexedResumeTest {
    @Test public void loadsBothIndexesConcurrentlyAndReusesOnlyExactMatchingWarmRanges() throws Exception {
        try (Fixture cdn = new Fixture(false);
             DashIndexedResume resume = cdn.create()) {
            awaitIndexes(resume);
            String xml = resume.manifest("http://127.0.0.1/example/");
            assertNotNull(xml);
            assertTrue(xml.contains("<SegmentURL mediaRange='188-387'/>"));
            assertTrue(resume.usingIndex());
            cdn.finished.get(3, TimeUnit.SECONDS);
            byte[] video = awaitClaim(resume, Track.VIDEO);
            assertNotNull(video);
            assertEquals(200, video.length);
            assertNull(resume.claim(Track.VIDEO,
                    "bytes=189-387"));
            assertNull(resume.claim(Track.VIDEO,
                    "bytes=188-387"));
        }
    }

    @Test public void invalidIndexResponseFallsBackWithoutPublishingOneTrack() throws Exception {
        try (Fixture cdn = new Fixture(true);
             DashIndexedResume resume = cdn.create()) {
            awaitIndexes(resume);
            assertNull(resume.manifest("http://127.0.0.1/example/"));
            assertFalse(resume.usingIndex());
            assertNull(resume.manifest("http://127.0.0.1/example/"));
            cdn.finished.get(3, TimeUnit.SECONDS);
        }
    }

    @Test public void coldManifestNeverWaitsAndExactCompletedIndexesCanBeReused() throws Exception {
        try (Fixture cdn = new Fixture(false, true); DashIndexedResume cold = cdn.create()) {
            assertTrue(cdn.initial.await(2, TimeUnit.SECONDS));
            assertNull(cold.manifest("http://127.0.0.1/example/"));
            assertFalse(cold.usingIndex());
            cdn.releaseIndex.countDown();
            awaitIndexes(cold);
            assertFalse(cold.usingIndex());
            try (DashIndexedResume repeat = cdn.create()) {
                assertTrue("warm repeat never issues either index request", repeat.indexesReady());
                assertNotNull(repeat.manifest("http://127.0.0.1/example/"));
                cdn.finished.get(3, TimeUnit.SECONDS);
            }
        }
    }

    @Test public void earlyLookupAdoptsOnlyTheExactTrackPairAndReplaysDiagnosticResult() throws Exception {
        try (Fixture cdn = new Fixture(false, true)) {
            HttpUrl v = cdn.url("v"), a = cdn.url("a");
            DashIndexedResume.prime(new OkHttpClient(), v, a, 150000, 142000, "0-31", "32-87", "0-31", "32-87", false);
            assertTrue(cdn.initial.await(2, TimeUnit.SECONDS));
            assertNull(DashIndexedResume.adopt(DashIndexedResume.identity(v, a, 150000, 143000,
                    "0-31", "32-87", "0-31", "32-87", false), null));
            cdn.releaseIndex.countDown();
            PlaybackStartupDiagnostics d = new PlaybackStartupDiagnostics(() -> 0, true, 80, 80, 30280, 7, true, 28);
            try (DashIndexedResume plan = DashIndexedResume.adopt(DashIndexedResume.identity(v, a, 150000, 142000,
                    "0-31", "32-87", "0-31", "32-87", false), d)) {
                assertNotNull(plan);
                awaitIndexes(plan);
                assertNotNull(plan.manifest("http://127.0.0.1/example/"));
                assertTrue(d.snapshot().contains("DASH_INDEX_PROBE value=1"));
                assertTrue(d.snapshot().contains("track=AUDIO phase=INDEX result=VALID"));
                cdn.finished.get(3, TimeUnit.SECONDS);
            }
        }
    }

    private static void awaitIndexes(DashIndexedResume r) throws InterruptedException {
        long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(2);
        while (!r.indexesReady() && System.nanoTime() < deadline) Thread.sleep(2);
        assertTrue(r.indexesReady());
    }

    static byte[] awaitClaim(DashIndexedResume r,
                             Track track)
            throws InterruptedException {
        // The production read is non-blocking; give the fixture worker an explicit ready barrier.
        long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(2);
        while (!r.warmReady(track) && System.nanoTime() < deadline) Thread.sleep(2);
        return r.claim(track, "bytes=188-387");
    }

    private static final class Fixture implements AutoCloseable {
        private final ServerSocket server = new ServerSocket(0, 8, InetAddress.getByName("127.0.0.1"));
        private final ExecutorService threads = Executors.newFixedThreadPool(5);
        private final CountDownLatch initial = new CountDownLatch(2);
        private final CountDownLatch releaseIndex;
        private final CountDownLatch warm = new CountDownLatch(2);
        private final Future<Void> finished;
        private final boolean badAudio;

        Fixture(boolean badAudio) throws IOException {
            this(badAudio, false);
        }

        Fixture(boolean badAudio, boolean holdIndex) throws IOException {
            releaseIndex = new CountDownLatch(holdIndex ? 1 : 0);
            this.badAudio = badAudio;
            server.setSoTimeout(2000);
            finished = threads.submit(() -> {
                int count = badAudio ? 2 : 4;
                java.util.List<Future<Void>> handlers = new java.util.ArrayList<>();
                for (int i = 0; i < count; i++) {
                    Socket socket = server.accept();
                    handlers.add(threads.submit(() -> { handle(socket); return null; }));
                }
                for (Future<Void> handler : handlers) handler.get(3, TimeUnit.SECONDS);
                return null;
            });
        }

        HttpUrl url(String track) {
            return HttpUrl.parse("http://127.0.0.1:" + server.getLocalPort() + "/" + track);
        }

        DashIndexedResume create() {
            return new DashIndexedResume(new OkHttpClient(), url("v"), url("a"), 150000, 142000,
                    null, "0-31", "32-87", "0-31", "32-87");
        }

        private void handle(Socket socket) throws Exception {
            try (Socket peer = socket) {
                BufferedReader in = new BufferedReader(new InputStreamReader(
                        peer.getInputStream(), StandardCharsets.US_ASCII));
                String path = in.readLine().split(" ")[1];
                String range = null;
                for (String line; (line = in.readLine()) != null && !line.isEmpty(); )
                    if (line.startsWith("Range: ")) range = line.substring(7);
                boolean index = "bytes=32-87".equals(range);
                if (index) {
                    initial.countDown();
                    assertTrue("the second index request arrived before the first completes",
                            initial.await(2, TimeUnit.SECONDS));
                    assertTrue(releaseIndex.await(2, TimeUnit.SECONDS));
                } else {
                    assertEquals("bytes=188-387", range);
                    warm.countDown();
                    assertTrue("both warm requests start in parallel", warm.await(2, TimeUnit.SECONDS));
                }
                byte[] file = media();
                int from = index ? 32 : 188;
                int to = index ? 87 : file.length - 1;
                boolean invalid = index && badAudio && "/a".equals(path);
                String headers = "HTTP/1.1 206 Partial Content\r\nConnection: close\r\nContent-Length: "
                        + (to - from + 1) + "\r\nContent-Range: bytes " + from + "-" + to
                        + "/" + (invalid ? to : file.length) + "\r\n\r\n";
                peer.getOutputStream().write(headers.getBytes(StandardCharsets.US_ASCII));
                peer.getOutputStream().write(Arrays.copyOfRange(file, from, to + 1));
            }
        }

        private static byte[] media() {
            ByteBuffer b = ByteBuffer.allocate(388);
            b.putInt(16).putInt(0x66747970).putLong(0);
            b.putInt(16).putInt(0x6d6f6f76).putLong(0);
            b.putInt(56).putInt(0x73696478).putInt(0).putInt(1).putInt(1000);
            b.putInt(0).putInt(0).putShort((short) 0).putShort((short) 2);
            b.putInt(100).putInt(100000).putInt(0x90000000);
            b.putInt(200).putInt(50000).putInt(0x90000000);
            return b.array();
        }

        @Override public void close() throws IOException {
            server.close();
            threads.shutdownNow();
        }
    }
}
