package com.RobinNotBad.BiliClient.util;

import static com.RobinNotBad.BiliClient.util.DashTrackCheckpoint.Result.*;
import static com.RobinNotBad.BiliClient.util.DashTrackCheckpoint.Track.*;
import static java.nio.charset.StandardCharsets.UTF_8;
import static org.junit.Assert.*;

import java.io.File;
import java.io.InputStream;
import java.net.Proxy;
import java.nio.file.Files;
import java.security.KeyStore;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicBoolean;
import javax.net.ssl.KeyManagerFactory;
import javax.net.ssl.SSLContext;
import javax.net.ssl.TrustManagerFactory;
import javax.net.ssl.X509TrustManager;

import okhttp3.HttpUrl;
import okhttp3.OkHttpClient;
import okhttp3.Request;
import org.junit.After;
import org.junit.Before;
import org.junit.BeforeClass;
import org.junit.ClassRule;
import org.junit.Rule;
import org.junit.Test;
import org.junit.rules.TemporaryFolder;

public class DashTrackCheckpointTest {
    @ClassRule public static TemporaryFolder tls = new TemporaryFolder();
    @Rule public TemporaryFolder tmp = new TemporaryFolder();
    private static OkHttpClient client;
    private static SSLContext ssl;
    private static final String TAG = "\"track-v1\"";
    private File cache, target;
    private HttpUrl video, audio;
    private DownloadLoopback server;
    private List<String> requests;

    @BeforeClass public static void localCertificate() throws Exception {
        File store = new File(tls.getRoot(), "loopback.p12");
        String password = UUID.randomUUID().toString();
        Process keytool = new ProcessBuilder(new File(System.getProperty("java.home"), "bin/keytool").getPath(),
                "-genkeypair", "-alias", "loopback", "-keyalg", "RSA", "-storetype", "PKCS12",
                "-keystore", store.getPath(), "-storepass", password, "-dname", "CN=localhost",
                "-ext", "SAN=ip:127.0.0.1", "-validity", "2").inheritIO().start();
        assertEquals(0, keytool.waitFor());
        KeyStore keys = KeyStore.getInstance("PKCS12");
        try (InputStream input = Files.newInputStream(store.toPath())) { keys.load(input, password.toCharArray()); }
        KeyManagerFactory km = KeyManagerFactory.getInstance(KeyManagerFactory.getDefaultAlgorithm());
        km.init(keys, password.toCharArray());
        TrustManagerFactory tm = TrustManagerFactory.getInstance(TrustManagerFactory.getDefaultAlgorithm());
        tm.init(keys);
        ssl = SSLContext.getInstance("TLS");
        ssl.init(km.getKeyManagers(), tm.getTrustManagers(), null);
        client = new OkHttpClient.Builder().proxy(Proxy.NO_PROXY).retryOnConnectionFailure(false)
                .followRedirects(false)
                .sslSocketFactory(ssl.getSocketFactory(), (X509TrustManager) tm.getTrustManagers()[0]).build();
    }

    @Before public void start() throws Exception {
        cache = tmp.newFolder("private");
        target = tmp.newFile("published.mp4");
        Files.write(target.toPath(), "old".getBytes(UTF_8));
        server = new DownloadLoopback(ssl.getServerSocketFactory().createServerSocket());
        requests = server.requests;
        video = HttpUrl.get("https://127.0.0.1:" + server.port() + "/v.m4s?sig=secret-one");
        audio = video.newBuilder().encodedPath("/a.m4s").build();
    }

    @After public void stop() throws Exception { if (server != null) server.close(); }

    private void send(int code, String etag, String range, int length, String data) {
        send(code, etag, range, length, "", data);
    }

    private void send(int code, String etag, String range, int length, String extra, String data) {
        server.reply("HTTP/1.1 " + code + " test\r\nContent-Type: video/mp4\r\nConnection: close\r\n"
                + (etag == null ? "" : "ETag: " + etag + "\r\n")
                + (range == null ? "" : "Content-Range: " + range + "\r\n")
                + "Content-Length: " + length + "\r\n" + extra + "\r\n" + data);
    }

