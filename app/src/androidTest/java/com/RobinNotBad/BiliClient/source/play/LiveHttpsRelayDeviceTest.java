package com.RobinNotBad.BiliClient.source.play;

import android.content.Context;
import android.content.SharedPreferences;
import android.os.Bundle;
import android.os.SystemClock;
import android.util.Base64;
import androidx.test.core.app.ActivityScenario;
import androidx.test.ext.junit.runners.AndroidJUnit4;
import androidx.test.platform.app.InstrumentationRegistry;
import com.RobinNotBad.BiliClient.activity.player.PlayerActivity;
import com.RobinNotBad.BiliClient.api.PlayerApi;
import com.RobinNotBad.BiliClient.model.PlayerData;
import com.RobinNotBad.BiliClient.service.dashqa.PixelProbe;
import com.RobinNotBad.BiliClient.util.NetWorkUtil;
import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.lang.reflect.Constructor;
import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.net.ConnectException;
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
import okhttp3.ConnectionPool;
import okhttp3.HttpUrl;
import okhttp3.MediaType;
import okhttp3.Protocol;
import okhttp3.ResponseBody;
import okhttp3.mockwebserver.Dispatcher;
import okhttp3.mockwebserver.MockResponse;
import okhttp3.mockwebserver.MockWebServer;
import okhttp3.mockwebserver.RecordedRequest;
import okhttp3.OkHttpClient;
import okhttp3.Request;
import okhttp3.Response;
import org.junit.Test;
import org.junit.runner.RunWith;
import tv.danmaku.ijk.media.player.AbstractMediaPlayer;
import tv.danmaku.ijk.media.player.IMediaPlayer;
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
        OkHttpClient upstream = fixtureClient(args);
        HttpUrl source = HttpUrl.parse("https://" + HOST + ":" + PORT
                + (hls ? "/entry/master.m3u8" : "/entry/live.flv") + "?sig=qa%2Broot");
        assertNotNull(source);
        assertFalse("instrumentation origin must not be allowed by production policy",
                LiveHttpsRelay.supports(source.toString()));

        try (LiveHttpsRelay relay = LiveHttpsRelay.start(source, upstream,
                url -> HOST.equals(url.host()) && url.port() == PORT)) {
            assertTrue(relay.url().startsWith("http://127.0.0.1:"));
            ConnectionPool pool = ((OkHttpClient) field(LiveHttpsRelay.class, "client")
                    .get(relay)).connectionPool();
            assertNotSame("relay cannot retain the caller's idle connections", upstream.connectionPool(), pool);
            if (hls) {
                // Refresh the master twice independently, without opening the child beforehand.
                OkHttpClient loopback = new OkHttpClient.Builder().proxy(Proxy.NO_PROXY)
                        .callTimeout(5, TimeUnit.SECONDS).build();
                try {
                    String first = playlist(loopback, relay.url());
                    String second = playlist(loopback, relay.url());
                    assertTrue("registered child must stay stable across master reloads", first.equals(second));
                    assertTrue(first.contains("/r"));
                    assertFalse("synthetic upstream URL and query must stay outside native manifest",
                            first.contains(HOST) || first.contains("sig="));
                } finally { loopback.connectionPool().evictAll(); }
                long idleDeadline = SystemClock.elapsedRealtime() + 1000L;
                while (pool.idleConnectionCount() == 0 && SystemClock.elapsedRealtime() < idleDeadline)
                    SystemClock.sleep(15L);
                assertTrue("fixture must leave at least one TLS connection in the idle pool",
                        pool.idleConnectionCount() > 0);
            }
            render(relay, hls);
            relay.closeBeforeNativeRelease(); // Wait only from the instrumentation thread.
            assertEquals("closed live recovery must not retain idle HTTPS sockets", 0, pool.connectionCount());
        } finally { upstream.connectionPool().evictAll(); }
    }

    /**
     * Runs real PlayerActivity wiring; injects the observed pre-HTTP event, not TLS failure itself.
     * The verified origin remains isolated, and ancillary B 站 requests are answered locally.
     */
    @Test(timeout = 65000) public void activityRecoversExactRouteAndRetiresOldRelay() throws Exception {
        String trustedRoute = "https://" + HOST + "/entry/live.flv?sig=qa%2Broot";
        assertTrue("the injected current route must pass production allowlist",
                LiveHttpsRelay.supports(trustedRoute));
        OkHttpClient upstream = fixtureClient(InstrumentationRegistry.getArguments());
        HttpUrl fixtureRoute = HttpUrl.parse(trustedRoute).newBuilder().port(PORT).build();
        Context context = InstrumentationRegistry.getInstrumentation().getTargetContext();
        SharedPreferences prefs = context.getSharedPreferences("default", Context.MODE_PRIVATE);
        java.util.Map<String, ?> old = prefs.getAll();
        String[] prefKeys = {"player_display", "player_codec", "player_background", "player_autolandscape",
                "ui_landscape", "dev_player_rotate_software"};
        assertTrue(prefs.edit().putBoolean("player_display", true).putBoolean("player_codec", false)
                .putBoolean("player_background", true).putBoolean("player_autolandscape", false)
                .putBoolean("ui_landscape", false).putBoolean("dev_player_rotate_software", false).commit());
        Field singletonField = NetWorkUtil.class.getDeclaredField("INSTANCE");
        singletonField.setAccessible(true);
        @SuppressWarnings("unchecked")
        AtomicReference<OkHttpClient> singleton = (AtomicReference<OkHttpClient>) singletonField.get(null);
        OkHttpClient offline = new OkHttpClient.Builder().proxy(Proxy.NO_PROXY)
                .dns(host -> { throw new UnknownHostException("ancillary fixture is offline"); })
                .addInterceptor(chain -> new Response.Builder().request(chain.request()).protocol(Protocol.HTTP_1_1)
                        .code(200).message("offline fixture").body(ResponseBody.create(
                                MediaType.parse("application/json"), "{\"code\":-400,\"data\":{}}")).build())
                .build();
        OkHttpClient prior = singleton.getAndSet(offline);
        CountDownLatch getEntered = new CountDownLatch(1), releaseGet = new CountDownLatch(1);
        AtomicInteger starts = new AtomicInteger();
        AtomicReference<LiveHttpsRelay> currentRelay = new AtomicReference<>();
        MockWebServer held = new MockWebServer();
        try {
            held.setDispatcher(new Dispatcher() {
                @Override public MockResponse dispatch(RecordedRequest request) throws InterruptedException {
                    if (!"/held.flv".equals(request.getPath())) return new MockResponse().setResponseCode(404);
                    getEntered.countDown();
                    releaseGet.await(15, TimeUnit.SECONDS);
                    return new MockResponse().setResponseCode(403);
                }
            });
            held.start(InetAddress.getByName("127.0.0.1"), 0);
            PlayerData p = new PlayerData(PlayerData.TYPE_LIVE);
            p.title = "Offline live recovery";
            p.videoUrl = held.url("/held.flv").toString();
            p.videoUrls.add(p.videoUrl);

            Field factory = field(PlayerActivity.class, "liveRelayFactory");
            Field routeField = field(PlayerActivity.class, "liveRouteAttempt");
            Field videoUrl = field(PlayerActivity.class, "video_url");
            Field openEvidence = field(PlayerActivity.class, "liveOpenEvidence");
            Field activeIjk = field(PlayerActivity.class, "ijkPlayer");
            Field render = field(PlayerActivity.class, "hasRenderedVideo");
            Field frames = field(PlayerActivity.class, "textureFrameSerial");
            Field error = field(PlayerActivity.class, "playerError");
            Field nativeListener = field(AbstractMediaPlayer.class, "mOnErrorListener");
            Method notify = method(AbstractMediaPlayer.class, "notifyOnError", int.class, int.class);
            Method reconnect = method(PlayerActivity.class, "reconnectLiveAfterBackground");
            Constructor<?> routeConstructor = routeField.getType().getDeclaredConstructor(java.util.List.class);
            routeConstructor.setAccessible(true);
            Constructor<?> evidenceConstructor = openEvidence.getType().getDeclaredConstructor();
            evidenceConstructor.setAccessible(true);
            Object fakeEvidence = evidenceConstructor.newInstance();
            Bundle noStatus = new Bundle();
            noStatus.putInt(IjkMediaPlayer.OnNativeInvokeListener.ARG_HTTP_CODE, 0);
            noStatus.putInt(IjkMediaPlayer.OnNativeInvokeListener.ARG_ERROR, -5);
            ((IjkMediaPlayer.OnNativeInvokeListener) fakeEvidence).onNativeInvoke(
                    IjkMediaPlayer.OnNativeInvokeListener.EVENT_DID_HTTP_OPEN, noStatus);
            Object factoryStub = java.lang.reflect.Proxy.newProxyInstance(factory.getType().getClassLoader(),
                    new Class<?>[]{factory.getType()}, (self, method, argv) -> {
                        assertEquals("start", method.getName());
                        assertTrue("factory must receive exact approved source", trustedRoute.equals(argv[0]));
                        LiveHttpsRelay relay = LiveHttpsRelay.start(fixtureRoute, upstream,
                                url -> HOST.equals(url.host()) && url.port() == PORT);
                        currentRelay.set(relay);
                        starts.incrementAndGet();
                        return relay;
                    });
            AtomicReference<IMediaPlayer> retiredPlayer = new AtomicReference<>();
            AtomicReference<IMediaPlayer.OnErrorListener> retiredCallback = new AtomicReference<>();
            AtomicReference<Long> firstFrames = new AtomicReference<>();
            try (ActivityScenario<PlayerActivity> player = ActivityScenario.launch(PlayerApi.jumpToPlayer(p, true))) {
                try {
                    assertTrue("original FLV open did not start", getEntered.await(10, TimeUnit.SECONDS));
                    onActivity(player, activity -> {
                        assertEquals("not prepared on held source", false, field(PlayerActivity.class, "isPrepared")
                                .getBoolean(activity));
                        factory.set(activity, factoryStub);
                        routeField.set(activity, routeConstructor.newInstance(Collections.singletonList(trustedRoute)));
                        videoUrl.set(activity, trustedRoute);
                        openEvidence.set(activity, fakeEvidence);
                        IMediaPlayer initial = (IMediaPlayer) activeIjk.get(activity);
                        assertNotNull(initial);
                        assertTrue("real PlayerActivity error listener handled fault",
                                (Boolean) notify.invoke(initial, -10000, 0));
                    });
                } finally {
                    releaseGet.countDown();
                }
                awaitActivity(player, "first Java relay never rendered", activity ->
                        starts.get() == 1 && render.getBoolean(activity) && frames.getLong(activity) >= 2);
                LiveHttpsRelay first = currentRelay.get();
                assertNotNull(first);
                onActivity(player, activity -> {
                    retiredPlayer.set((IMediaPlayer) activeIjk.get(activity));
                    retiredCallback.set((IMediaPlayer.OnErrorListener) nativeListener.get(retiredPlayer.get()));
                    assertNotNull(retiredCallback.get());
                    firstFrames.set(frames.getLong(activity));
                    reconnect.invoke(activity);
                    reconnect.invoke(activity); // Should coalesce while old native player retires.
                });
                awaitActivity(player, "one replacement relay never rendered", activity -> starts.get() == 2
                        && render.getBoolean(activity) && frames.getLong(activity) >= firstFrames.get() + 2);
                assertNotSame(first, currentRelay.get());
                assertRevoked(first.url());
                onActivity(player, activity -> {
                    Object replacement = activeIjk.get(activity);
                    retiredCallback.get().onError(retiredPlayer.get(), -10000, 0);
                    assertSame(replacement, activeIjk.get(activity));
                    assertFalse("stale callback must not mark current player failed", error.getBoolean(activity));
                    assertEquals("rapid reconnect must create only one replacement", 2, starts.get());
                });
            }
            assertRevoked(currentRelay.get().url());
            Bundle result = new Bundle();
            result.putString("stream", "\nLIVE_RECOVERY_QA lane=activity exact_route=1 renders=2"
                    + " coalesced=1 stale_ignored=1 retired=2\n");
            InstrumentationRegistry.getInstrumentation().sendStatus(0, result);
        } finally {
            releaseGet.countDown();
            LiveHttpsRelay remainder = currentRelay.get();
            if (remainder != null) remainder.close();
            held.shutdown();
            upstream.connectionPool().evictAll();
            singleton.compareAndSet(offline, prior);
            SharedPreferences.Editor restore = prefs.edit();
            for (String key : prefKeys) {
                Object saved = old.get(key);
                if (saved instanceof Boolean) restore.putBoolean(key, (Boolean) saved);
                else restore.remove(key);
            }
            restore.commit();
        }
    }

    private interface ActivityObservation<T> { T observe(PlayerActivity activity) throws Exception; }
    private interface ActivityAction { void run(PlayerActivity activity) throws Exception; }

    private static void onActivity(ActivityScenario<PlayerActivity> player, ActivityAction action) {
        player.onActivity(activity -> {
            try { action.run(activity); }
            catch (Exception e) { throw new AssertionError("PlayerActivity fixture operation failed", e); }
        });
    }

    private static void awaitActivity(ActivityScenario<PlayerActivity> player, String message,
                                      ActivityObservation<Boolean> ready) {
        long deadline = SystemClock.elapsedRealtime() + 12000L;
        AtomicReference<Boolean> observed = new AtomicReference<>(false);
        do {
            onActivity(player, activity -> observed.set(ready.observe(activity)));
            if (observed.get()) return;
            SystemClock.sleep(35);
        } while (SystemClock.elapsedRealtime() < deadline);
        fail(message);
    }

    private static void assertRevoked(String oldLocal) throws IOException {
        OkHttpClient loop = new OkHttpClient.Builder().proxy(Proxy.NO_PROXY)
                .retryOnConnectionFailure(false).callTimeout(2, TimeUnit.SECONDS).build();
        try (Response r = loop.newCall(new Request.Builder().url(oldLocal).build()).execute()) {
            assertEquals("retired capability unexpectedly remained usable", 404, r.code());
        } catch (ConnectException expected) {
            // The previous loopback listener closed and no process reused its port.
        } finally {
            loop.connectionPool().evictAll();
        }
    }

    private static Field field(Class<?> owner, String name) throws NoSuchFieldException {
        Field field = owner.getDeclaredField(name);
        field.setAccessible(true);
        return field;
    }

    private static Method method(Class<?> owner, String name, Class<?>... args) throws NoSuchMethodException {
        Method method = owner.getDeclaredMethod(name, args);
        method.setAccessible(true);
        return method;
    }

    private static OkHttpClient fixtureClient(Bundle args) throws Exception {
        String encodedCa = args.getString("relayFixtureCa");
        assertNotNull("pass ephemeral CA", encodedCa);
        X509Certificate ca = (X509Certificate) CertificateFactory.getInstance("X.509")
                .generateCertificate(new ByteArrayInputStream(Base64.decode(encodedCa, Base64.DEFAULT)));
        ca.checkValidity();
        assertTrue(ca.getBasicConstraints() >= 0);
        assertEquals("CN=QA-Live-Recovery-Ephemeral-CA", ca.getSubjectX500Principal().getName());

        return verifiedClient(ca);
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
