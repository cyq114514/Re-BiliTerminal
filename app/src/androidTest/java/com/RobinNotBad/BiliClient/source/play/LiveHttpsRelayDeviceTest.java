package com.RobinNotBad.BiliClient.source.play;

import android.os.Bundle;
import android.os.SystemClock;
import android.util.Base64;
import androidx.test.ext.junit.runners.AndroidJUnit4;
import androidx.test.platform.app.InstrumentationRegistry;
import com.RobinNotBad.BiliClient.service.dashqa.PixelProbe;
import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.net.InetAddress;
import java.net.Proxy;
import java.net.UnknownHostException;
import java.security.KeyStore;
import java.security.cert.CertificateFactory;
import java.security.cert.X509Certificate;
import java.util.Collections;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;
import javax.net.ssl.SSLContext;
import javax.net.ssl.TrustManager;
import javax.net.ssl.TrustManagerFactory;
import javax.net.ssl.X509TrustManager;
import okhttp3.HttpUrl;
import okhttp3.OkHttpClient;
import okhttp3.Request;
import okhttp3.Response;
import org.junit.Test;
import org.junit.runner.RunWith;
import tv.danmaku.ijk.media.player.IjkMediaPlayer;

import static org.junit.Assert.*;

/** Synthetic verified TLS through the production relay and real IJK pixel output. */
@RunWith(AndroidJUnit4.class)
public final class LiveHttpsRelayDeviceTest {
    private static final String HOST = "relay-fixture.bilivideo.com";
    private static final int PORT = 18753;

    @Test(timeout = 42000) public void playsVerifiedLoopbackFixture() throws Exception {
        Bundle args = InstrumentationRegistry.getArguments();
        String lane = args.getString("relayLane", "");
        boolean hls = "hls".equals(lane);
        assertTrue("pass relayLane", hls || "flv".equals(lane));
        String encodedCa = args.getString("relayFixtureCa");
        assertNotNull("pass ephemeral CA", encodedCa);
        X509Certificate ca = (X509Certificate) CertificateFactory.getInstance("X.509")
                .generateCertificate(new ByteArrayInputStream(Base64.decode(encodedCa, Base64.DEFAULT)));
        ca.checkValidity();
        assertTrue(ca.getBasicConstraints() >= 0);
        assertEquals("CN=QA-Live-Recovery-Ephemeral-CA", ca.getSubjectX500Principal().getName());

        OkHttpClient upstream = verifiedClient(ca);
        HttpUrl source = HttpUrl.parse("https://" + HOST + ":" + PORT
                + (hls ? "/entry/master.m3u8" : "/entry/live.flv") + "?sig=qa%2Broot");
        assertNotNull(source);
        assertFalse("instrumentation origin must not be allowed by production policy",
                LiveHttpsRelay.supports(source.toString()));

        try (LiveHttpsRelay relay = LiveHttpsRelay.start(source, upstream,
                url -> HOST.equals(url.host()) && url.port() == PORT)) {
            assertTrue(relay.url().startsWith("http://127.0.0.1:"));
            if (hls) {
                // Refresh the master twice independently, without opening the child beforehand.
                OkHttpClient loopback = new OkHttpClient.Builder().proxy(Proxy.NO_PROXY)
                        .callTimeout(5, TimeUnit.SECONDS).build();
                try {
                    String first = playlist(loopback, relay.url());
                    String second = playlist(loopback, relay.url());
                    assertEquals("registered child must stay stable across master reloads", first, second);
                    assertTrue(first.contains("/r"));
                    assertFalse("synthetic upstream URL and query must stay outside native manifest",
                            first.contains(HOST) || first.contains("sig="));
                } finally { loopback.connectionPool().evictAll(); }
            }
            render(relay, hls);
        } finally { upstream.connectionPool().evictAll(); }
    }

    private static String playlist(OkHttpClient client, String url) throws IOException {
        try (Response r = client.newCall(new Request.Builder().url(url).build()).execute()) {
            assertEquals("master reload", 200, r.code());
            assertNotNull(r.body());
            return r.body().string();
        }
    }

