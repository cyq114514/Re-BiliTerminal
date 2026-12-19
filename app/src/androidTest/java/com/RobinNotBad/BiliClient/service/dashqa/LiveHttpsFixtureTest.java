package com.RobinNotBad.BiliClient.service.dashqa;

import android.os.Bundle;
import android.os.SystemClock;
import android.util.Base64;
import androidx.test.ext.junit.runners.AndroidJUnit4;
import androidx.test.platform.app.InstrumentationRegistry;
import java.io.ByteArrayInputStream;
import java.io.File;
import java.io.FileOutputStream;
import java.io.IOException;
import java.net.InetAddress;
import java.net.Proxy;
import java.nio.charset.StandardCharsets;
import java.security.KeyStore;
import java.security.cert.CertificateFactory;
import java.security.cert.X509Certificate;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;
import javax.net.ssl.SSLContext;
import javax.net.ssl.SSLException;
import javax.net.ssl.TrustManager;
import javax.net.ssl.TrustManagerFactory;
import javax.net.ssl.X509TrustManager;
import okhttp3.OkHttpClient;
import okhttp3.Request;
import okhttp3.Response;
import okhttp3.mockwebserver.Dispatcher;
import okhttp3.mockwebserver.MockResponse;
import okhttp3.mockwebserver.MockWebServer;
import okhttp3.mockwebserver.RecordedRequest;
import org.junit.Test;
import org.junit.runner.RunWith;
import tv.danmaku.ijk.media.player.IjkMediaPlayer;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertTrue;
import static org.junit.Assert.fail;

/** A/B characterization using one test CA for both stacks; never touches Android's trust store. */
@RunWith(AndroidJUnit4.class)
public final class LiveHttpsFixtureTest {
    private static final String HOST = "10.0.2.2";
    private static final String UA = "FixtureProbe";
    private static final String REFERER = "https://www.bilibili.com/";
    private static final String ORIGIN = "https://www.bilibili.com";

    @Test(timeout = 25000) public void verifiedNativeVersusVerifiedJavaLoopback() throws Exception {
        Bundle options = InstrumentationRegistry.getArguments();
        String b64 = options.getString("liveFixtureCa");
        int port = Integer.parseInt(options.getString("liveFixturePort", "0"));
        assertTrue(port == 18751 || port == 18752);
        String format = options.getString("liveFixtureFormat", "");
        assertTrue("flv".equals(format) || "hls".equals(format));
        String root = "flv".equals(format) ? "/live.flv" : "/index.m3u8";
        boolean bridged = "relay".equals(options.getString("liveFixturePath"));
        assertNotNull("Generate ephemeral fixture with scripts/live-https-qa/run-device.sh", b64);
        byte[] der = Base64.decode(b64, Base64.DEFAULT);
        X509Certificate ca = (X509Certificate) CertificateFactory.getInstance("X.509")
                .generateCertificate(new ByteArrayInputStream(der));
        ca.checkValidity();
        assertTrue(ca.getBasicConstraints() >= 0);
        assertEquals("CN=QA-Live-Ephemeral-CA", ca.getSubjectX500Principal().getName());
        OkHttpClient java = client(ca);
        File pem = File.createTempFile("live-fixture-ca-", ".pem",
                InstrumentationRegistry.getInstrumentation().getTargetContext().getCacheDir());
        try {
            try (FileOutputStream out = new FileOutputStream(pem)) {
                out.write(("-----BEGIN CERTIFICATE-----\n" + Base64.encodeToString(der, Base64.DEFAULT)
                        + "-----END CERTIFICATE-----\n").getBytes(StandardCharsets.US_ASCII));
            }
            if (port == 18751 && "flv".equals(format) && !bridged) {
                checkUntrustedRejected(client(null), HOST);
                checkUntrustedRejected(java, "fixture.invalid");
            }

            {
                String upstream = "https://" + HOST + ":" + port;
                AtomicInteger flv = new AtomicInteger(), playlist = new AtomicInteger(), ts = new AtomicInteger();
                MockWebServer relay = new MockWebServer();
                try {
                    relay.setDispatcher(new Dispatcher() {
                        @Override public MockResponse dispatch(RecordedRequest request) {
                            String path = request.getPath();
                            if (!"/live.flv".equals(path) && !"/index.m3u8".equals(path) && !"/live.ts".equals(path))
                                return new MockResponse().setResponseCode(404);
                            if (request.getHeader("Cookie") != null)
                                return new MockResponse().setResponseCode(502);
                            ("live.flv".equals(path.substring(1)) ? flv
                                    : ("index.m3u8".equals(path.substring(1)) ? playlist : ts)).incrementAndGet();
                            Request.Builder up = new Request.Builder().url(upstream + path)
                                    .header("User-Agent", UA).header("Referer", REFERER)
                                    .header("Origin", ORIGIN).header("Accept-Encoding", "identity");
                            String range = request.getHeader("Range");
                            if (range != null) up.header("Range", range);
                            try (Response response = java.newCall(up.build()).execute()) {
                                MockResponse r = new MockResponse().setResponseCode(response.code());
                                r.setBody(new okio.Buffer().write(response.body().bytes()));
                                for (String h : new String[]{"Content-Range", "Content-Type"}) {
                                    String v = response.header(h);
                                    if (v != null) r.setHeader(h, v);
                                }
                                return r;
                            } catch (IOException error) {
                                return new MockResponse().setResponseCode(502);
                            }
                        }
                    });
                    if (bridged) relay.start(InetAddress.getByName("127.0.0.1"), 0);
                    String label = "LIVE_TLS fixture=" + (port == 18751 ? "rsa" : "p521")
                            + " format=" + format + " transport=" + (bridged ? "relay" : "native");
                    Result result = play(bridged ? relay.url(root).toString() : upstream + root,
                            bridged ? null : pem, label);
                    // The alternate certificate profile or the native transport may legitimately
                    // fail; report the outcomes. The positive Java control must actually render.
                    if (bridged && port == 18751) {
                        assertTrue(label + " " + result, result.pixelMs >= 0);
                        assertTrue("hls".equals(format) ? playlist.get() > 0 && ts.get() > 0 : flv.get() > 0);
                    }
                } finally {
                    if (bridged) relay.shutdown();
                }
            }
        } finally {
            pem.delete();
            java.connectionPool().evictAll();
        }
    }