    private DashTrackCheckpoint checkpoint(DashTrackCheckpoint.Track track) {
        return checkpoint(track, 3, 80, () -> true);
    }

    private DashTrackCheckpoint checkpoint(DashTrackCheckpoint.Track track, long id, int quality,
                                           CompletedDownload.Active active) {
        return new DashTrackCheckpoint(cache, id, 1, 2, quality, track, active);
    }

    private DashTrackCheckpoint.Result run(DashTrackCheckpoint task, HttpUrl url) {
        return run(task, url, null);
    }

    private DashTrackCheckpoint.Result run(DashTrackCheckpoint task, HttpUrl url,
                                            CompletedDownload.Progress progress) {
        return task.download(url, headers -> {
            Request.Builder request = new Request.Builder().url(url);
            for (int i = 0; i < headers.size(); i += 2) request.header(headers.get(i), headers.get(i + 1));
            return client.newCall(request.build()).execute();
        }, progress);
    }

    private static String bytes(File path) throws Exception {
        return new String(Files.readAllBytes(path.toPath()), UTF_8);
    }

    @Test public void restartRevalidatesCompleteVideoAndResumesOnlyAudio() throws Exception {
        send(200, TAG, null, 6, "VIDEO!");
        assertEquals(OK, run(checkpoint(VIDEO), video));
        send(200, "\"a-v1\"", null, 6, "AUD");
        assertEquals(INTERRUPTED, run(checkpoint(AUDIO), audio));
        assertEquals("old", bytes(target));
        HttpUrl renewedVideo = video.newBuilder().query("sig=secret-two").build();
        HttpUrl renewedAudio = audio.newBuilder().query("sig=secret-two").build();
        send(206, TAG, "bytes 5-5/6", 1, "!");
        assertEquals(OK, run(checkpoint(VIDEO), renewedVideo));
        send(206, "\"a-v1\"", "bytes 3-5/6", 3, "IO!");
        assertEquals(OK, run(checkpoint(AUDIO), renewedAudio));
        assertEquals("VIDEO!", bytes(checkpoint(VIDEO).sourceFile()));
        assertEquals("AUDIO!", bytes(checkpoint(AUDIO).sourceFile()));
        assertEquals(List.of("null/null", "null/null", "bytes=5-/"+TAG, "bytes=3-/\"a-v1\""), requests);
        File state = new File(checkpoint(VIDEO).sourceFile().getParentFile(), "video.mp4.state");
        assertFalse(bytes(state).contains("secret"));
        assertFalse(bytes(state).contains("/v.m4s"));
    }

    @Test public void changedEntity200ReplacesWholeTrackAndDoesNotAppend() throws Exception {
        send(200, TAG, null, 6, "old");
        assertEquals(INTERRUPTED, run(checkpoint(VIDEO), video));
        send(200, "\"new\"", null, 9, "NEW!!!!!!");
        assertEquals(OK, run(checkpoint(VIDEO), video));
        assertEquals("NEW!!!!!!", bytes(checkpoint(VIDEO).sourceFile()));
        assertEquals(List.of("null/null", "bytes=3-/"+TAG), requests);
    }

    @Test public void wrongRangeWrongLengthWeakTagAndDuplicatesNeverAppend() throws Exception {
        for (String[] bad : new String[][]{
                {"bytes 2-4/6", TAG, "", "zzz"},
                {"bytes 3-4/6", TAG, "", "zz"},
                {"bytes 3-5/7", TAG, "", "zzz"},
                {"bytes 3-5/6", "W/"+TAG, "", "zzz"},
                {"bytes 3-5/6", "\"wrong\"", "", "zzz"},
                {"bytes 3-5/6", TAG, "Content-Range: bytes 3-5/6\r\n", "zzz"},
                {"bytes 3-5/6", TAG, "Content-Encoding: gzip\r\n", "zzz"},
        }) {
            DashTrackCheckpoint.discard(cache, 3);
            send(200, TAG, null, 6, "abc");
            assertEquals(INTERRUPTED, run(checkpoint(AUDIO), audio));
            send(206, bad[1], bad[0], bad[3].length(), bad[2], bad[3]);
            send(200, "\"replacement\"", null, 8, "12345678");
            assertEquals(OK, run(checkpoint(AUDIO), audio));
            assertEquals("12345678", bytes(checkpoint(AUDIO).sourceFile()));
        }
        assertEquals(21, requests.size());
    }