    private static void render(LiveHttpsRelay relay, boolean hls) throws Exception {
        AtomicReference<IjkMediaPlayer> active = new AtomicReference<>();
        AtomicInteger failed = new AtomicInteger();
        PixelProbe probe = new PixelProbe();
        try {
            long start = SystemClock.elapsedRealtime();
            InstrumentationRegistry.getInstrumentation().runOnMainSync(() -> {
                IjkMediaPlayer player = new IjkMediaPlayer();
                active.set(player);
                player.setSurface(probe.surface);
                player.setOption(IjkMediaPlayer.OPT_CATEGORY_PLAYER, "mediacodec", 0L);
                player.setOption(IjkMediaPlayer.OPT_CATEGORY_PLAYER, "start-on-prepared", 0L);
                player.setOption(IjkMediaPlayer.OPT_CATEGORY_PLAYER, "packet-buffering", 1L);
                player.setOption(IjkMediaPlayer.OPT_CATEGORY_PLAYER, "max-buffer-size", 15 * 1024 * 1024L);
                player.setOption(IjkMediaPlayer.OPT_CATEGORY_FORMAT, "protocol_whitelist", "http,tcp");
                player.setOption(IjkMediaPlayer.OPT_CATEGORY_FORMAT, "format_whitelist",
                        hls ? "hls,mpegts,mov" : "flv,live_flv");
                player.setOption(IjkMediaPlayer.OPT_CATEGORY_FORMAT, "enable_drefs", 0L);
                player.setOption(IjkMediaPlayer.OPT_CATEGORY_FORMAT, "use_absolute_path", 0L);
                player.setOption(IjkMediaPlayer.OPT_CATEGORY_FORMAT, "fflags", "flush_packets");
                player.setOption(IjkMediaPlayer.OPT_CATEGORY_FORMAT, "reconnect", 1L);
                player.setOption(IjkMediaPlayer.OPT_CATEGORY_FORMAT, "analyzeduration", 100L);
                if (!hls) player.setOption(IjkMediaPlayer.OPT_CATEGORY_FORMAT, "seekable", 0L);
                player.setOnPreparedListener(m -> m.start());
                player.setOnErrorListener((m, what, extra) -> {
                    failed.set(what);
                    return true;
                });
                try {
                    player.setDataSource(relay.url());
                    player.prepareAsync();
                } catch (IOException e) {
                    throw new AssertionError("fixture source setup failed");
                }
            });
            await(probe.red, failed, 14);
            probe.check();
            assertTrue("red frame never decoded; native=" + failed.get(), probe.redMs >= start);
            if (hls) {
                probe.afterSeek = true; // Reuse the green sampling mode; no seek is performed.
                await(probe.green, failed, 16);
                probe.check();
                assertTrue("green frame outside first window never decoded; native=" + failed.get(),
                        probe.greenMs > probe.redMs);
            }
            Bundle result = new Bundle();
            result.putString("stream", "\nLIVE_RECOVERY_QA lane=" + (hls ? "hls" : "flv")
                    + " red_ms=" + (probe.redMs - start)
                    + (hls ? " green_ms=" + (probe.greenMs - start) : "") + "\n");
            InstrumentationRegistry.getInstrumentation().sendStatus(0, result);
        } finally {
            relay.close(); // Cancel origin/native loopback I/O before joining IJK.
            IjkMediaPlayer player = active.get();
            if (player != null) {
                CountDownLatch released = new CountDownLatch(1);
                AtomicReference<Throwable> releaseError = new AtomicReference<>();
                Thread retire = new Thread(() -> {
                    try { player.release(); }
                    catch (RuntimeException | LinkageError e) { releaseError.set(e); }
                    finally { released.countDown(); }
                }, "live-relay-qa-retire");
                retire.setDaemon(true);
                retire.start();
                assertTrue("IJK failed to retire after closing the loopback", released.await(3, TimeUnit.SECONDS));
                assertNull("IJK release failed", releaseError.get());
            }
            probe.close();
        }
    }

    private static void await(CountDownLatch frame, AtomicInteger error, int seconds) throws InterruptedException {
        long end = SystemClock.elapsedRealtime() + seconds * 1000L;
        while (error.get() == 0 && SystemClock.elapsedRealtime() < end) {
            if (frame.await(50L, TimeUnit.MILLISECONDS)) return;
        }
    }

    private static OkHttpClient verifiedClient(X509Certificate ca) throws Exception {
        KeyStore trust = KeyStore.getInstance(KeyStore.getDefaultType());
        trust.load(null, null);
        trust.setCertificateEntry("isolated-fixture-ca", ca);
        TrustManagerFactory tmf = TrustManagerFactory.getInstance(TrustManagerFactory.getDefaultAlgorithm());
        tmf.init(trust);
        X509TrustManager tm = (X509TrustManager) tmf.getTrustManagers()[0];
        SSLContext ssl = SSLContext.getInstance("TLS");
        ssl.init(null, new TrustManager[]{tm}, null);
        return new OkHttpClient.Builder().proxy(Proxy.NO_PROXY)
                .sslSocketFactory(ssl.getSocketFactory(), tm) // Preserve OkHttp hostname verification.
                .dns(host -> {
                    if (!HOST.equals(host)) throw new UnknownHostException("fixture denied name");
                    return Collections.singletonList(InetAddress.getByAddress(new byte[]{10, 0, 2, 2}));
                }).build();
    }
}
