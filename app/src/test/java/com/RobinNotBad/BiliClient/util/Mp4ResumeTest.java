package com.RobinNotBad.BiliClient.util;

import org.junit.After;
import org.junit.Before;
import org.junit.BeforeClass;
import org.junit.ClassRule;
import org.junit.Rule;
import org.junit.Test;
import org.junit.rules.TemporaryFolder;

import java.io.File;
import java.io.InputStream;
import java.net.Proxy;
import java.nio.file.Files;
import java.security.KeyStore;
import java.security.cert.CertificateFactory;
import java.util.StringJoiner;
import java.util.List;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.FutureTask;
import java.util.concurrent.TimeUnit;

import javax.net.ssl.KeyManagerFactory;
import javax.net.ssl.SSLContext;
import javax.net.ssl.TrustManagerFactory;
import javax.net.ssl.X509TrustManager;

import okhttp3.HttpUrl;
import okhttp3.OkHttpClient;
import okhttp3.Request;

import static com.RobinNotBad.BiliClient.util.CompletedDownload.Result.*;
import static java.nio.charset.StandardCharsets.UTF_8;
import static org.junit.Assert.*;

public class Mp4ResumeTest {
    @ClassRule public static TemporaryFolder tls = new TemporaryFolder();
    @Rule public TemporaryFolder tmp = new TemporaryFolder();
    private static OkHttpClient client;
    private static SSLContext context;
    private List<String> requests;
    private DownloadLoopback server;
    private File cache, target;
    private HttpUrl url;
    private static final String TAG = "\"v1\"";

    @BeforeClass public static void localCertificate() throws Exception {
        File store = new File(tls.getRoot(), "test.p12");
        String password = java.util.UUID.randomUUID().toString();
        Process keytool = new ProcessBuilder(new File(System.getProperty("java.home"), "bin/keytool").getPath(),
                "-genkeypair", "-alias", "loopback", "-keyalg", "RSA", "-storetype", "PKCS12",
                "-keystore", store.getPath(), "-storepass", password, "-dname", "CN=localhost",
                "-ext", "SAN=ip:127.0.0.1", "-validity", "2").inheritIO().start();
        assertEquals(0, keytool.waitFor());
        KeyStore keys = KeyStore.getInstance("PKCS12");
        try (InputStream in = Files.newInputStream(store.toPath())) {
            keys.load(in, password.toCharArray());
        }
        Files.write(new File(tls.getRoot(), "loopback.cer").toPath(), keys.getCertificate("loopback").getEncoded());
        KeyManagerFactory km = KeyManagerFactory.getInstance(KeyManagerFactory.getDefaultAlgorithm());
        km.init(keys, password.toCharArray());
        configure(keys, km.getKeyManagers());
    }

    private static void configure(KeyStore keys, javax.net.ssl.KeyManager[] managers) throws Exception {
        TrustManagerFactory tm = TrustManagerFactory.getInstance(TrustManagerFactory.getDefaultAlgorithm());
        tm.init(keys);
        context = SSLContext.getInstance("TLS");
        context.init(managers, tm.getTrustManagers(), null);
        client = new OkHttpClient.Builder().proxy(Proxy.NO_PROXY).retryOnConnectionFailure(false)
                .sslSocketFactory(context.getSocketFactory(), (X509TrustManager) tm.getTrustManagers()[0]).build();
    }

    @Before public void start() throws Exception {
        cache = tmp.newFolder("private");
        target = tmp.newFile("video.mp4");
        Files.write(target.toPath(), "old".getBytes(UTF_8));
        server = new DownloadLoopback(context.getServerSocketFactory().createServerSocket());
        requests = server.requests;
        url = HttpUrl.parse("https://127.0.0.1:" + server.port() + "/one.mp4?sig=secret");
    }

    @After public void stop() throws Exception {
        if (server != null) server.close();
    }

    private void send(int status, String tag, String range, int length, String bytes) {
        String headers = "HTTP/1.1 " + status + " Test\r\nContent-Type: video/mp4\r\nConnection: close\r\n";
        if (tag != null) headers += "ETag: " + tag + "\r\n";
        if (range != null) headers += "Content-Range: " + range + "\r\n";
        if (length == 0) {
            server.reply(headers + "Transfer-Encoding: chunked\r\n\r\n" + Integer.toHexString(bytes.length())
                    + "\r\n" + bytes + "\r\n0\r\n\r\n");
        } else {
            server.reply(headers + "Content-Length: " + length + "\r\n\r\n" + bytes);
        }
    }

