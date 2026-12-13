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
        return task.download(url, 1, 2, qn, 6, true, headers -> {
            Request.Builder request = new Request.Builder().url(url);
            for (int i = 0; i < headers.size(); i += 2) request.header(headers.get(i), headers.get(i + 1));
            return client.newCall(request.build()).execute();
        }, target, progress);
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
        assertEquals(0, cache.list().length);
        send(200, TAG, null, 0, "whole!");
        assertEquals(OK, run(restart(), 80, null));
        assertEquals("whole!", new String(Files.readAllBytes(target.toPath()), UTF_8));
        assertEquals("null/null", requests.get(3));
    }

    @Test public void weakOrAbsentTagCannotSeedResume() throws Exception {
        for (String tag : new String[]{"W/" + TAG, null}) {
            send(200, tag, null, 6, "abc");
            assertEquals(RESPONSE_ERROR, run(restart(), 80, null));
            assertEquals(0, cache.list().length);
            assertEquals("old", new String(Files.readAllBytes(target.toPath()), UTF_8));
        }
    }
}
