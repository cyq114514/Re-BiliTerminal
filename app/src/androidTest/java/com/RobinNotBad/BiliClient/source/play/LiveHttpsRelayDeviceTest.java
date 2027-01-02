package com.RobinNotBad.BiliClient.source.play;

import android.app.Activity;
import android.app.Dialog;
import android.app.Instrumentation;
import android.content.Context;
import android.graphics.Rect;
import android.util.DisplayMetrics;
import android.view.InputDevice;
import android.view.MotionEvent;
import android.view.View;
import android.view.ViewGroup;
import android.widget.ScrollView;
import android.widget.TextView;
import android.content.SharedPreferences;
import android.os.Bundle;
import android.os.SystemClock;
import android.util.Base64;
import androidx.lifecycle.Lifecycle;
import androidx.test.core.app.ActivityScenario;
import androidx.test.ext.junit.runners.AndroidJUnit4;
import androidx.test.platform.app.InstrumentationRegistry;
import com.RobinNotBad.BiliClient.R;
import com.RobinNotBad.BiliClient.activity.player.PlayerActivity;
import com.RobinNotBad.BiliClient.util.ScreenProfile;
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
import java.util.concurrent.ExecutorService;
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
        exerciseActivityRecovery(false, false);
    }

    @Test(timeout = 125000) public void manualResyncViaPhysicalMenu() throws Exception {
        String shape = InstrumentationRegistry.getArguments().getString("manualShape", "");
        assertTrue("manual lane requires square, native round, or forced 240 round fixture",
                "square".equals(shape) || "round".equals(shape) || "round240".equals(shape));
        if (!"square".equals(shape) || android.os.Build.VERSION.SDK_INT != 26) {
            exerciseActivityRecovery(true, !"square".equals(shape));
            return;
        }
        // API 26 can keep a removed dialog as the accessibility active window
        // when focus leaves and returns between two player traversals. Subscribe
        // before launch so WindowManager reports removals independently of traversal.
        WindowObserverReceipt receipt = new WindowObserverReceipt();
        try {
            android.app.UiAutomation automation = InstrumentationRegistry.getInstrumentation().getUiAutomation();
            android.accessibilityservice.AccessibilityServiceInfo info = automation.getServiceInfo();
            assertNotNull("manual window observer unavailable", info);
            int previous = info.flags;
            int requested = previous | android.accessibilityservice.AccessibilityServiceInfo.FLAG_RETRIEVE_INTERACTIVE_WINDOWS;
            receipt.prior = previous == requested ? "already_set" : "newly_requested";
            receipt.capability = (info.getCapabilities()
                    & android.accessibilityservice.AccessibilityServiceInfo.CAPABILITY_CAN_RETRIEVE_WINDOW_CONTENT) != 0
                    ? "present" : "absent";
            if (previous != requested) receipt.restore = "unverified";
            try (AutoCloseable restore = () -> {
                if (previous != requested) {
                    info.flags = previous;
                    automation.setServiceInfo(info);
                    assertEquals("manual interactive-windows flag not restored", previous, automation.getServiceInfo().flags);
                    receipt.restore = "verified";
                }
            }) {
                if (previous != requested) {
                    info.flags = requested;
                    automation.setServiceInfo(info);
                }
                assertEquals("manual interactive-windows flag readback mismatch", requested, automation.getServiceInfo().flags);
                receipt.readback = "verified";
                exerciseActivityRecovery(true, false);
            }
        } catch (Exception | Error failure) {
            // Failure evidence is local, fixed-category and cannot mask the
            // original physical assertion or its suppressed cleanup exception.
            attachWindowObserverReceipt(failure, receipt);
            throw failure;
        }
        // Only after the original exercise AND any required restoration pass.
        // A flag readback does not prove an actual WMS callback was delivered.
        reportWindowObserverReceipt(receipt);
    }

    private static final class WindowObserverReceipt {
        String prior = "unknown", capability = "unknown", readback = "unverified", restore = "not_applicable";
        String describe() {
            return "LIVE_RESYNC_WINDOW_OBSERVER profile=api26_square prior=" + prior
                    + " capability=" + capability + " flag_readback=" + readback + " restore=" + restore;
        }
    }

    private static void attachWindowObserverReceipt(Throwable failure, WindowObserverReceipt receipt) {
        try { failure.addSuppressed(new AssertionError(receipt.describe())); }
        catch (Throwable ignored) {} // never replace the primary failure
    }

    private static void reportWindowObserverReceipt(WindowObserverReceipt receipt) {
        try {
            Bundle result = new Bundle();
            result.putString("stream", "\n" + receipt.describe() + "\n");
            InstrumentationRegistry.getInstrumentation().sendStatus(0, result);
        } catch (Throwable ignored) {} // a missing receipt is unverified, not a fabricated result
    }

    private void exerciseActivityRecovery(boolean manual, boolean round) throws Exception {
        String trustedRoute = "https://" + HOST + "/entry/live.flv?sig=qa%2Broot";
        assertTrue("the injected current route must pass production allowlist",
                LiveHttpsRelay.supports(trustedRoute));
        OkHttpClient upstream = fixtureClient(InstrumentationRegistry.getArguments());
        HttpUrl fixtureRoute = HttpUrl.parse(trustedRoute).newBuilder().port(PORT).build();
        Context context = InstrumentationRegistry.getInstrumentation().getTargetContext();
        SharedPreferences prefs = context.getSharedPreferences("default", Context.MODE_PRIVATE);
        java.util.Map<String, ?> old = prefs.getAll();
        String[] prefKeys = manual
                ? new String[]{"player_display", "player_codec", "player_background", "player_autolandscape",
                    "ui_landscape", "dev_player_rotate_software", "player_audio_only", "player_ui_style",
                    "dpi", ScreenProfile.KEY_MODE, ScreenProfile.KEY_ROUND_ENABLED}
                : new String[]{"player_display", "player_codec", "player_background", "player_autolandscape",
                    "ui_landscape", "dev_player_rotate_software"};
        assertTrue(prefs.edit().putBoolean("player_display", true).putBoolean("player_codec", false)
                .putBoolean("player_background", true).putBoolean("player_autolandscape", false)
                .putBoolean("ui_landscape", false).putBoolean("dev_player_rotate_software", false).commit());
        if (manual) assertTrue(prefs.edit().putBoolean("player_audio_only", false)
                .putInt("player_ui_style", round ? 2 : 0).putFloat("dpi", round ? 1.8f : 1f)
                .putString(ScreenProfile.KEY_MODE, round ? ScreenProfile.MODE_NAME_ROUND : ScreenProfile.MODE_NAME_SQUARE)
                .putBoolean(ScreenProfile.KEY_ROUND_ENABLED, round).commit());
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
            int manualExpected = 0;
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
                if (manual) {
                    manualExpected = exerciseManualMenu(player, round, starts, currentRelay, first, activeIjk, render,
                            frames, videoUrl, trustedRoute, error);
                } else {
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
            }
            if (manual) {
                // Actual PLAYER_OPS barrier after ActivityScenario closed + main-thread
                // drain, followed by a further FIFO+main drain. This catches a queued
                // continuation that previously rebuilt the player after the exit.
                drainPlayerOps();
                assertEquals("a delayed confirmation after exit cannot open another route", manualExpected, starts.get());
            }
            assertRevoked(currentRelay.get().url());
            if (manual) verifyVodHidesManualEntry(context, round);
            Bundle result = new Bundle();
            result.putString("stream", manual
                    ? "\nLIVE_RECOVERY_QA lane=manual shape="
                        + InstrumentationRegistry.getArguments().getString("manualShape", "")
                        + " actual_touch=1 cancel_dismiss_race=1 background_closed=1 manual_replacements=1 old_capability_revoked=1 exit_drained=1 vod_hidden=1\n"
                    : "\nLIVE_RECOVERY_QA lane=activity exact_route=1 renders=2"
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
                else if (manual && saved instanceof Integer) restore.putInt(key, (Integer) saved);
                else if (manual && saved instanceof Float) restore.putFloat(key, (Float) saved);
                else if (manual && saved instanceof String) restore.putString(key, (String) saved);
                else restore.remove(key);
            }
            restore.commit();
        }
    }

    private static int exerciseManualMenu(ActivityScenario<PlayerActivity> player, boolean round,
            AtomicInteger starts, AtomicReference<LiveHttpsRelay> relays, LiveHttpsRelay first,
            Field activeIjk, Field render, Field frames, Field videoUrl, String route, Field error) throws Exception {
        RedTrace red = newRedTrace();
        try {
            return exerciseManualMenu(player, round, starts, relays, first, activeIjk, render, frames,
                    videoUrl, route, error, red);
        } catch (AssertionError failure) {
            // Attach only after the original assertion chose failure; never publish
            // via a second instrumentation IPC or replace the original throwable.
            attachRedFailure(failure, red);
            throw failure;
        }
    }

    private static int exerciseManualMenu(ActivityScenario<PlayerActivity> player, boolean round,
            AtomicInteger starts, AtomicReference<LiveHttpsRelay> relays, LiveHttpsRelay first,
            Field activeIjk, Field render, Field frames, Field videoUrl, String route, Field error,
            RedTrace red) throws Exception {
        AtomicReference<Object> original = new AtomicReference<>();
        AtomicReference<View> late = new AtomicReference<>();
        onActivity(player, a -> {
            assertGeometry(a, round);
            original.set(activeIjk.get(a));
            assertNotNull(original.get());
        });
        if (round) {
            // The new details action is separate from the confirmation. A saved
            // action on an already closed info modal must not create that modal.
            for (boolean cancel : new boolean[]{true, false}) {
                Dialog closedInfo = openRoundResyncInfo(player, red);
                onActivity(player, a -> {
                    View saved = action(closedInfo.getWindow().getDecorView(), "重连直播");
                    assertNotNull(saved);
                    if (cancel) closedInfo.cancel(); else closedInfo.dismiss();
                    saved.performClick();
                    Object confirmation = field(PlayerActivity.class,"liveResyncDialog").get(a);
                    assertTrue("closed details must not open a confirmation",
                            confirmation == null || !((Dialog) confirmation).isShowing());
                    assertSame(original.get(), activeIjk.get(a));
                    assertEquals(1, starts.get());
                });
            }
            // Back must cancel the separate confirmation without starting a native
            // replacement, and any queued old positive action must stay stale.
            Dialog backed = openManualResync(player, true, red);
            AtomicReference<View> backedAction = new AtomicReference<>();
            onActivity(player, a -> {
                backedAction.set(action(backed.getWindow().getDecorView(), "重连"));
                assertNotNull(backedAction.get());
            });
            awaitActivity(player,"back target must own focus",
                    a -> backed.isShowing() && backed.getWindow().getDecorView().hasWindowFocus());
            requireTargetAppWindow(red);
            InstrumentationRegistry.getInstrumentation().sendKeyDownUpSync(android.view.KeyEvent.KEYCODE_BACK);
            awaitActivity(player,"Back must close compact confirmation", a -> !backed.isShowing());
            onActivity(player, a -> {
                backedAction.get().performClick();
                assertSame(original.get(), activeIjk.get(a));
                assertEquals(1, starts.get());
            });
        }
        Dialog cancelled = openManualResync(player, round, red);
        onActivity(player, a -> {
            View confirm = action(cancelled.getWindow().getDecorView(), "重连");
            assertNotNull(confirm);
            cancelled.cancel();
            confirm.performClick(); // same UI turn, before posted OnCancel/OnDismiss listeners
            assertSame("cancelled modal must be unauthorized immediately", original.get(), activeIjk.get(a));
            assertSame(first, relays.get());
        });
        Dialog dismissed = openManualResync(player, round, red);
        onActivity(player, a -> {
            View confirm = action(dismissed.getWindow().getDecorView(), "重连");
            assertNotNull(confirm);
            dismissed.dismiss();
            confirm.performClick(); // programmatic dismiss/outside-dismiss equivalent
            assertSame("dismissed modal is already unauthorized", original.get(), activeIjk.get(a));
            assertEquals(1, starts.get());
            late.set(confirm);
        });

        // Real ActivityScenario lifecycle pause, not a direct call to the gate.
        // A resync-bearing modal must close even while background audio is allowed.
        Dialog backgrounded = openManualResync(player, round, red);
        AtomicReference<View> backgroundConfirm = new AtomicReference<>();
        onActivity(player, a -> backgroundConfirm.set(action(backgrounded.getWindow().getDecorView(), "重连")));
        assertNotNull(backgroundConfirm.get());
        player.moveToState(Lifecycle.State.STARTED);
        onActivity(player, a -> {
            assertFalse("onPause must close the resync-bearing dialog", backgrounded.isShowing());
            backgroundConfirm.get().performClick();
            assertEquals("backgrounded stale callback must not start a replacement", 1, starts.get());
        });
        player.moveToState(Lifecycle.State.RESUMED);
        // The existing Surface lifecycle is permitted to reopen the SAME live
        // route on foreground return; measure that baseline instead of silently
        // attributing its native instance to manual resync.
        awaitActivity(player, "live playback must recover foreground", a ->
                render.getBoolean(a) && field(PlayerActivity.class,"isPrepared").getBoolean(a)
                  && field(PlayerActivity.class,"isPlaying").getBoolean(a) && activeIjk.get(a)!=null
                  && !field(PlayerActivity.class,"liveReconnectPending").getBoolean(a)
                  && !field(PlayerActivity.class,"liveReconnectDeferred").getBoolean(a)
                  && !field(PlayerActivity.class,"livePausedForBackground").getBoolean(a)
                  && !field(PlayerActivity.class,"surfaceNeedsRebind").getBoolean(a)
                  && !field(PlayerActivity.class,"isBuffering").getBoolean(a));
        int baseline = starts.get();
        assertTrue("foreground recovered more than one replacement", baseline == 1 || baseline == 2);
        LiveHttpsRelay beforeManual = relays.get();
        if (beforeManual != first) assertRevoked(first.url());
        onActivity(player, a -> original.set(activeIjk.get(a)));

        Dialog confirmed = openManualResync(player, round, red);
        long[] beforeFrames = new long[1];
        AtomicReference<Object> routePolicy = new AtomicReference<>();
        AtomicInteger retries = new AtomicInteger();
        AtomicInteger quality = new AtomicInteger();
        onActivity(player, a -> {
            Object selection = field(PlayerActivity.class,"liveRouteAttempt").get(a);
            assertNotNull(selection);
            routePolicy.set(selection);
            retries.set(field(selection.getClass(),"retries").getInt(selection));
            quality.set(field(PlayerActivity.class,"currentQuality").getInt(a));
            late.get().performClick(); // superseded modal callback cannot replace the current player
            assertSame(original.get(), activeIjk.get(a));
            late.set(action(confirmed.getWindow().getDecorView(), "重连"));
            assertNotNull(late.get());
            beforeFrames[0] = frames.getLong(a);
        });
        tapDialogAction(player, confirmed, "重连", round, red);
        onActivity(player, a -> late.get().performClick()); // repeated, queued confirmation
        awaitActivity(player, "one manual replacement never rendered", a ->
                starts.get() == baseline + 1 && render.getBoolean(a) && frames.getLong(a) >= beforeFrames[0] + 2);
        assertNotSame(beforeManual, relays.get());
        assertRevoked(beforeManual.url());
        onActivity(player, a -> {
            assertNotSame("native owner was not replaced", original.get(), activeIjk.get(a));
            assertEquals(route, videoUrl.get(a));
            Object selection = field(PlayerActivity.class,"liveRouteAttempt").get(a);
            assertSame("live route retry policy must not be reset",routePolicy.get(),selection);
            assertEquals(retries.get(),field(selection.getClass(),"retries").getInt(selection));
            assertEquals(quality.get(),field(PlayerActivity.class,"currentQuality").getInt(a));
            assertFalse(error.getBoolean(a));
            assertEquals(baseline + 1, starts.get());
        });

        // A fresh, current modal is eligible, but immediately exiting in its callback
        // turn must suppress the FIFO release continuation. The successful touch above
        // exercises the real UI delivery; this saved callback injects the exit race.
        Dialog exiting = openManualResync(player, round, red);
        onActivity(player, a -> {
            View confirm = action(exiting.getWindow().getDecorView(), "重连");
            assertNotNull(confirm);
            confirm.performClick();
            assertNull("reconnect must detach old native owner synchronously", activeIjk.get(a));
            a.finish();
        });
        return baseline + 1;
    }

    private static void assertGeometry(Activity a, boolean round) {
        DisplayMetrics physical = new DisplayMetrics();
        a.getWindowManager().getDefaultDisplay().getRealMetrics(physical);
        boolean forced240 = "round240".equals(InstrumentationRegistry.getArguments().getString("manualShape", ""));
        if (!round) {
            assertEquals("actual square test display width", 240, physical.widthPixels);
            assertEquals("actual square test display height", 240, physical.heightPixels);
        } else if (forced240) {
            assertEquals("actual forced-round test display width", 240, physical.widthPixels);
            assertEquals("actual forced-round test display height", 240, physical.heightPixels);
            assertEquals("actual forced-round density", 160, physical.densityDpi);
        } else {
            assertTrue("native round display profile",
                    android.os.Build.VERSION.SDK_INT >= 23 && a.getResources().getConfiguration().isScreenRound());
            assertTrue(ScreenProfile.isRoundScreen(a));
        }
        assertEquals("actual player shape", round, ScreenProfile.isRoundUi(a));
        float ratio = a.getResources().getDisplayMetrics().density / physical.density;
        assertEquals("effective player UI zoom", round ? 1.8f : 1f, ratio, .04f);
    }

    private static Dialog openRoundResyncInfo(ActivityScenario<PlayerActivity> scenario, RedTrace red) throws Exception {
        Field hud = field(PlayerActivity.class, "qookieHud");
        Field details = field(PlayerActivity.class, "liveResyncInfoDialog");
        Method showControls = method(PlayerActivity.class, "showcon");
        onActivity(scenario, a -> showControls.invoke(a));
        tapMeasured(scenario, a -> {
            Object view = hud.get(a);
            assertNotNull("real qookie live HUD absent", view);
            return (View) field(view.getClass(), "btnPlusTop").get(view);
        }, true, "live round info", red);
        AtomicReference<Dialog> result = new AtomicReference<>();
        awaitActivity(scenario, "physical info action did not open details", a -> {
            Object d = details.get(a);
            if (!(d instanceof Dialog) || !((Dialog) d).isShowing()) return false;
            result.set((Dialog) d);
            return true;
        });
        onActivity(scenario, a -> {
            View root = result.get().getWindow().getDecorView();
            View bar = root.findViewById(R.id.dialog_buttons);
            View custom = root.findViewById(R.id.dialog_custom);
            assertNotNull(bar);
            View reconnect = action(root, "重连直播");
            assertNotNull("details reconnect action missing", reconnect);
            assertTrue("reconnect belongs to the actual details action bar", descendant(reconnect, bar));
            assertNotNull(custom);
            assertTrue(custom instanceof ViewGroup);
            ViewGroup body = (ViewGroup) custom.getParent();
            // Either a visible fixed bar, or a scrolling bar BEFORE the long
            // original details. The old 1710px tail-of-content action fails this.
            if (bar.getParent() == body) {
                assertTrue("scrolling reconnect must precede long details",
                        body.indexOfChild(bar) < body.indexOfChild(custom));
            } else {
                assertFalse("fixed bar must not be inside the details", descendant(bar, custom));
            }
            ViewGroup rows = (ViewGroup) ((ViewGroup) custom).getChildAt(0);
            String[] prefixes = {"标题：", "UP主 ID：", "BV号：", "AV号：", "CID：",
                    "时长：", "清晰度：", "画质值(qn)："};
            assertEquals("all original live detail rows retained", prefixes.length, rows.getChildCount());
            for (int i=0; i<prefixes.length; i++) {
                TextView row = (TextView) rows.getChildAt(i);
                assertTrue("original detail order", row.getText().toString().startsWith(prefixes[i]));
                assertTrue("original detail still individually copyable", row.isLongClickable());
            }
        });
        return result.get();
    }

    private static Dialog openManualResync(ActivityScenario<PlayerActivity> scenario, boolean round, RedTrace red) throws Exception {
        Field dialog = field(PlayerActivity.class, "liveResyncDialog");
        if (round) {
            Dialog info = openRoundResyncInfo(scenario, red);
            Field active = field(PlayerActivity.class,"ijkPlayer");
            Field generation = field(PlayerActivity.class,"retirementGeneration");
            AtomicReference<Object> before = new AtomicReference<>();
            long[] wasGeneration = new long[1];
            AtomicReference<View> savedAction = new AtomicReference<>();
            onActivity(scenario, a -> {
                before.set(active.get(a));
                wasGeneration[0] = generation.getLong(a);
                savedAction.set(action(info.getWindow().getDecorView(), "重连直播"));
                assertNotNull(savedAction.get());
            });
            // Real measured touch, same nine swipes/physical gates as before.
            tapDialogAction(scenario, info, "重连直播", true, red);
            awaitActivity(scenario, "physical details action did not open separate confirmation", a ->
                    dialog.get(a) instanceof Dialog && ((Dialog) dialog.get(a)).isShowing());
            onActivity(scenario, a -> {
                Dialog current = (Dialog) dialog.get(a);
                assertFalse("old details must close before confirmation", info.isShowing());
                assertNull(field(PlayerActivity.class,"liveResyncInfoDialog").get(a));
                assertSame(current, field(PlayerActivity.class,"qookieOpenDialog").get(a));
                savedAction.get().performClick(); // obsolete info action cannot replace new modal
                assertSame(current, dialog.get(a));
                assertTrue(current.isShowing());
                assertSame("opening confirmation must not replace native owner", before.get(), active.get(a));
                assertEquals("opening confirmation must not retire player", wasGeneration[0], generation.getLong(a));
            });
        } else {
            Method showControls = method(PlayerActivity.class, "showcon");
            onActivity(scenario, a -> showControls.invoke(a));
            AtomicReference<Boolean> shown = new AtomicReference<>(false);
            onActivity(scenario, a -> shown.set(a.findViewById(R.id.right_second).isShown()));
            if (!shown.get()) tapMeasured(scenario, a -> a.findViewById(R.id.menu_btn), round, "live more", red);
            tapMeasured(scenario, a -> {
                assertEquals("ordinary jump stays hidden", View.GONE,
                        a.findViewById(R.id.jump_time_btn).getVisibility());
                return a.findViewById(R.id.live_reconnect_btn);
            }, round, "live reconnect", red);
        }
        AtomicReference<Dialog> result = new AtomicReference<>();
        awaitActivity(scenario, "physical menu action did not open confirmation", a -> {
            Object d = dialog.get(a);
            if (!(d instanceof Dialog) || !((Dialog) d).isShowing()) return false;
            result.set((Dialog) d);
            return true;
        });
        return result.get();
    }

    private static void tapDialogAction(ActivityScenario<PlayerActivity> scenario, Dialog dialog,
                                        String label, boolean round, RedTrace red) throws Exception {
        // AdaptiveDialog may place these original buttons in the message scroll.
        // Only that exact dialog's visible physical viewport licenses a real swipe.
        awaitActivity(scenario, "live confirmation never owned focus",
                a -> dialog.isShowing() && dialog.getWindow().getDecorView().hasWindowFocus());
        for (int step = 0; step < 9; step++) {
            RedStep sample = redStep(red, step, label);
            AtomicReference<Rect> target = new AtomicReference<>();
            AtomicReference<Rect> scroll = new AtomicReference<>();
            AtomicReference<Boolean> down = new AtomicReference<>();
            onActivity(scenario, a -> {
                assertTrue("confirmation no longer showing", dialog.isShowing());
                View root = dialog.getWindow().getDecorView();
                assertTrue("confirmation window not focused", root.hasWindowFocus());
                View action = action(root, label);
                assertNotNull("confirmation action missing", action);
                target.set(safeTarget(a, action, round, sample == null ? null : sample.target));
                View v = root.findViewById(R.id.dialog_scroll);
                // The next EXISTING loop callback observes the previous gesture.
                // No extra ActivityScenario callbacks or waits are introduced.
                redScroll(red, sample, v);
                if (target.get() == null && v instanceof ScrollView && descendant(action, v)) {
                    if (sample != null) sample.targetInScroll = "true";
                    Rect r = screenRect(v);
                    DisplayMetrics m = real(a);
                    int left = m.widthPixels / 2 - Math.min(m.widthPixels,m.heightPixels) / 5;
                    int right = m.widthPixels / 2 + Math.min(m.widthPixels,m.heightPixels) / 5;
                    int top = m.heightPixels / 2 - Math.min(m.widthPixels,m.heightPixels) / 4;
                    int bottom = m.heightPixels / 2 + Math.min(m.widthPixels,m.heightPixels) / 4;
                    if (r.intersect(left, top, right, bottom) && r.height() > 32) {
                        int[] location = new int[2]; action.getLocationOnScreen(location);
                        down.set(location[1] + action.getHeight()/2 > r.centerY());
                        scroll.set(r);
                    }
                } else if (sample != null && target.get() == null) {
                    sample.targetInScroll = "false";
                }
            });
            if (target.get() != null) {
                tapMeasured(scenario, a -> action(dialog.getWindow().getDecorView(), label), round, "重连直播".equals(label) ? "details reconnect" : "confirm " + label, red);
                return;
            }
            Rect r = scroll.get();
            assertNotNull("button outside safe target and not in its physical scroll viewport", r);
            int from = down.get() ? r.bottom-5 : r.top+5;
            int to = down.get() ? r.top+5 : r.bottom-5;
            requireTargetAppWindow(red);
            if (sample != null) {
                sample.stroke = r;
                sample.from = from;
                sample.to = to;
            }
            touch(r.centerX(), from, r.centerX(), to, true);
            if (sample != null) sample.swiped = true;
            SystemClock.sleep(160);
        }
        fail("confirm action did not enter a safe physical touch target");
    }

    private static boolean descendant(View child, View ancestor) {
        for (android.view.ViewParent parent = child.getParent(); parent instanceof View; parent = parent.getParent())
            if (parent == ancestor) return true;
        return false;
    }

    private static View action(View view, String text) {
        if (view instanceof TextView && view.isClickable() && text.contentEquals(((TextView) view).getText()))
            return view;
        if (view instanceof ViewGroup) for (int i=0; i<((ViewGroup)view).getChildCount(); i++) {
            View child = action(((ViewGroup)view).getChildAt(i),text);
            if (child != null) return child;
        }
        return null;
    }

    private static DisplayMetrics real(Activity a) {
        DisplayMetrics m = new DisplayMetrics();
        a.getWindowManager().getDefaultDisplay().getRealMetrics(m);
        return m;
    }

    private static Rect screenRect(View v) {
        Rect r = new Rect();
        if (v != null && v.isShown() && v.getGlobalVisibleRect(r)) {
            int[] root = new int[2];
            v.getRootView().getLocationOnScreen(root);
            r.offset(root[0],root[1]);
        } else r.setEmpty();
        return r;
    }

    private static Rect safeTarget(Activity a, View v, boolean round, RedTarget sample) {
        // Same short-circuit predicate and evaluation order as the original;
        // recording the first rejected condition costs no extra Android query.
        if (v == null) return redRejectedView(sample, "missing");
        if (!v.isAttachedToWindow()) return redRejectedView(sample, "detached");
        if (!v.hasWindowFocus()) return redRejectedView(sample, "unfocused");
        if (!v.isClickable()) return redRejectedView(sample, "not_clickable");
        if (!v.isEnabled()) return redRejectedView(sample, "disabled");
        if (v.getAlpha() < .8f) return redRejectedView(sample, "alpha");
        if (v.isLayoutRequested()) return redRejectedView(sample, "layout_pending");
        Rect clip = screenRect(v);
        int[] xy = new int[2]; v.getLocationOnScreen(xy);
        if (clip.width() < 20 || clip.height() < 20)
            return redTarget(sample, "clip_small", clip, null, xy, -1, -1, null, null);
        // Hit the actual button center; a 16px safe touch patch must be visible.
        int width = v.getWidth(), height = v.getHeight();
        int x = xy[0] + width/2, y = xy[1] + height/2;
        Rect hit = new Rect(x-8,y-8,x+8,y+8);
        DisplayMetrics m = real(a);
        if (!clip.contains(hit))
            return redTarget(sample, "clipped_center", clip, hit, xy, width, height, m, null);
        if (!new Rect(2,2,m.widthPixels-2,m.heightPixels-2).contains(hit))
            return redTarget(sample, "display_edge", clip, hit, xy, width, height, m, null);
        if (round) {
            double radius = Math.min(m.widthPixels,m.heightPixels)/2.0 - 2;
            for (int px : new int[]{hit.left,hit.right}) for (int py : new int[]{hit.top,hit.bottom})
                if (Math.hypot(px-m.widthPixels/2.0,py-m.heightPixels/2.0)>radius)
                    return redTarget(sample, "circle", clip, hit, xy, width, height, m, null);
        }
        return redTarget(sample, "accepted", clip, hit, xy, width, height, m, hit);
    }

    private static void tapMeasured(ActivityScenario<PlayerActivity> scenario, ActivityObservation<View> view,
                                    boolean round, String name, RedTrace red) throws Exception {
        AtomicReference<Rect> hit = new AtomicReference<>();
        RedTarget sample = redTap(red, name);
        awaitActivity(scenario, "no safe measured physical target: " + name, a -> {
            hit.set(safeTarget(a, view.observe(a), round, sample)); return hit.get()!=null;
        });
        Rect exact = hit.get();
        // Recheck that the same target remains at the same screen location immediately
        // before dispatching real MotionEvents; no performClick for the happy path.
        requireTargetAppWindow(red);
        onActivity(scenario, a -> assertEquals("target moved before physical tap: "+name,
                exact, safeTarget(a,view.observe(a),round,sample)));
        touch(exact.centerX(),exact.centerY(),exact.centerX(),exact.centerY(),false);
    }

    private static void requireTargetAppWindow(RedTrace red) {
        Instrumentation inst = InstrumentationRegistry.getInstrumentation();
        resetRedWindow(red);
        long deadline = SystemClock.uptimeMillis()+1500;
        do {
            android.view.accessibility.AccessibilityNodeInfo root = inst.getUiAutomation().getRootInActiveWindow();
            if (root != null) try {
                // Same evaluation order, equality and null-package behavior as
                // before. Only classify values the real gate already obtained.
                String expected = inst.getTargetContext().getPackageName();
                CharSequence observed = root.getPackageName();
                if (expected.contentEquals(observed)) {
                    if (red != null) red.windowVerified = true;
                    return;
                }
                redMiss(red, observed, expected);
            } finally { root.recycle(); }
            else if (red != null) red.windowAbsent++;
            SystemClock.sleep(40);
        } while (SystemClock.uptimeMillis() < deadline);
        fail("physical input requires the target app's active window");
    }

    // Only fixed-size observations of the synthetic manual lane. No UI content,
    // window IDs, tokens, packages, arbitrary exception messages or raw dumps.
    private static final class RedTarget {
        String decision = "unobserved";
        Rect clip, hit;
        int[] xy;
        int width = -1, height = -1;
        DisplayMetrics display;
        String describe() {
            return " decision=" + decision + " clip=" + redRect(clip) + " hit=" + redRect(hit)
                    + " origin=" + (xy == null ? "none" : xy[0] + "," + xy[1])
                    + " size=" + width + "x" + height + " display=" + (display == null ? "none" : display.widthPixels + "x" + display.heightPixels);
        }
    }

    private static final class RedStep {
        final int index;
        final RedTarget target = new RedTarget();
        int y = Integer.MIN_VALUE, delta = Integer.MIN_VALUE, viewportH = -1, childH = -1;
        String targetInScroll = "UNOBSERVED";
        boolean swiped;
        View scrollOwner; // identity comparison only, never serialized
        Rect stroke;
        int from, to;
        RedStep(int index) { this.index = index; }
        String describe() {
            return "step=" + index + target.describe() + " inScroll=" + targetInScroll
                    + " y=" + redNumber(y) + " viewportH=" + viewportH + " childH=" + childH
                    + " strokeViewport=" + redRect(stroke)
                    + " from=" + from + " to=" + to + " swiped=" + swiped
                    + " nextObservedDelta=" + redNumber(delta);
        }
    }

    private static final class RedTrace {
        final RedStep[] steps = new RedStep[9];
        String action = "unobserved";
        RedTarget tap;
        int windowSystem, windowOther, windowAbsent;
        boolean windowVerified;
        String describe() {
            StringBuilder out = new StringBuilder("action=").append(action);
            if (tap != null) out.append(tap.describe());
            out.append("\nLIVE_RESYNC_RED active_gate verified=").append(windowVerified)
                    .append(" system=").append(windowSystem).append(" other=").append(windowOther)
                    .append(" none=").append(windowAbsent);
            for (RedStep step : steps)
                if (step != null) out.append("\nLIVE_RESYNC_RED ").append(step.describe());
            return out.toString();
        }
    }

    private static RedTrace newRedTrace() {
        try { return new RedTrace(); } catch (Throwable ignored) { return null; }
    }

    private static RedStep redStep(RedTrace red, int index, String label) {
        if (red == null) return null;
        try {
            red.action = "重连直播".equals(label) ? "dialog_details_action_scroll" : "dialog_confirmation_scroll";
            if (index == 0) {
                red.tap = null;
                java.util.Arrays.fill(red.steps, null);
            }
            RedStep step = new RedStep(index);
            red.steps[index] = step;
            return step;
        } catch (Throwable ignored) { return null; }
    }

    private static RedTarget redTap(RedTrace red, String name) {
        if (red == null) return null;
        try {
            // name comes only from the fixed, synthetic manual-menu calls.
            red.action = name;
            red.tap = new RedTarget();
            return red.tap;
        } catch (Throwable ignored) { return null; }
    }

    private static Rect redRejectedView(RedTarget sample, String decision) {
        return redTarget(sample, decision, null, null, null, -1, -1, null, null);
    }

    private static Rect redTarget(RedTarget sample, String decision, Rect clip, Rect hit, int[] xy,
                                  int width, int height, DisplayMetrics display, Rect originalResult) {
        if (sample != null) try {
            // Inputs are the already-computed safety predicate values, never
            // another getGlobalVisibleRect, getRealMetrics or focus query.
            sample.decision = decision; sample.clip = clip; sample.hit = hit;
            sample.xy = xy; sample.width = width; sample.height = height; sample.display = display;
        } catch (Throwable ignored) {}
        return originalResult;
    }

    private static void redScroll(RedTrace red, RedStep sample, View view) {
        if (red == null || sample == null || !(view instanceof ScrollView)) return;
        try {
            ScrollView scroll = (ScrollView) view;
            sample.y = scroll.getScrollY();
            sample.scrollOwner = scroll;
            if (sample.index > 0) {
                RedStep prior = red.steps[sample.index - 1];
                if (prior != null && prior.swiped && prior.scrollOwner == scroll && prior.y != Integer.MIN_VALUE)
                    prior.delta = sample.y - prior.y;
            }
            sample.viewportH = scroll.getHeight();
            sample.childH = scroll.getChildCount() == 0 ? -1 : scroll.getChildAt(0).getHeight();
        } catch (Throwable ignored) {}
    }

    private static String redNumber(int n) { return n == Integer.MIN_VALUE ? "UNOBSERVED" : Integer.toString(n); }
    private static String redRect(Rect r) {
        return r == null ? "none" : r.left + "," + r.top + "," + r.right + "," + r.bottom;
    }
    private static void resetRedWindow(RedTrace red) {
        if (red != null) {
            red.windowSystem = red.windowOther = red.windowAbsent = 0;
            red.windowVerified = false;
        }
    }
    private static String redPackage(CharSequence observed, String expected) {
        if (observed == null) return "none";
        if (expected.contentEquals(observed)) return "app";
        return "android".contentEquals(observed) || "com.android.systemui".contentEquals(observed)
                ? "system" : "other";
    }
    private static void redMiss(RedTrace red, CharSequence observed, String expected) {
        if (red != null) try {
            String category = redPackage(observed, expected);
            if ("none".equals(category)) red.windowAbsent++;
            else if ("system".equals(category)) red.windowSystem++;
            else red.windowOther++;
        } catch (Throwable ignored) {}
    }

    private interface RedPermit { boolean active(); }
    private interface RedRead { String read(RedPermit permit) throws Exception; }

    private static final class RedProbeState implements RedPermit {
        final long deadline;
        boolean open = true;
        String result;
        RedProbeState(long deadline) { this.deadline = deadline; }
        public synchronized boolean active() {
            return open && System.nanoTime() - deadline < 0;
        }
        synchronized void finish(String value) {
            if (active()) result = "app".equals(value) || "system".equals(value)
                    || "none".equals(value) || "other".equals(value) ? value : "unknown";
        }
        synchronized String close(boolean completed) {
            open = false;
            return completed && result != null ? result : "unknown";
        }
    }

    /** Caller owns publication. A blocked Android IPC may outlive the cap but
     * cannot start a subsequent observation or publish any late result. */
    private static String boundedRedProbe(RedRead read, long millis) {
        RedProbeState state = new RedProbeState(System.nanoTime() + TimeUnit.MILLISECONDS.toNanos(millis));
        CountDownLatch done = new CountDownLatch(1);
        Thread worker = null;
        boolean completed = false;
        String value;
        try {
            worker = new Thread(() -> {
                try { if (state.active()) state.finish(read.read(state)); }
                catch (Throwable ignored) {}
                finally { done.countDown(); }
            }, "live-resync-red-owner");
            worker.setDaemon(true);
            worker.start();
            long remaining = state.deadline - System.nanoTime();
            if (remaining > 0) completed = done.await(remaining, TimeUnit.NANOSECONDS);
        } catch (InterruptedException ignored) { Thread.currentThread().interrupt(); }
        catch (Throwable ignored) {}
        finally {
            // Seal before attempting cancellation; never join the daemon.
            value = state.close(completed);
            try { if (worker != null) worker.interrupt(); } catch (Throwable ignored) {}
        }
        return value;
    }

    private static String redActiveOwner(RedPermit permit) {
        if (!permit.active()) return "unknown";
        Instrumentation inst = InstrumentationRegistry.getInstrumentation();
        if (!permit.active()) return "unknown";
        String expected = inst.getTargetContext().getPackageName();
        if (!permit.active()) return "unknown";
        android.app.UiAutomation automation = inst.getUiAutomation();
        if (!permit.active()) return "unknown";
        android.view.accessibility.AccessibilityNodeInfo root = automation.getRootInActiveWindow();
        if (root == null) return permit.active() ? "none" : "unknown";
        try {
            if (!permit.active()) return "unknown";
            return redPackage(root.getPackageName(), expected);
        } finally { root.recycle(); } // dispose the already-returned local object only
    }

    private static void attachRedFailure(AssertionError failure, RedTrace red) {
        try {
            attachRedFailure(failure, red == null ? "geometry=unknown" : red.describe(),
                    LiveHttpsRelayDeviceTest::redActiveOwner, 450L);
        } catch (Throwable ignored) {} // the original assertion always wins
    }

    private static void attachRedFailure(AssertionError failure, String rows, RedRead read, long millis) {
        try {
            String owner = boundedRedProbe(read, millis);
            // Standard JUnit failure trace prints suppressed exceptions. No
            // extra sendStatus/binder call, no late worker-side publication.
            failure.addSuppressed(new AssertionError("LIVE_RESYNC_RED " + rows
                    + "\nLIVE_RESYNC_RED post_failure_active_owner=" + owner));
        } catch (Throwable ignored) {}
    }

    private static void touch(int x,int y,int tx,int ty,boolean swipe) {
        Instrumentation inst = InstrumentationRegistry.getInstrumentation();
        long down = SystemClock.uptimeMillis();
        pointer(inst,down,MotionEvent.ACTION_DOWN,x,y);
        try {
            if (swipe) for(int i=1;i<=8;i++){
                SystemClock.sleep(22);
                pointer(inst,down,MotionEvent.ACTION_MOVE,x+(tx-x)*i/8,y+(ty-y)*i/8);
            } else SystemClock.sleep(35);
        } finally { pointer(inst,down,MotionEvent.ACTION_UP,tx,ty); }
    }

    private static void pointer(Instrumentation inst,long down,int action,int x,int y) {
        MotionEvent e = MotionEvent.obtain(down,SystemClock.uptimeMillis(),action,x,y,0);
        e.setSource(InputDevice.SOURCE_TOUCHSCREEN);
        try { inst.sendPointerSync(e); } finally { e.recycle(); }
    }

    private static void drainPlayerOps() throws Exception {
        ExecutorService ops = (ExecutorService)field(PlayerActivity.class,"PLAYER_OPS").get(null);
        Instrumentation inst = InstrumentationRegistry.getInstrumentation();
        for (int i=0;i<2;i++) {
            ops.submit(()->{}).get(8,TimeUnit.SECONDS);
            inst.runOnMainSync(()->{});
        }
    }

    private static void verifyVodHidesManualEntry(Context context, boolean round) throws Exception {
        java.io.File file = new java.io.File(context.getFilesDir(),"live-resync-vod.mp4");
        assertTrue("missing synthetic ordinary VOD fixture",file.isFile());
        PlayerData vod = new PlayerData(PlayerData.TYPE_LOCAL);
        vod.videoUrl = file.getAbsolutePath(); vod.title="Offline VOD control";
        try (ActivityScenario<PlayerActivity> page = ActivityScenario.launch(PlayerApi.jumpToPlayer(vod,true))) {
            awaitActivity(page, "synthetic ordinary VOD never rendered",
                    a -> field(PlayerActivity.class,"hasRenderedVideo").getBoolean(a));
            onActivity(page,a->{
                assertFalse(field(PlayerActivity.class,"isLiveMode").getBoolean(a));
                assertNull(field(PlayerActivity.class,"liveRouteAttempt").get(a));
                assertNull(field(PlayerActivity.class,"liveRelay").get(a));
                assertEquals("VOD must never expose live menu",View.GONE,
                        a.findViewById(R.id.live_reconnect_btn).getVisibility());
                Method eligible = method(PlayerActivity.class,"canManuallyResyncLive");
                assertEquals(false,eligible.invoke(a));
            });
            if (round) {
                // Open the same Qookie detail via the actual UI button and prove no
                // live resync action was injected into a VOD information dialog.
                onActivity(page,a->method(PlayerActivity.class,"showcon").invoke(a));
                // VOD can bind any action to plusTop, so use its actual info menu,
                // independent of a user's custom plus assignment.
                prefsIndependentVodInfo(page);
            }
        }
        drainPlayerOps();
    }

    private static void prefsIndependentVodInfo(ActivityScenario<PlayerActivity> page) throws Exception {
        Field open=field(PlayerActivity.class,"qookieOpenDialog");
        onActivity(page,a->{
            // Invoke the existing detail route; it is a negative action/availability
            // assertion, not claimed to be a physical tap.
            method(PlayerActivity.class,"qookieTogglePopup",int.class).invoke(a,
                    field(PlayerActivity.class,"POPUP_INFO").getInt(null));
            Dialog d=(Dialog)open.get(a); assertNotNull(d);
            assertNull("VOD detail must not have a live resync action",action(d.getWindow().getDecorView(),"重连"));
            assertNull("VOD detail must not have the new live-only entry",action(d.getWindow().getDecorView(),"重连直播"));
            d.dismiss();
        });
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
        assertEquals("explicit, runner-verified guest-loopback fixture transport",
                "guest-loopback-18753", args.getString("relayFixtureTransport"));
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
                    // Exact adb reverse endpoint. The URL host / SNI / TLS verifier
                    // remain HOST; no other DNS name or guest network path is allowed.
                    return Collections.singletonList(InetAddress.getByAddress(new byte[]{127, 0, 0, 1}));
                }).build();
    }
}