    private CompletedDownload.Result run(Mp4Resume task, int qn, CompletedDownload.Progress progress) {
        return run(task, qn, 6, true, false, target, progress);
    }

    private CompletedDownload.Result run(Mp4Resume task, int qn, long total, boolean primary, boolean reconnect,
                                         File output, CompletedDownload.Progress progress) {
        try (NetworkCallScope.Binding ignored = task.bind()) {
            return task.download(url, 1, 2, qn, total, primary, headers -> {
                Request.Builder request = new Request.Builder().url(url);
                for (int i = 0; i < headers.size(); i += 2) request.header(headers.get(i), headers.get(i + 1));
                return NetworkCallScope.scopedCall(client, request.build()).execute();
            }, output, progress, reconnect);
        }
    }

    private Mp4Resume restart() {
        return new Mp4Resume(cache, 3, () -> true);
    }

    private void interrupt() throws Exception {
        send(200, TAG, null, 6, "abc");
        assertEquals(RESPONSE_ERROR, run(restart(), 80, null));
        assertEquals("old", new String(Files.readAllBytes(target.toPath()), UTF_8));
        assertEquals(1, cache.list().length);
        String raw = new String(Files.readAllBytes(cache.listFiles()[0].toPath()), UTF_8);
        assertFalse(raw.contains("secret"));
        assertFalse(raw.contains("one.mp4"));
        assertTrue(raw.endsWith("abc"));
    }

    /** 子 JVM 只拿到临时回环证书的公钥。返回后任何内存中的下载状态都不再存在。 */
    public static void main(String[] args) throws Exception {
        KeyStore trust = KeyStore.getInstance("PKCS12");
        trust.load(null, null);
        try (InputStream in = Files.newInputStream(new File(args[0]).toPath())) {
            trust.setCertificateEntry("loopback", CertificateFactory.getInstance("X.509").generateCertificate(in));
        }
        configure(trust, null);
        Mp4ResumeTest child = new Mp4ResumeTest();
        child.url = HttpUrl.parse(args[1]);
        assertEquals("127.0.0.1", child.url.host());
        child.cache = new File(args[2]);
        child.target = new File(args[3]);
        assertEquals(RESPONSE_ERROR, child.run(child.restart(), 80, null));
    }

    @Test public void restartWithFreshSignatureUsesExactOffsetAndStrongValidator() throws Exception {
        send(200, TAG, null, 6, "abc");
        StringJoiner path = new StringJoiner(File.pathSeparator);
        for (Class<?> c : new Class<?>[]{getClass(), Mp4Resume.class, OkHttpClient.class, okio.Buffer.class,
                Test.class, org.hamcrest.Matcher.class}) {
            path.add(new File(c.getProtectionDomain().getCodeSource().getLocation().toURI()).getPath());
        }
        Process child = new ProcessBuilder(new File(System.getProperty("java.home"), "bin/java").getPath(),
                "-cp", path.toString(), getClass().getName(), new File(tls.getRoot(), "loopback.cer").getPath(),
                url.toString(), cache.getPath(), target.getPath()).inheritIO().start();
        assertTrue(child.waitFor(30, java.util.concurrent.TimeUnit.SECONDS));
        assertEquals(0, child.exitValue());
        assertEquals("old", new String(Files.readAllBytes(target.toPath()), UTF_8));
        url = url.newBuilder().query("sig=fresh").build();
        send(206, TAG, "bytes 3-5/6", 3, "def");
        assertEquals(OK, run(restart(), 80, null));
        assertEquals("bytes=3-/\"v1\"", requests.get(1));
        assertEquals("abcdef", new String(Files.readAllBytes(target.toPath()), UTF_8));
        assertEquals(0, cache.list().length);
    }

