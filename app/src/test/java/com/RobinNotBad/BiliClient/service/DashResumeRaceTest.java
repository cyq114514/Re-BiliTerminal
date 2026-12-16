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
                        Thread.sleep(DashPlaybackProxy.RESUME_FIRST_BYTE_MS + 100);
                        backup.getOutputStream().write(8);
                    }
                    assertTrue(releasePrimary.await(3, TimeUnit.SECONDS));
                }
            });
            try (DashPlaybackProxy proxy = cdn.proxy()) {
                assertEquals(1, first(cdn.video(proxy), "bytes=0-"));
                proxy.armStartupResume();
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
                proxy.armStartupResume();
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
                proxy.armStartupResume();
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
                cdn.listener.setSoTimeout((int) DashPlaybackProxy.RESUME_FIRST_BYTE_MS + 500);
                try (Socket unwanted = cdn.listener.accept()) {
                    fail("A closed proxy started a new upstream backup");
                } catch (java.net.SocketTimeoutException expected) { }
            });
            try (DashPlaybackProxy proxy = cdn.proxy()) {
                assertEquals(1, first(cdn.video(proxy), "bytes=0-"));
                proxy.armStartupResume();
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
            return new DashPlaybackProxy(base() + "/primary", base() + "/audio", 60000,
                    Collections.singletonList(base() + "/backup"), null);
        }
        String video(DashPlaybackProxy proxy) { return proxy.url().replace("manifest.mpd", "video.mp4"); }
        Socket accept(String path, String range) throws IOException {
            Socket s = listener.accept();
            boolean accepted = false;
            try {
                requests.incrementAndGet();
                s.setSoTimeout(5000);
                BufferedReader reader = new BufferedReader(new InputStreamReader(s.getInputStream(), StandardCharsets.US_ASCII));
                assertEquals("GET " + path + " HTTP/1.1", reader.readLine());
                String header = null;
                for (String l; (l = reader.readLine()) != null && !l.isEmpty();) {
                    if (l.startsWith("Range: ")) header = l.substring(7);
                }
                assertEquals(range, header);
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