    @Test public void noValidatorAndForeignPathNeverReuseAnyBytes() throws Exception {
        send(200, null, null, 6, "bad");
        assertEquals(UNAVAILABLE, run(checkpoint(VIDEO), video));
        assertFalse(checkpoint(VIDEO).canContinue(video));
        send(200, TAG, null, 6, "old");
        assertEquals(INTERRUPTED, run(checkpoint(VIDEO), video));
        assertFalse(checkpoint(AUDIO).canContinue(video));
        assertFalse(checkpoint(VIDEO, 3, 64, () -> true).canContinue(video));
        assertFalse(checkpoint(VIDEO, 4, 80, () -> true).canContinue(video));
        HttpUrl mirror = video.newBuilder().encodedPath("/different.m4s").build();
        assertFalse(checkpoint(VIDEO).canContinue(mirror));
        send(200, TAG, null, 6, "NEW!!!");
        assertEquals(OK, run(checkpoint(VIDEO), mirror));
        assertEquals(List.of("null/null", "null/null", "null/null"), requests);
        assertEquals("NEW!!!", bytes(checkpoint(VIDEO).sourceFile()));
    }

    @Test public void invalid416AndWrongLastByteDoNotProveCompletion() throws Exception {
        send(200, TAG, null, 6, "abcdef");
        assertEquals(OK, run(checkpoint(VIDEO), video));
        send(416, TAG, "bytes */6", 0, "");
        send(200, TAG, null, 6, "ABCDEF");
        assertEquals(OK, run(checkpoint(VIDEO), video));
        send(206, TAG, "bytes 5-5/6", 1, "?");
        send(200, TAG, null, 6, "123456");
        assertEquals(OK, run(checkpoint(VIDEO), video));
        assertEquals("123456", bytes(checkpoint(VIDEO).sourceFile()));
        assertEquals(List.of("null/null", "bytes=5-/"+TAG, "null/null", "bytes=5-/"+TAG, "null/null"), requests);
    }

    @Test public void canceledWorkerLeavesPrefixButCannotPublishAndDeleteIsTaskScoped() throws Exception {
        send(200, TAG, null, 6, "abcdef");
        assertEquals(OK, run(checkpoint(VIDEO, 4, 80, () -> true), video));
        AtomicBoolean running = new AtomicBoolean(true);
        send(200, TAG, null, 6, "abc");
        DashTrackCheckpoint interrupted = checkpoint(MUXED, 3, 80, running::get);
        assertEquals(CANCELED, run(interrupted, video, (done, total) -> running.set(false)));
        assertEquals("abc", bytes(interrupted.sourceFile()));
        assertEquals(CompletedDownload.Result.CANCELED, interrupted.publishMuxed(target, null));
        assertEquals("old", bytes(target));
        send(206, TAG, "bytes 3-5/6", 3, "def");
        DashTrackCheckpoint resumed = checkpoint(MUXED);
        assertEquals(OK, run(resumed, video));
        assertEquals(CompletedDownload.Result.OK, resumed.publishMuxed(target, null));
        DashTrackCheckpoint.discard(cache, 3);
        assertFalse(resumed.sourceFile().exists());
        assertEquals("abcdef", bytes(target));
        assertEquals("abcdef", bytes(checkpoint(VIDEO, 4, 80, () -> true).sourceFile()));
    }

    @Test public void localPublicationRefusesIncompleteStagedTrack() throws Exception {
        send(200, TAG, null, 6, "abc");
        DashTrackCheckpoint resumed = checkpoint(MUXED);
        assertEquals(INTERRUPTED, run(resumed, video));
        assertNotEquals(CompletedDownload.Result.OK, resumed.publishMuxed(target, null));
        assertEquals("old", bytes(target));
    }
}