    @Test public void invalidPartialOrRangeUnsupportedAlwaysRestartsCleanly() throws Exception {
        for (int i = 0; i < 8; i++) {
            Files.write(target.toPath(), "old".getBytes(UTF_8));
            interrupt();
            switch (i) {
                case 0: send(200, TAG, null, 6, "IGNORE"); break;
                case 1: send(416, TAG, "bytes */6", 1, "x"); break;
                case 2: send(206, TAG, "bytes 2-4/6", 3, "bad"); break;
                case 3: send(206, TAG, "bytes 3-5/7", 3, "bad"); break;
                case 4: send(206, TAG, "bytes 3-5/6", 2, "no"); break;
                case 5: send(206, "W/" + TAG, "bytes 3-5/6", 3, "bad"); break;
                case 6: send(206, "\"v2\"", "bytes 3-5/6", 3, "bad"); break;
                default: send(206, null, "bytes 3-5/6", 3, "bad");
            }
            send(200, TAG, null, 6, "newest");
            assertEquals(OK, run(restart(), 80, null));
            assertEquals("newest", new String(Files.readAllBytes(target.toPath()), UTF_8));
            assertEquals("null/null", requests.get(requests.size() - 1));
        }
    }

    @Test public void otherPathOrQualityNeverReceivesRange() throws Exception {
        interrupt();
        url = url.newBuilder().encodedPath("/two.mp4").build();
        send(200, TAG, null, 6, "xyz");
        assertEquals(RESPONSE_ERROR, run(restart(), 80, null));
        send(200, TAG, null, 6, "newest");
        assertEquals(OK, run(restart(), 64, null));
        assertEquals(List.of("null/null", "null/null", "null/null"), requests);
    }

    @Test public void cancelIsTaskScopedAndKeepsOldMedia() throws Exception {
        interrupt();
        Mp4Resume task = restart();
        task.cancel(4);
        send(206, TAG, "bytes 3-5/6", 3, "def");
        assertEquals(CANCELED, run(task, 80, (done, total) -> task.cancel(3)));
        assertEquals("old", new String(Files.readAllBytes(target.toPath()), UTF_8));
        assertEquals(0, cache.list().length);
        assertEquals(CANCELED, run(task, 80, null));
        assertEquals(2, requests.size());
    }

    @Test public void chunkedOnlyWorksAsVerifiedFullDownload() throws Exception {
        interrupt();
        send(206, TAG, "bytes 3-5/6", 0, "def");
        send(200, TAG, null, 0, "short");
        assertEquals(RESPONSE_ERROR, run(restart(), 80, null));
        assertEquals("old", new String(Files.readAllBytes(target.toPath()), UTF_8));
        assertEquals(1, cache.list().length); // failed whole replacement must preserve old prefix
        send(416, TAG, "bytes */6", 1, "x");
        send(200, TAG, null, 0, "whole!");
        assertEquals(OK, run(restart(), 80, null));
        assertEquals("whole!", new String(Files.readAllBytes(target.toPath()), UTF_8));
        assertEquals("null/null", requests.get(4));
    }

    @Test public void weakOrAbsentTagCannotSeedResume() throws Exception {
        for (String tag : new String[]{"W/" + TAG, null}) {
            send(200, tag, null, 6, "abc");
            assertEquals(RESPONSE_ERROR, run(restart(), 80, null));
            assertEquals(0, cache.list().length);
            assertEquals("old", new String(Files.readAllBytes(target.toPath()), UTF_8));
        }
    }

    @Test public void cancelWhileWaitingForHeadersAbortsCallAndCannotReplay() throws Exception {
        interrupt();
        server.stallAfter("");
        Mp4Resume task = restart();
        FutureTask<CompletedDownload.Result> blocked = new FutureTask<>(() -> run(task, 80, null));
        new Thread(blocked).start();
        assertTrue(server.stalled.await(5, TimeUnit.SECONDS));
        task.cancel(4);
        assertFalse(blocked.isDone());
        task.cancel(3);
        assertEquals(CANCELED, blocked.get(2, TimeUnit.SECONDS));
        assertEquals(CANCELED, run(task, 80, null));
        assertEquals(2, requests.size());
        assertEquals(0, cache.list().length);
        assertEquals("old", new String(Files.readAllBytes(target.toPath()), UTF_8));
        server.release.countDown();
        send(200, TAG, null, 6, "second");
        assertEquals(OK, run(new Mp4Resume(cache, 4, () -> true), 80, null));
    }