    private static void checkUntrustedRejected(OkHttpClient client, String host) throws IOException {
        try (Response ignored = client.newCall(new Request.Builder()
                .url("https://" + host + ":18751/live.flv").build()).execute()) {
            fail("fixture TLS must reject missing CA or wrong hostname");
        } catch (SSLException expected) {
            // Only a TLS failure satisfies this assertion, not network failure or HTTP status.
        }
    }

    private static OkHttpClient client(X509Certificate ca) throws Exception {
        OkHttpClient.Builder b = new OkHttpClient.Builder().proxy(Proxy.NO_PROXY)
                .dns(host -> "fixture.invalid".equals(host)
                        ? java.util.Collections.singletonList(InetAddress.getByName(HOST))
                        : okhttp3.Dns.SYSTEM.lookup(host))
                .followRedirects(false).followSslRedirects(false)
                .connectTimeout(4, TimeUnit.SECONDS).readTimeout(4, TimeUnit.SECONDS);
        if (ca != null) {
            KeyStore store = KeyStore.getInstance(KeyStore.getDefaultType());
            store.load(null, null);
            store.setCertificateEntry("fixture-ca", ca);
            TrustManagerFactory factory = TrustManagerFactory.getInstance(TrustManagerFactory.getDefaultAlgorithm());
            factory.init(store);
            X509TrustManager tm = (X509TrustManager) factory.getTrustManagers()[0];
            SSLContext tls = SSLContext.getInstance("TLS");
            tls.init(null, new TrustManager[]{tm}, null);
            b.sslSocketFactory(tls.getSocketFactory(), tm);
        }
        return b.build();
    }

    private static void report(String line) {
        Bundle report = new Bundle();
        report.putString("stream", "\n" + line + "\n");
        InstrumentationRegistry.getInstrumentation().sendStatus(0, report);
    }