    private void cancelBody(boolean delete) throws Exception {
        server.stallAfter("HTTP/1.1 200 OK\r\nContent-Type: video/mp4\r\nContent-Length: 6\r\n"
                + "ETag: " + TAG + "\r\nConnection: close\r\n\r\nabc");
        Mp4Resume task = restart();
        CountDownLatch prefix = new CountDownLatch(1);
        FutureTask<CompletedDownload.Result> blocked = new FutureTask<>(
                () -> run(task, 80, (done, total) -> prefix.countDown()));
        new Thread(blocked).start();
        assertTrue(prefix.await(5, TimeUnit.SECONDS));
        if (delete) task.cancel(3);
        else task.stop();
        assertEquals(CANCELED, blocked.get(2, TimeUnit.SECONDS));
        assertEquals(CANCELED, run(task, 80, null));
        assertEquals("old", new String(Files.readAllBytes(target.toPath()), UTF_8));
        assertEquals(delete ? 0 : 1, cache.list().length);
        server.release.countDown();
        if (delete) send(200, TAG, null, 6, "newest");
        else send(206, TAG, "bytes 3-5/6", 3, "def");
        assertEquals(OK, run(restart(), 80, null));
        assertEquals(delete ? "null/null" : "bytes=3-/\"v1\"", requests.get(1));
        assertEquals(delete ? "newest" : "abcdef", new String(Files.readAllBytes(target.toPath()), UTF_8));
    }

    @Test public void stalledBodyStopsPromptlyAndPreservesPrefixForRestart() throws Exception {
        cancelBody(false);
    }

    @Test public void deletingStalledBodyClearsOnlyTheCurrentPrefix() throws Exception {
        cancelBody(true);
    }

    @Test public void cancellationWakesRetryAndRestoresPreviousScope() throws Exception {
        Mp4Resume task = restart();
        NetworkCallScope outer = new NetworkCallScope();
        CountDownLatch waiting = new CountDownLatch(1);
        FutureTask<Boolean> wait = new FutureTask<>(() -> {
            try (NetworkCallScope.Binding previous = outer.bind()) {
                try (NetworkCallScope.Binding ignored = task.bind()) {
                    waiting.countDown();
                    NetworkCallScope.retryDelay(30000);
                    fail("终止后不能继续下一次重试");
                } catch (java.io.IOException expected) {
                    assertFalse(NetworkCallScope.cancellingScope());
                }
                return !NetworkCallScope.scopedCall(client, new Request.Builder().url(url).build()).isCanceled();
            }
        });
        new Thread(wait).start();
        assertTrue(waiting.await(5, TimeUnit.SECONDS));
        task.cancel(3);
        assertTrue(wait.get(2, TimeUnit.SECONDS));
        try (NetworkCallScope.Binding ignored = task.bind()) {
            assertTrue(NetworkCallScope.scopedCall(client, new Request.Builder().url(url).build()).isCanceled());
        }
        outer.cancel();
        assertTrue(requests.isEmpty());
    }

    @Test public void alreadyStartedTasksDoNotEvictAnyoneAndLargeFilesDependOnSpace() throws Exception {
        interrupt();
        long mib = 1024 * 1024L;
        assertTrue(Mp4Resume.fitsCheckpointSpace(320 * mib, 192 * mib, 175 * mib, 400 * mib));
        assertFalse(Mp4Resume.fitsCheckpointSpace(320 * mib, 192 * mib, 130 * mib, 400 * mib));
        assertFalse(Mp4Resume.fitsCheckpointSpace(320 * mib, 192 * mib, 175 * mib, 320 * mib));
        assertFalse(Mp4Resume.fitsCheckpointSpace(Long.MAX_VALUE, 0, Long.MAX_VALUE, Long.MAX_VALUE));
        for (int i = 10; i < 26; i++) Files.write(new File(cache, "ugc-mp4-" + i + ".part").toPath(), new byte[20]);
        File unrelated = new File(cache, "other.part");
        Files.write(unrelated.toPath(), new byte[20]);
        send(206, TAG, "bytes 3-5/6", 3, "def");
        Mp4Resume task = restart();
        assertEquals(OK, run(task, 80, null));
        task.cancel(3);
        assertEquals(CANCELED, run(task, 80, null));
        assertEquals("abcdef", new String(Files.readAllBytes(target.toPath()), UTF_8));
        assertEquals(17, cache.list().length);
        assertTrue(unrelated.exists());
        send(200, TAG, null, 6, "abc");
        assertEquals(RESPONSE_ERROR, run(new Mp4Resume(cache, 4, () -> true), 80, null));
        assertEquals(17, cache.list().length);
    }

    @Test public void interruptedLongDownloadContinuesThroughCappedExtents() throws Exception {
        // Simulate the start of a real-size (> 256 MiB) video without allocating its media.
        long total = 320L * 1024 * 1024;
        if (!Mp4Resume.fitsCheckpointSpace(total, 0, cache.getUsableSpace(), target.getParentFile().getUsableSpace()))
            total = 320; // small workers still exercise body and range transitions
        server.reply("HTTP/1.1 200 Test\r\nContent-Type: video/mp4\r\nETag: " + TAG
                + "\r\nContent-Length: " + total + "\r\nConnection: close\r\n\r\nabc");
        send(206, TAG, "bytes 3-4/" + total, 2, "de");
        send(206, TAG, "bytes 5-5/" + total, 1, "f");
        send(503, null, null, 3, "err");
        assertEquals(RESPONSE_ERROR, run(restart(), 80, total, true, true, target, null));
        assertEquals(java.util.Arrays.asList("null/null", "bytes=3-/\"v1\"", "bytes=5-/\"v1\"", "bytes=6-/\"v1\""), requests);
        String raw = new String(Files.readAllBytes(cache.listFiles()[0].toPath()), UTF_8);
        assertTrue(raw.endsWith("abcdef"));
        assertEquals("old", new String(Files.readAllBytes(target.toPath()), UTF_8));
    }

    @Test public void progressiveResumeRecoversOneInterruptedBodyAtItsNewOffset() throws Exception {
        interrupt();
        send(206, TAG, "bytes 3-5/6", 3, "d");
        send(206, TAG, "bytes 4-5/6", 2, "ef");
        assertEquals(OK, run(restart(), 80, 6, true, true, target, null));
        assertEquals(java.util.Arrays.asList("null/null", "bytes=3-/\"v1\"", "bytes=4-/\"v1\""), requests);
        assertEquals("abcdef", new String(Files.readAllBytes(target.toPath()), UTF_8));
    }

    @Test public void fallbackNeverErasesValidPrefixEvenWhenAnotherCandidateFails() throws Exception {
        interrupt();
        send(206, TAG, "bytes 2-4/6", 3, "bad");
        send(200, "\"v2\"", null, 6, "xy");
        assertEquals(RESPONSE_ERROR, run(restart(), 80, null));
        send(200, TAG, null, 6, "a");
        assertEquals(RESPONSE_ERROR, run(restart(), 80, 6, false, false, target, null));
        assertTrue(new String(Files.readAllBytes(cache.listFiles()[0].toPath()), UTF_8).endsWith("abc"));
        assertEquals("old", new String(Files.readAllBytes(target.toPath()), UTF_8));
        send(206, TAG, "bytes 3-5/6", 3, "def");
        assertEquals(OK, run(restart(), 80, null));
        assertEquals(java.util.Arrays.asList("null/null", "bytes=3-/\"v1\"", "null/null",
                "null/null", "bytes=3-/\"v1\""), requests);
    }

    @Test public void lostRangeConnectionKeepsTheCheckpointInsteadOfRestartingAtZero() throws Exception {
        interrupt();
        server.reply(""); // disconnect before headers
        assertEquals(RESPONSE_ERROR, run(restart(), 80, null));
        assertTrue(new String(Files.readAllBytes(cache.listFiles()[0].toPath()), UTF_8).endsWith("abc"));
        assertEquals(java.util.Arrays.asList("null/null", "bytes=3-/\"v1\""), requests);
        send(206, TAG, "bytes 3-5/6", 3, "def");
        assertEquals(OK, run(restart(), 80, null));
    }