    private static Result play(String uri, File fixtureCa, String label) throws Exception {
        int format = IjkMediaPlayer.OPT_CATEGORY_FORMAT, player = IjkMediaPlayer.OPT_CATEGORY_PLAYER;
        AtomicReference<IjkMediaPlayer> active = new AtomicReference<>();
        CountDownLatch done = new CountDownLatch(1);
        AtomicInteger http = new AtomicInteger(), httpError = new AtomicInteger();
        AtomicInteger tcpCount = new AtomicInteger(), what = new AtomicInteger(), extra = new AtomicInteger();
        AtomicInteger httpCount = new AtomicInteger();
        long start = SystemClock.elapsedRealtime();
        PixelProbe pixels = new PixelProbe();
        try {
                InstrumentationRegistry.getInstrumentation().runOnMainSync(() -> {
                    IjkMediaPlayer p = new IjkMediaPlayer();
                    active.set(p);
                    p.setSurface(pixels.surface);
                    p.setOption(player, "mediacodec", 0L);
                    p.setOption(player, "start-on-prepared", 0L);
                    p.setOption(format, "timeout", 3000000L);
                    p.setOption(format, "user_agent", UA);
                    p.setOption(format, "analyzeduration", 100L);
                    p.setOnNativeInvokeListener((event, args) -> {
                        if (event == IjkMediaPlayer.OnNativeInvokeListener.CTRL_DID_TCP_OPEN) tcpCount.incrementAndGet();
                        if (event == IjkMediaPlayer.OnNativeInvokeListener.EVENT_DID_HTTP_OPEN) {
                            httpCount.incrementAndGet();
                            http.set(args.getInt(IjkMediaPlayer.OnNativeInvokeListener.ARG_HTTP_CODE));
                            httpError.set(args.getInt(IjkMediaPlayer.OnNativeInvokeListener.ARG_ERROR));
                        }
                        return false;
                    });
                    p.setOnPreparedListener(m -> m.start());
                    p.setOnErrorListener((m, w, e) -> {
                        what.set(w); extra.set(e); done.countDown(); return true;
                    });
                    Map<String, String> headers = new LinkedHashMap<>();
                    headers.put("User-Agent", UA);
                    headers.put("Referer", REFERER);
                    headers.put("Origin", ORIGIN);
                    // A trusted explicit CA is authoritative; the relay URL never exits loopback.
                    if (fixtureCa != null) p.setOption(format, "ca_file", fixtureCa.getAbsolutePath());
                    try { p.setDataSource(uri, headers); p.prepareAsync(); }
                    catch (IOException e) { throw new AssertionError("fixture data source", e); }
                });
                long deadline = SystemClock.elapsedRealtime() + 9000;
                while (done.getCount() != 0 && pixels.red.getCount() != 0
                        && SystemClock.elapsedRealtime() < deadline) pixels.red.await(20, TimeUnit.MILLISECONDS);
                pixels.check();
                Result evidence = new Result(pixels.redMs < 0 ? -1 : pixels.redMs - start, what.get(), extra.get(),
                        tcpCount.get(), httpCount.get(), http.get(), httpError.get());
                report(label + " " + evidence);
                return evidence;
        } finally {
            IjkMediaPlayer p = active.get();
            if (p == null) pixels.close();
            else {
                // Native HTTPS retirement can block waiting for a socket or TLS shutdown.
                // Persist evidence before cleanup. The harness force-stops ONLY the disposable
                // debug target before the next lane, never a release APK or real device.
                CountDownLatch released = new CountDownLatch(1);
                Thread retire = new Thread(() -> {
                    try { p.release(); }
                    finally { released.countDown(); }
                }, "live-https-fixture-release");
                retire.setDaemon(true);
                retire.start();
                if (released.await(1000, TimeUnit.MILLISECONDS)) pixels.close();
                else report(label + " releasePendingAfterMs=1000");
            }
        }
    }

    private static final class Result {
        final long pixelMs;
        final int what, extra, tcpCount, httpCount, http, httpError;
        Result(long pixelMs, int what, int extra, int tcpCount, int httpCount, int http, int httpError) {
            this.pixelMs = pixelMs; this.what = what; this.extra = extra; this.tcpCount = tcpCount;
            this.httpCount = httpCount; this.http = http; this.httpError = httpError;
        }
        @Override public String toString() {
            return "pixelMs=" + pixelMs + " what=" + what + " extra=" + extra + " tcp=" + tcpCount
                    + " httpEvents=" + httpCount + " status=" + http + " native=" + httpError;
        }
    }
}