    @Test public void finalCopyPeaksAtTwoMediaCopiesAndRemovesBothStagingNames() throws Exception {
        int size = 2 * 1024 * 1024;
        char[] payload = new char[size];
        java.util.Arrays.fill(payload, 'x');
        send(200, TAG, null, size, new String(payload));
        java.util.concurrent.atomic.AtomicLong peak = new java.util.concurrent.atomic.AtomicLong();
        Mp4Resume task = new Mp4Resume(cache, 3, () -> {
            long bytes = 0;
            File[] privateFiles = cache.listFiles();
            File[] outputFiles = target.getParentFile().listFiles((dir, name) -> name.startsWith(".download-"));
            if (privateFiles != null) for (File file : privateFiles) bytes += file.length();
            if (outputFiles != null) for (File file : outputFiles) bytes += file.length();
            if (bytes > peak.get()) peak.set(bytes);
            return true;
        });
        assertEquals(OK, run(task, 80, size, true, true, target, null));
        assertEquals(2L * size + 32 + 2 + TAG.length(), peak.get());
        assertEquals(size, target.length());
        assertEquals(0, cache.list().length);
        assertEquals(0, target.getParentFile().list((dir, name) -> name.startsWith(".download-")).length);
    }

    @Test public void completeZeroBased206CanPublishWithoutAnythingMissing() throws Exception {
        send(206, null, "bytes 0-4/6", 5, "wrong");
        assertEquals(RESPONSE_ERROR, run(restart(), 80, null));
        assertEquals("old", new String(Files.readAllBytes(target.toPath()), UTF_8));
        send(206, null, "bytes 0-5/6", 6, "abcdef");
        assertEquals(OK, run(restart(), 80, null));
        assertEquals("abcdef", new String(Files.readAllBytes(target.toPath()), UTF_8));
    }

    @Test public void completedVerifiedCheckpointCanRetryOnlyPublishing() throws Exception {
        File blockedOutput = tmp.newFolder("not-file");
        File keep = new File(blockedOutput, "other");
        Files.write(keep.toPath(), "keep".getBytes(UTF_8));
        send(200, TAG, null, 6, "abcdef");
        assertEquals(FILE_ERROR, run(restart(), 80, 6, true, true, blockedOutput, null));
        assertTrue(keep.exists());
        assertTrue(new String(Files.readAllBytes(cache.listFiles()[0].toPath()), UTF_8).endsWith("abcdef"));
        assertEquals(OK, run(restart(), 80, 6, true, true, target, null));
        assertEquals(java.util.Collections.singletonList("null/null"), requests);
        assertEquals("abcdef", new String(Files.readAllBytes(target.toPath()), UTF_8));
    }

    @Test public void stopDuringRangeHeadersDoesNotDiscardOrReplay() throws Exception {
        interrupt();
        server.stallAfter("");
        Mp4Resume task = restart();
        FutureTask<CompletedDownload.Result> blocked = new FutureTask<>(() -> run(task, 80, null));
        new Thread(blocked).start();
        assertTrue(server.stalled.await(5, TimeUnit.SECONDS));
        task.stop();
        assertEquals(CANCELED, blocked.get(2, TimeUnit.SECONDS));
        assertEquals(2, requests.size());
        assertEquals(1, cache.list().length);
        server.release.countDown();
        send(206, TAG, "bytes 3-5/6", 3, "def");
        assertEquals(OK, run(restart(), 80, null));
        assertEquals("bytes=3-/\"v1\"", requests.get(2));
    }

    @Test public void deletingAtFinalCopyCannotReplaceOldFile() throws Exception {
        Mp4Resume task = restart();
        try (InputStream in = new java.io.ByteArrayInputStream("newest".getBytes(UTF_8))) {
            assertEquals(CANCELED, CompletedDownload.publish(in, target, 6, task,
                    (done, total) -> task.cancel(3)));
        }
        assertEquals("old", new String(Files.readAllBytes(target.toPath()), UTF_8));
        assertEquals(2, tmp.getRoot().list().length);
    }

    @Test public void lostPrivateCacheRestartsWithoutRangeAndFailedGetKeepsOldFile() throws Exception {
        interrupt();
        assertTrue(cache.listFiles()[0].delete());
        send(503, null, null, 3, "err");
        assertEquals(RESPONSE_ERROR, run(restart(), 80, null));
        assertEquals("old", new String(Files.readAllBytes(target.toPath()), UTF_8));
        send(200, TAG, null, 6, "newest");
        assertEquals(OK, run(restart(), 80, null));
        assertEquals(List.of("null/null", "null/null", "null/null"), requests);
    }
}
