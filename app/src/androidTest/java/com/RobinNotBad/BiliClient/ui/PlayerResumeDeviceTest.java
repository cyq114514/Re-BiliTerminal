package com.RobinNotBad.BiliClient.ui;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertTrue;
import static org.junit.Assert.fail;

import android.app.Activity;
import android.app.Instrumentation;
import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.graphics.Color;
import android.os.Build;
import android.os.Handler;
import android.os.Looper;
import android.os.SystemClock;
import android.view.PixelCopy;
import android.view.SurfaceView;
import android.view.TextureView;
import android.view.View;
import android.widget.TextView;
import androidx.lifecycle.Lifecycle;
import androidx.recyclerview.widget.RecyclerView;
import androidx.test.core.app.ActivityScenario;
import androidx.test.ext.junit.runners.AndroidJUnit4;
import androidx.test.platform.app.InstrumentationRegistry;
import androidx.test.uiautomator.By;
import androidx.test.uiautomator.Configurator;
import androidx.test.uiautomator.UiDevice;
import androidx.test.uiautomator.UiObject2;
import androidx.test.uiautomator.Until;
import com.RobinNotBad.BiliClient.R;
import com.RobinNotBad.BiliClient.util.IjkBackend;
import com.RobinNotBad.BiliClient.activity.player.PlayerActivity;
import com.RobinNotBad.BiliClient.activity.video.JumpToPlayerActivity;
import com.RobinNotBad.BiliClient.activity.video.WatchLaterQueue;
import com.RobinNotBad.BiliClient.api.PlaybackQualityInventory;
import com.RobinNotBad.BiliClient.model.PlayerData;
import com.RobinNotBad.BiliClient.util.NetWorkUtil;
import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import org.junit.After;
import org.junit.Before;
import org.junit.Test;
import org.junit.runner.RunWith;
import okhttp3.MediaType;
import okhttp3.OkHttpClient;
import okhttp3.Protocol;
import okhttp3.Response;
import okhttp3.ResponseBody;
import org.json.JSONObject;

@RunWith(AndroidJUnit4.class)
public class PlayerResumeDeviceTest {
    private static final String[] KEYS = {
            "player_display", "player_codec", "player_background", "player_local_resume",
            "player_autolandscape", "ui_landscape", "dev_player_rotate_software", "player_loop"
    };
    private Context context;
    private SharedPreferences prefs;
    private java.util.Map<String, ?> previous;

    @Before public void setUp() {
        context = InstrumentationRegistry.getInstrumentation().getTargetContext();
        prefs = context.getSharedPreferences("default", Context.MODE_PRIVATE);
        previous = prefs.getAll();
        assertTrue(prefs.edit().putBoolean("player_display", true)
                .putBoolean("player_codec", false).putBoolean("player_background", true)
                .putBoolean("player_local_resume", false).putBoolean("player_autolandscape", false)
                .putBoolean("ui_landscape", false).putBoolean("dev_player_rotate_software", false)
                .commit());
    }

    @After public void restorePreferences() {
        SharedPreferences.Editor editor = prefs.edit();
        for (String key : KEYS) {
            Object value = previous.get(key);
            if (value instanceof Boolean) editor.putBoolean(key, (Boolean) value);
            else editor.remove(key);
        }
        editor.commit();
    }

    /** Exercise the built-in live intent, real -10000 callbacks, retirement and IJK rendering.
     * Only the test's loopback allowlist is injected; the release trust gate stays unchanged. */
    @Test(timeout = 60000) public void twoRejectedFlvMirrorsFallBackToRenderedHls() throws Exception {
        okhttp3.mockwebserver.MockWebServer server = new okhttp3.mockwebserver.MockWebServer();
        CountDownLatch releaseFirst = new CountDownLatch(1), firstGet = new CountDownLatch(1);
        AtomicInteger first = new AtomicInteger(), second = new AtomicInteger(), playlist = new AtomicInteger(), ts = new AtomicInteger();
        File segment = new File(context.getFilesDir(), "live-route.ts");
        assertTrue("missing generated segment", segment.length() > 0);
        try {
            server.setDispatcher(new okhttp3.mockwebserver.Dispatcher() {
                @Override public okhttp3.mockwebserver.MockResponse dispatch(okhttp3.mockwebserver.RecordedRequest req)
                        throws InterruptedException {
                    okhttp3.mockwebserver.MockResponse reply = new okhttp3.mockwebserver.MockResponse();
                    if ("/a.flv".equals(req.getPath())) {
                        first.incrementAndGet(); firstGet.countDown();
                        if (!releaseFirst.await(10, TimeUnit.SECONDS)) return reply.setResponseCode(503);
                        return reply.setResponseCode(403);
                    }
                    if ("/b.flv".equals(req.getPath())) { second.incrementAndGet(); return reply.setResponseCode(403); }
                    if ("/index.m3u8".equals(req.getPath())) {
                        playlist.incrementAndGet();
                        return reply.setHeader("Content-Type", "application/vnd.apple.mpegurl")
                                .setBody("#EXTM3U\n#EXT-X-VERSION:3\n#EXT-X-TARGETDURATION:6\n#EXT-X-MEDIA-SEQUENCE:0\n"
                                        + "#EXTINF:6.0,\n/video.ts\n#EXT-X-ENDLIST\n");
                    }
                    if ("/video.ts".equals(req.getPath())) {
                        ts.incrementAndGet();
                        try (FileInputStream in = new FileInputStream(segment)) {
                            okio.Buffer data = new okio.Buffer(); data.readFrom(in);
                            return reply.setHeader("Content-Type", "video/mp2t").setBody(data);
                        } catch (IOException e) { return reply.setResponseCode(500); }
                    }
                    return reply.setResponseCode(404);
                }
            });
            server.start(java.net.InetAddress.getByName("127.0.0.1"), 0);
            java.util.ArrayList<String> routes = new java.util.ArrayList<>();
            for (String path : new String[]{"/a.flv", "/b.flv", "/index.m3u8"}) routes.add(server.url(path).toString());
            PlayerData data = new PlayerData(PlayerData.TYPE_LIVE);
            data.videoUrl = routes.get(0); data.videoUrls = routes; data.title = "离线直播备用线路";
            Intent launch = com.RobinNotBad.BiliClient.api.PlayerApi.jumpToPlayer(data, true);
            try (ActivityScenario<PlayerActivity> player = ActivityScenario.launch(launch)) {
                assertTrue("selected FLV did not open", firstGet.await(10, TimeUnit.SECONDS));
                player.onActivity(activity -> {
                    try {
                        // Real user input cannot whitelist local HTTP. First assert production rejected it.
                        Field target = field("liveRouteAttempt");
                        Object policy = target.get(activity);
                        Method choose = policy.getClass().getDeclaredMethod("takeAlternate", String.class,
                                boolean.class, boolean.class, long.class);
                        choose.setAccessible(true);
                        assertTrue(choose.invoke(policy, routes.get(0), false, true, 10L) == null);
                        java.lang.reflect.Constructor<?> ctor = policy.getClass().getDeclaredConstructor(java.util.List.class);
                        ctor.setAccessible(true);
                        target.set(activity, ctor.newInstance(routes));
                    } catch (ReflectiveOperationException e) { throw new AssertionError(e); }
                });
                releaseFirst.countDown();
                awaitPlayerState(player, "HLS did not render frames after two native source errors", activity ->
                        field("hasRenderedVideo").getBoolean(activity) && field("textureFrameSerial").getLong(activity) >= 2
                        && routes.get(2).equals(field("video_url").get(activity)));
                assertTrue(first.get() > 0 && second.get() > 0 && playlist.get() > 0 && ts.get() > 0);
            }
        } finally { releaseFirst.countDown(); server.shutdown(); }
    }

    /** Real Live Player + DFM + 25 s Android Handler; only the external transport is synthetic. */
    @Test(timeout = 90000) public void liveChatContinuesAcrossHeartbeatAndReconnect() throws Exception {
        String[] keys = {"wbi_mixin_key", "last_wbi_time", "pref_switch_danmaku", "live_by_guest",
                "player_ui_showDanmakuBtn", "privacy_mode"};
        java.util.Map<String, ?> before = prefs.getAll();
        assertTrue(prefs.edit().putString("wbi_mixin_key", "01234567890123456789012345678901")
                .putLong("last_wbi_time", System.currentTimeMillis()).putBoolean("live_by_guest", true)
                .putBoolean("pref_switch_danmaku", true).putBoolean("player_ui_showDanmakuBtn", true)
                .putBoolean("privacy_mode", true).commit());
        try (LiveDanmuFixture wire = new LiveDanmuFixture()) {
            try (ActivityScenario<PlayerActivity> player = ActivityScenario.launch(
                    intent().putExtra("live_mode", true).putExtra("aid", 771L))) {
                awaitPlayerState(player, "first heartbeat or DFM not ready", activity ->
                        wire.beats.get() >= 1 && ((master.flame.danmaku.controller.IDanmakuView)
                                field("mDanmakuView").get(activity)).isPrepared());
                State first = awaitFrames(player, 0, 0);
                LiveDanmuFixture.FixtureSocket initial = wire.current.get();
                initial.sendBatch("initial-live-1");
                awaitVisibleLiveChat(player, "initial-live-1");
                awaitSubtitleUi(player, "second scheduled heartbeat did not arrive", 32000L, a -> wire.beats.get() >= 2);
                assertEquals(1, wire.connects.get());
                initial.sendBatch("later-live-2");
                awaitVisibleLiveChat(player, "later-live-2");
                AtomicReference<Object> decoder = new AtomicReference<>();
                player.onActivity(a -> { try { decoder.set(field("ijkPlayer").get(a)); }
                    catch (ReflectiveOperationException e) { throw new AssertionError(e); } });
                initial.disconnect();
                awaitPlayerState(player, "danmaku did not reconnect and authenticate", a ->
                        wire.connects.get() == 2 && wire.beats.get() >= 3 && wire.metadata.get() == 2);
                wire.current.get().sendBatch("reconnected-live-3");
                awaitVisibleLiveChat(player, "reconnected-live-3");
                awaitPlayerState(player, "video restarted during WS-only reconnect", a ->
                        decoder.get() == field("ijkPlayer").get(a));
                awaitFrames(player, first.frames, first.position);
                player.moveToState(Lifecycle.State.STARTED);
                assertTrue("hidden activity left socket active", wire.current.get().retired.await(3, TimeUnit.SECONDS));
                wire.current.get().disconnect(); // late failure from a retired socket
                SystemClock.sleep(1400); // first retry would have been due
                assertEquals(2, wire.metadata.get());
                // Resume into a stalled metadata response, then background before WS creation.
                wire.holdNext.set(true);
                player.moveToState(Lifecycle.State.RESUMED);
                assertTrue("delayed metadata never began", wire.blocked.await(8, TimeUnit.SECONDS));
                player.moveToState(Lifecycle.State.STARTED);
                assertTrue("background did not cancel outstanding HTTP call", wire.cancelled.await(3, TimeUnit.SECONDS));
                SystemClock.sleep(1400);
                assertEquals("cancelled metadata retried", 3, wire.metadata.get());
                assertEquals("cancelled attempt opened a socket", 2, wire.connects.get());
                player.moveToState(Lifecycle.State.RESUMED);
                awaitPlayerState(player, "foreground did not restore chat", a ->
                        wire.connects.get() == 3 && wire.beats.get() >= 4);
                wire.current.get().sendBatch("foreground-live-4");
                awaitVisibleLiveChat(player, "foreground-live-4");
            }
            assertTrue("closing player left socket active", wire.current.get().retired.await(3, TimeUnit.SECONDS));
        } finally {
            SharedPreferences.Editor edit = prefs.edit();
            for (String key : keys) {
                Object old = before.get(key);
                if (old instanceof String) edit.putString(key, (String)old);
                else if (old instanceof Long) edit.putLong(key, (Long)old);
                else if (old instanceof Boolean) edit.putBoolean(key, (Boolean)old);
                else edit.remove(key);
            }
            edit.commit();
        }
    }

    private static void awaitVisibleLiveChat(ActivityScenario<PlayerActivity> player, String marker) {
        awaitPlayerState(player, "DFM did not display " + marker, a -> {
            master.flame.danmaku.controller.IDanmakuView view =
                    (master.flame.danmaku.controller.IDanmakuView) field("mDanmakuView").get(a);
            if (view == null || !view.isShown()) return false;
            master.flame.danmaku.danmaku.model.IDanmakus items = view.getCurrentVisibleDanmakus();
            if (items == null) return false;
            master.flame.danmaku.danmaku.model.IDanmakuIterator it = items.iterator();
            while (it.hasNext()) {
                master.flame.danmaku.danmaku.model.BaseDanmaku item = it.next();
                if (item != null && item.isLive && marker.contentEquals(item.text)) return true;
            }
            return false;
        });
    }

    /** Decoded offline video, real fade end action, and geometry sampled on animation frames. */
    @Test(timeout = 65000) public void sideControlsKeepTheirGeometryUntilFadeCompletes() throws Exception {
        String styleKey = com.RobinNotBad.BiliClient.util.SharedPreferencesUtil.PLAYER_UI_STYLE;
        String qookieKey = com.RobinNotBad.BiliClient.util.SharedPreferencesUtil.PLAYER_QOOKIE_GLOBAL_ENABLE;
        java.util.Map<String, ?> saved = prefs.getAll();
        try {
            for (int style = 0; style < 3; style++) {
                final int layout = style;
                assertTrue(prefs.edit().putInt(styleKey, style).putBoolean(qookieKey, style == 2).commit());
                try (ActivityScenario<PlayerActivity> player = ActivityScenario.launch(intent())) {
                    awaitFrames(player, 0, 0);
                    player.onActivity(activity -> {
                        invokeControl(activity, "showcon");
                        if (layout != 2) {
                            // The offline fixture does not request viewer counts. Give the real
                            // label a representative value so both corners are exercised.
                            TextView viewers = activity.findViewById(R.id.text_online);
                            viewers.setText("1234人在看");
                            viewers.setVisibility(View.VISIBLE);
                        }
                    });
                    Thread.sleep(265);
                    CountDownLatch done = new CountDownLatch(1);
                    AtomicReference<Throwable> failure = new AtomicReference<>();
                    player.onActivity(activity -> {
                        try {
                            View speed = activity.findViewById(R.id.text_speed);
                            View right = activity.findViewById(R.id.right_control);
                            View watchHud = (View) field("qookieHud").get(activity);
                            assertEquals(layout == 1, field("legacy_control_layout").getBoolean(activity));
                            assertEquals(layout == 2, field("qookie_layout").getBoolean(activity));
                            View target = layout == 2 ? watchHud : right;
                            View rot = activity.findViewById(R.id.rotate_btn);
                            assertNotNull("Missing selected HUD", target);
                            assertEquals(View.VISIBLE, target.getVisibility());
                            if (layout != 2) assertTrue("No rotation button geometry", rot.getWidth() > 0);
                            final int width = rot.getWidth(), height = rot.getHeight();
                            final long start = SystemClock.uptimeMillis();
                            final boolean expectAnimation = android.animation.ValueAnimator.areAnimatorsEnabled();
                            final boolean[] faded = {false};
                            ((Runnable) field("hidecon").get(activity)).run();
                            assertEquals("A VOD speed row must not be removed by hiding its parent",
                                    View.VISIBLE, speed.getVisibility());
                            android.view.Choreographer.getInstance().postFrameCallback(
                                    new android.view.Choreographer.FrameCallback() {
                                @Override public void doFrame(long frameTimeNanos) {
                                    try {
                                        if (target.getVisibility() == View.GONE) {
                                            assertTrue("The HUD did not enter its fade", !expectAnimation || faded[0]);
                                            assertFalse(rot.isShown());
                                            done.countDown();
                                            return;
                                        }
                                        if (target.getAlpha() > 0f && target.getAlpha() < 1f) faded[0] = true;
                                        if (layout != 2) {
                                            assertEquals("Rotation button width changed during fade", width, rot.getWidth());
                                            assertEquals("Rotation button height changed during fade", height, rot.getHeight());
                                        }
                                        assertTrue("The HUD did not disappear", SystemClock.uptimeMillis() - start < 2500);
                                        android.view.Choreographer.getInstance().postFrameCallback(this);
                                    } catch (Throwable err) {
                                        failure.set(err);
                                        done.countDown();
                                    }
                                }
                            });
                        } catch (Throwable err) {
                            failure.set(err);
                            done.countDown();
                        }
                    });
                    assertTrue("Timed out waiting for control fade", done.await(4, TimeUnit.SECONDS));
                    if (failure.get() != null) throw new AssertionError("style=" + style, failure.get());
                    if (layout != 2) {
                        // The footer and right-side controls animate in parallel. Read actual
                        // translated View positions after both callbacks have had a frame.
                        Thread.sleep(80);
                        player.onActivity(PlayerResumeDeviceTest::assertCollapsedFooter);
                    }
                    player.onActivity(activity -> {
                        invokeControl(activity, "showcon");
                        assertEquals(View.VISIBLE, activity.findViewById(R.id.text_speed).getVisibility());
                    });
                }
            }
        } finally {
            SharedPreferences.Editor restore = prefs.edit();
            if (saved.containsKey(styleKey)) restore.putInt(styleKey, (Integer) saved.get(styleKey));
            else restore.remove(styleKey);
            if (saved.containsKey(qookieKey)) restore.putBoolean(qookieKey, (Boolean) saved.get(qookieKey));
            else restore.remove(qookieKey);
            restore.commit();
        }
    }

    private static void assertCollapsedFooter(PlayerActivity activity) {
        View container = activity.findViewById(R.id.control_layout);
        View progress = activity.findViewById(R.id.text_progress);
        View online = activity.findViewById(R.id.text_online);
        View bar = activity.findViewById(R.id.bottom_text_bar);
        View anchor = bar != null ? bar : progress;
        assertTrue("both labels must remain visible", progress.isShown() && online.isShown());
        assertTrue(progress.getHeight() > 0 && online.getHeight() > 0);
        int[] origin = new int[2], where = new int[2];
        container.getLocationOnScreen(origin);
        anchor.getLocationOnScreen(where);
        int bottom = where[1] - origin[1] + anchor.getHeight();
        final boolean round;
        try {
            round = field("screen_round").getBoolean(activity);
        } catch (ReflectiveOperationException err) {
            throw new AssertionError(err);
        }
        if (!round) {
            int inset = Math.round(6 * activity.getResources().getDisplayMetrics().density);
            assertEquals("square footer still sticks to the original bottom edge",
                    container.getHeight() - inset, bottom, 2f);
            return;
        }
        double cx = container.getWidth() / 2.0;
        double cy = container.getHeight() / 2.0;
        double radius = Math.min(cx, cy);
        for (View label : new View[]{progress, online}) {
            label.getLocationOnScreen(where);
            double edge = label == progress
                    ? where[0] - origin[0] + progress.getPaddingLeft()
                    : where[0] - origin[0] + online.getWidth() - online.getPaddingRight();
            double lowCorner = where[1] - origin[1] + label.getHeight();
            assertTrue("collapsed progress/viewer label crosses the circular display mask",
                    Math.hypot(edge - cx, lowCorner - cy) <= radius + 1);
        }
    }

    private static void invokeControl(PlayerActivity activity, String name) {
        try {
            Method method = PlayerActivity.class.getDeclaredMethod(name);
            method.setAccessible(true);
            method.invoke(activity);
        } catch (ReflectiveOperationException error) {
            throw new AssertionError(error);
        }
    }

    @Test public void textureDrawsNewFramesAfterBackgroundAndManualPauseStaysPaused() {
        try (ActivityScenario<PlayerActivity> player = ActivityScenario.launch(intent())) {
            State started = awaitFrames(player, 0, 0);
            WearHomeRoundTrip.run(player, null);
            awaitFrames(player, started.frames, started.position);

            player.onActivity(activity -> {
                View playPause = activity.findViewById(R.id.button_video);
                assertTrue("暂停按钮未响应", playPause.performClick());
            });
            assertFalse(state(player).playing);
            WearHomeRoundTrip.run(player, null);
            SystemClock.sleep(1800);
            assertFalse("返回前台不应擅自播放已手动暂停的视频", state(player).playing);
        }
    }

    @Test public void playingSurfaceRestoresLostNativeBindingOnFirstReturnWithoutSurfaceCallback()
            throws Exception {
        assertTrue(prefs.edit().putBoolean("player_display", false).putBoolean("player_loop", true).commit());
        try (ActivityScenario<PlayerActivity> player = ActivityScenario.launch(intent())) {
            awaitPlayerState(player, "片源没有绑定显示目标并推进", activity ->
                    field("hasRenderedVideo").getBoolean(activity) && surfaceBoundToPlayer(activity)
                            && field("video_now").getInt(activity) >= 300);
            boolean canCopy = Build.VERSION.SDK_INT >= 24;
            if (canCopy) assertTrue("片源尚未出画", sampleSurface(player).containsColor());
            player.moveToState(Lifecycle.State.STARTED);
            detachNativeOutput(player, false, false);
            SystemClock.sleep(300L); // Allow a last already-queued buffer to reach the display.
            SurfaceProbe detached = canCopy ? sampleSurface(player) : null;
            int stoppedPosition = state(player).position;
            player.moveToState(Lifecycle.State.RESUMED);
            awaitPlayerState(player, "首次返回没有绑定当前 SurfaceHolder 并继续播放", activity ->
                    surfaceBoundToPlayer(activity) && field("isPlaying").getBoolean(activity)
                            && field("video_now").getInt(activity) >= stoppedPosition + 300L);
            if (canCopy) {
                long deadline = SystemClock.elapsedRealtime() + 6000L;
                SurfaceProbe after;
                do {
                    after = sampleSurface(player);
                    if (after.containsColor() && after.fingerprint != detached.fingerprint) break;
                    SystemClock.sleep(100L);
                } while (SystemClock.elapsedRealtime() < deadline);
                assertTrue("首次返回没有恢复新视频帧：detached=" + detached + ", after=" + after,
                        after.containsColor() && after.fingerprint != detached.fingerprint);
            }
        }
    }

    @Test(timeout = 65000)
    public void qualityDialogsWorkUnderNativePlayerTheme() throws Exception {
        final long testAid = 91003L, testCid = 309L;
        final String chipText = "1080P60 测试档";
        final String wbi = "01234567890123456789012345678901";
        final String[] keys = {IjkBackend.DASH_KEY, "play_qn", "play_qn_mobile", "play_qn_wifi",
                "wbi_mixin_key", "last_wbi_time", "privacy_mode"};
        java.util.Map<String, ?> saved = prefs.getAll();
        assertTrue(prefs.edit().putBoolean(IjkBackend.DASH_KEY, true).putInt("play_qn", 32)
                .putInt("play_qn_mobile", -1).putInt("play_qn_wifi", -1)
                .putString("wbi_mixin_key", wbi).putLong("last_wbi_time", System.currentTimeMillis())
                .putBoolean("privacy_mode", true).putBoolean("player_loop", true).commit());
        CountDownLatch manualRequest = new CountDownLatch(1), compatibleRequest = new CountDownLatch(1);
        String localUrl = JSONObject.quote(intent().getStringExtra("url"));
        OkHttpClient fixture = new OkHttpClient.Builder().addInterceptor(chain -> {
            okhttp3.Request request = chain.request();
            okhttp3.HttpUrl uri = request.url();
            String response = "{\"code\":-404}";
            // Only the selected offline stream is supplied; no request leaves the device.
            if ("GET".equals(request.method()) && "api.bilibili.com".equals(uri.host())
                    && uri.encodedPath().endsWith("/playurl")
                    && Long.toString(testAid).equals(uri.queryParameter("avid"))
                    && Long.toString(testCid).equals(uri.queryParameter("cid"))) {
                if ("116".equals(uri.queryParameter("qn"))) {
                    android.util.Log.i("WearProbe", "quality request 116 at " + SystemClock.uptimeMillis());
                    manualRequest.countDown();
                }
                if ("32".equals(uri.queryParameter("qn"))) compatibleRequest.countDown();
                response = "{\"code\":0,\"data\":{\"timelength\":45000,\"quality\":32,"
                        + "\"durl\":[{\"url\":" + localUrl + "}]}}";
            }
            return new Response.Builder().request(request).protocol(Protocol.HTTP_1_1)
                    .code(200).message("quality dialog fixture")
                    .body(ResponseBody.create(MediaType.parse("application/json"), response)).build();
        }).build();
        Field instance = NetWorkUtil.class.getDeclaredField("INSTANCE");
        instance.setAccessible(true);
        @SuppressWarnings("unchecked")
        AtomicReference<OkHttpClient> processClient = (AtomicReference<OkHttpClient>) instance.get(null);
        OkHttpClient oldClient = processClient.getAndSet(fixture);
        UiDevice device = UiDevice.getInstance(InstrumentationRegistry.getInstrumentation());
        java.lang.reflect.Constructor<PlaybackQualityInventory.Option> option =
                PlaybackQualityInventory.Option.class.getDeclaredConstructor(int.class, String.class,
                        PlaybackQualityInventory.State.class);
        option.setAccessible(true);
        PlaybackQualityInventory.Option candidate = option.newInstance(116, chipText,
                PlaybackQualityInventory.State.DECODER_UNVERIFIED);
        AtomicInteger token = new AtomicInteger();
        // Video frames can keep accessibility busy for longer than the entire button timeout.
        // Bound only the implicit idle wait. Keep the 5s selector and 8s request assertions.
        Configurator config = Configurator.getInstance();
        long oldIdle = config.getWaitForIdleTimeout();
        config.setWaitForIdleTimeout(100);
        try (ActivityScenario<PlayerActivity> player = ActivityScenario.launch(intent())) {
            State playing = awaitFrames(player, 0, 0);
            player.onActivity(activity -> {
                try {
                    field("isOnlineVideo").setBoolean(activity, true);
                    field("aid").setLong(activity, testAid);
                    field("cid").setLong(activity, testCid);
                    field("actualQuality").setInt(activity, 32);
                    field("currentQuality").setInt(activity, 32);
                    field("fixedOnlineQuality").setInt(activity, 0);
                    token.set(field("switchToken").getInt(activity));
                    RecyclerView list = activity.findViewById(R.id.quality_selector_list);
                    list.setLayoutManager(new androidx.recyclerview.widget.LinearLayoutManager(activity,
                            androidx.recyclerview.widget.LinearLayoutManager.HORIZONTAL, false));
                    invokePlayer(activity, "renderQualitySelector",
                            new Class<?>[]{java.util.List.class, String.class},
                            java.util.Collections.singletonList(candidate), null);
                    View card = (View) field("card_quality_selector").get(activity);
                    invokePlayer(activity, "showFloatingCard", new Class<?>[]{View.class}, card);
                } catch (ReflectiveOperationException error) {
                    throw new AssertionError(error);
                }
            });

            tapQualityText(device, chipText + " · 可尝试");
            assertTrue("没有显示解码风险说明", device.wait(Until.hasObject(
                    By.textStartsWith("该档未通过设备解码检查")), 5000L));
            tapQualityText(device, "取消");
            assertTrue("取消后确认框仍在", device.wait(Until.gone(By.text("仍然尝试")), 5000L));
            assertEquals("取消不能发起取流", 1L, manualRequest.getCount());
            awaitFrames(player, playing.frames, playing.position);
            awaitPlayerState(player, "取消改变了播放或清晰度", activity ->
                    field("switchToken").getInt(activity) == token.get()
                            && field("currentQuality").getInt(activity) == 32);

            tapQualityText(device, chipText + " · 可尝试");
            tapQualityText(device, "仍然尝试");
            assertTrue("没有发起 1080P60 请求", manualRequest.await(8, TimeUnit.SECONDS));
            awaitPlayerState(player, "手动确认没有只提交一次画质切换", activity ->
                    field("switchToken").getInt(activity) == token.get() + 1);
            assertEquals("手动切档不应修改默认画质", 32, prefs.getInt("play_qn", -1));

            player.onActivity(activity -> {
                try {
                    field("fixedOnlineQuality").setInt(activity, 116);
                    field("awaitingPlaybackSurface").setBoolean(activity, false);
                    invokePlayer(activity, "onSourceFailure", new Class<?>[]{String.class}, "测试片源失败");
                } catch (ReflectiveOperationException error) {
                    throw new AssertionError(error);
                }
            });
            assertTrue("没有显示强制画质失败提示",
                    device.wait(Until.hasObject(By.text("强制画质无法播放")), 5000L));
            tapQualityText(device, "仅本次用兼容画质");
            assertTrue("没有请求本次兼容画质", compatibleRequest.await(8, TimeUnit.SECONDS));
            awaitPlayerState(player, "一次性兼容画质没有提交", activity ->
                    field("switchToken").getInt(activity) == token.get() + 2
                            && field("fixedOnlineQuality").getInt(activity) == 0);
            assertEquals("一次性兼容画质不应修改默认画质", 32, prefs.getInt("play_qn", -1));
        } finally {
            config.setWaitForIdleTimeout(oldIdle);
            processClient.set(oldClient);
            SharedPreferences.Editor edit = prefs.edit();
            for (String key : keys) {
                Object old = saved.get(key);
                if (old instanceof Integer) edit.putInt(key, (Integer) old);
                else if (old instanceof Boolean) edit.putBoolean(key, (Boolean) old);
                else if (old instanceof Long) edit.putLong(key, (Long) old);
                else if (old instanceof String) edit.putString(key, (String) old);
                else edit.remove(key);
            }
            edit.commit();
        }
    }

    private static void tapQualityText(UiDevice device, String text) {
        long start = SystemClock.uptimeMillis();
        UiObject2 button = device.wait(Until.findObject(By.text(text)), 5000L);
        android.util.Log.i("WearProbe", "quality target=" + text + " at " + SystemClock.uptimeMillis()
                + " waited=" + (SystemClock.uptimeMillis() - start)
                + " bounds=" + (button == null ? "absent" : button.getVisibleBounds()));
        assertNotNull("没有找到并显示按钮：" + text, button);
        assertTrue("按钮没有可点击的可见区域：" + text, button.isEnabled() && !button.getVisibleBounds().isEmpty());
        button.click();
    }

    private static void invokePlayer(PlayerActivity activity, String name, Class<?>[] parameters,
                                     Object... arguments) throws ReflectiveOperationException {
        Method method = PlayerActivity.class.getDeclaredMethod(name, parameters);
        method.setAccessible(true);
        method.invoke(activity, arguments);
    }

    private interface ReflectivePlayerCondition {
        boolean test(PlayerActivity activity) throws ReflectiveOperationException;
    }

    private static void awaitPlayerState(ActivityScenario<PlayerActivity> player, String message,
            ReflectivePlayerCondition condition) {
        awaitSubtitleUi(player, message, 12000L, activity -> {
            try {
                return condition.test(activity);
            } catch (ReflectiveOperationException e) {
                throw new AssertionError(e);
            }
        });
    }

    private static boolean surfaceBoundToPlayer(PlayerActivity activity) throws ReflectiveOperationException {
        SurfaceView view = (SurfaceView) field("surfaceView").get(activity);
        Object player = field("ijkPlayer").get(activity);
        Field holder = tv.danmaku.ijk.media.player.IjkMediaPlayer.class.getDeclaredField("mSurfaceHolder");
        holder.setAccessible(true);
        return player != null && view != null && holder.get(player) == view.getHolder();
    }

    @Test public void textureResumeProbeSurvivesBriefSeekingWithoutSurfaceCallback() throws Exception {
        assertTrue(prefs.edit().putBoolean("player_loop", true).commit());
        try (ActivityScenario<PlayerActivity> player = ActivityScenario.launch(intent())) {
            State before = awaitFrames(player, 0, 0);
            player.moveToState(Lifecycle.State.STARTED);
            detachNativeOutput(player, true, true);
            player.moveToState(Lifecycle.State.RESUMED);
            // Cover the original one-shot probe at 1.5s, then clear the transient state.
            SystemClock.sleep(1900L);
            player.onActivity(activity -> {
                try {
                    assertNotNull("暂态期间不能永久丢弃画面检查", field("textureResumeProbe").get(activity));
                    setSeekDrag(activity, false);
                } catch (ReflectiveOperationException error) {
                    throw new AssertionError(error);
                }
            });
            awaitFrames(player, before.frames, before.position);
            assertTrue("新纹理应包含实际视频像素", textureContainsVideoPixels(player));
        }
    }

    private static void setSeekDrag(PlayerActivity activity, boolean dragging)
            throws ReflectiveOperationException {
        Object guard = field("seekGuard").get(activity);
        Method method = guard.getClass().getDeclaredMethod(dragging ? "beginDrag" : "endDrag");
        method.setAccessible(true);
        method.invoke(guard);
    }

    private static void detachNativeOutput(ActivityScenario<PlayerActivity> player,
            boolean texture, boolean seeking) {
        // STARTED retains the real view. Simulate the missing callback separately from ActivityScenario
        // so this does not rely on the test emulator reproducing a specific watch ROM's behavior.
        player.onActivity(activity -> {
            try {
                tv.danmaku.ijk.media.player.IjkMediaPlayer ijk =
                        (tv.danmaku.ijk.media.player.IjkMediaPlayer) field("ijkPlayer").get(activity);
                if (texture) {
                    TextureView view = (TextureView) field("textureView").get(activity);
                    assertTrue("测试前提：纹理仍有效", view != null && view.isAvailable());
                    ijk.setSurface(null);
                } else {
                    SurfaceView view = (SurfaceView) field("surfaceView").get(activity);
                    assertTrue("测试前提：Surface 仍有效", view != null && view.getHolder().getSurface().isValid());
                    ijk.setDisplay(null);
                }
                field("stoppedInBackground").setBoolean(activity, true);
                field("surfaceNeedsRebind").setBoolean(activity, false);
                setSeekDrag(activity, seeking);
            } catch (ReflectiveOperationException error) {
                throw new AssertionError(error);
            }
        });
    }

    @Test public void returningWithBackgroundPlaybackOffDrawsAPausedCacheFrameOnTexture() {
        assertTrue(prefs.edit().putBoolean("player_background", false).commit());
        try (ActivityScenario<PlayerActivity> player = ActivityScenario.launch(intent())) {
            awaitFrames(player, 0, 0);
            AtomicReference<State> pausedOnHome = new AtomicReference<>();
            WearHomeRoundTrip.run(player, activity -> {
                State paused = state(activity);
                assertFalse("后台播放关闭时离开页面应暂停", paused.playing);
                pausedOnHome.set(paused);
            });
            State paused = pausedOnHome.get();
            long deadline = SystemClock.elapsedRealtime() + 7000;
            State after;
            do {
                after = state(player);
                assertFalse("重绘静帧不应切换成播放状态", after.playing);
                if (after.frames > paused.frames && !after.repainting
                        && textureContainsVideoPixels(player)) break;
                SystemClock.sleep(100);
            } while (SystemClock.elapsedRealtime() < deadline);
            assertTrue("画面没有重新提交静帧", after.frames > paused.frames);
            assertTrue("返回时播放器区域仍没有片源彩色像素", textureContainsVideoPixels(player));
            assertEquals("回前台时播放位置不应漂移", paused.position, after.position);
            assertFalse("静帧已出，底层播放器仍在运行", nativePlaying(player));
        }
    }

    @Test public void pausedCacheRecoversWhenTextureRemainsValidWithoutASurfaceCallback() {
        assertTrue(prefs.edit().putBoolean("player_background", false).commit());
        try (ActivityScenario<PlayerActivity> player = ActivityScenario.launch(intent())) {
            awaitFrames(player, 0, 0);
            // 模拟手表报告：窗口离开前台、native 目标丢了，但 TextureView 保持原对象；
            // STARTED 让布局不被设备自动重建，显式注入该 ROM 的 stopped/no-callback 条件。
            player.moveToState(Lifecycle.State.STARTED);
            player.onActivity(activity -> {
                try {
                    TextureView texture = (TextureView) field("textureView").get(activity);
                    assertTrue("测试前提：TextureView 仍有效", texture != null && texture.isAvailable());
                    tv.danmaku.ijk.media.player.IjkMediaPlayer ijk =
                            (tv.danmaku.ijk.media.player.IjkMediaPlayer) field("ijkPlayer").get(activity);
                    ijk.setSurface(null);
                    field("stoppedInBackground").setBoolean(activity, true);
                    field("surfaceNeedsRebind").setBoolean(activity, false);
                } catch (ReflectiveOperationException error) {
                    throw new AssertionError(error);
                }
            });
            State paused = state(player);
            player.moveToState(Lifecycle.State.RESUMED);
            long deadline = SystemClock.elapsedRealtime() + 7000;
            State after;
            do {
                after = state(player);
                assertFalse("恢复静帧不应开播", after.playing);
                if (after.frames > paused.frames && !after.repainting
                        && textureContainsVideoPixels(player)) break;
                SystemClock.sleep(100);
            } while (SystemClock.elapsedRealtime() < deadline);
            assertTrue("不依赖 Surface 回调，也应重新提交视频画面", after.frames > paused.frames);
            assertTrue(textureContainsVideoPixels(player));
            assertEquals(paused.position, after.position);
            assertFalse(nativePlaying(player));
        }
    }

    @Test public void returningWithBackgroundPlaybackOffDrawsAPausedCacheFrameOnSurface() throws Exception {
        // PixelCopy(SurfaceView) 可从实际视频 Surface 取像素，而不把按钮或弹幕当成成功。
        if (Build.VERSION.SDK_INT < 24) return;
        assertTrue(prefs.edit().putBoolean("player_background", false)
                .putBoolean("player_display", false).commit());
        try (ActivityScenario<PlayerActivity> player = ActivityScenario.launch(intent())) {
            long deadline = SystemClock.elapsedRealtime() + 20000;
            while (state(player).position < 600 && SystemClock.elapsedRealtime() < deadline) {
                SystemClock.sleep(100);
            }
            assertTrue("测试片源未启动", state(player).position >= 600);
            SurfaceProbe before = sampleSurface(player);
            assertTrue("离开前应有实际视频像素：" + before, before.containsColor());
            AtomicReference<State> pausedOnHome = new AtomicReference<>();
            WearHomeRoundTrip.run(player, activity -> {
                State paused = state(activity);
                assertFalse(paused.playing);
                pausedOnHome.set(paused);
            });
            State paused = pausedOnHome.get();
            deadline = SystemClock.elapsedRealtime() + 7000;
            boolean visible = false;
            java.util.Map<String, Integer> copyOutcomes = new java.util.LinkedHashMap<>();
            SurfaceProbe first = null, last = null;
            State after;
            do {
                after = state(player);
                assertFalse("重绘静帧不应切换成播放状态", after.playing);
                assertEquals("回前台时播放位置不应漂移", paused.position, after.position);
                if (!after.repainting) {
                    last = sampleSurface(player);
                    if (first == null) first = last;
                    String outcome = last.result + (last.containsColor() ? "+color" : "");
                    Integer prior = copyOutcomes.get(outcome);
                    copyOutcomes.put(outcome, prior == null ? 1 : prior + 1);
                    if (last.containsColor()) {
                        visible = true;
                        break;
                    }
                }
                SystemClock.sleep(100);
            } while (SystemClock.elapsedRealtime() < deadline);
            assertTrue("返回时 Surface 中仍没有片源彩色像素：before=" + before
                    + ", firstAfter=" + first + ", lastAfter=" + last + ", copies=" + copyOutcomes
                    + ", repainting=" + after.repainting, visible);
            assertFalse("静帧已出，底层播放器仍在运行", nativePlaying(player));
        }
    }

    private static boolean textureContainsVideoPixels(ActivityScenario<PlayerActivity> player) {
        AtomicReference<Boolean> result = new AtomicReference<>(false);
        player.onActivity(activity -> {
            try {
                TextureView texture = (TextureView) field("textureView").get(activity);
                if (texture != null && texture.isAvailable()) result.set(containsColor(texture.getBitmap(48, 36)));
            } catch (ReflectiveOperationException error) {
                throw new AssertionError(error);
            }
        });
        return result.get();
    }

    private static SurfaceProbe sampleSurface(ActivityScenario<PlayerActivity> player) throws Exception {
        Bitmap bitmap = Bitmap.createBitmap(48, 36, Bitmap.Config.ARGB_8888);
        CountDownLatch copied = new CountDownLatch(1);
        AtomicReference<SurfaceProbe> result = new AtomicReference<>();
        player.onActivity(activity -> {
            try {
                SurfaceView surface = (SurfaceView) field("surfaceView").get(activity);
                int identity = surface == null ? 0 : System.identityHashCode(surface.getHolder().getSurface());
                if (surface == null || !surface.getHolder().getSurface().isValid()) {
                    result.set(new SurfaceProbe("invalid-surface", identity, -1));
                    bitmap.recycle();
                    copied.countDown();
                    return;
                }
                PixelCopy.request(surface, bitmap, status -> {
                    int fingerprint = status == PixelCopy.SUCCESS ? bitmap.getPixel(0, 0) : 0;
                    if (status == PixelCopy.SUCCESS) {
                        for (int y = 0; y < bitmap.getHeight(); y += 3) {
                            for (int x = 0; x < bitmap.getWidth(); x += 3) {
                                fingerprint = 31 * fingerprint + bitmap.getPixel(x, y);
                            }
                        }
                    }
                    int colored = status == PixelCopy.SUCCESS ? countColorAndRecycle(bitmap) : -1;
                    if (status != PixelCopy.SUCCESS) bitmap.recycle();
                    result.set(new SurfaceProbe("pixelcopy-" + status, identity, colored, fingerprint));
                    copied.countDown();
                }, new Handler(Looper.getMainLooper()));
            } catch (ReflectiveOperationException error) {
                throw new AssertionError(error);
            } catch (IllegalArgumentException surfaceWentAway) {
                bitmap.recycle();
                result.set(new SurfaceProbe("surface-disappeared", 0, -1));
                copied.countDown();
            }
        });
        return copied.await(2, TimeUnit.SECONDS)
                ? result.get() : new SurfaceProbe("callback-timeout", 0, -1);
    }

    private static final class SurfaceProbe {
        final String result;
        final int surfaceIdentity, colored, fingerprint;
        SurfaceProbe(String result, int surfaceIdentity, int colored) {
            this(result, surfaceIdentity, colored, 0);
        }
        SurfaceProbe(String result, int surfaceIdentity, int colored, int fingerprint) {
            this.result = result;
            this.surfaceIdentity = surfaceIdentity;
            this.colored = colored;
            this.fingerprint = fingerprint;
        }
        boolean containsColor() { return colored > 40; }
        @Override public String toString() {
            return result + "{surface=" + surfaceIdentity + ", colored=" + colored + "}";
        }
    }

    private static boolean containsColor(Bitmap bitmap) {
        return bitmap != null && countColorAndRecycle(bitmap) > 40;
    }

    private static int countColorAndRecycle(Bitmap bitmap) {
        int colored = 0;
        for (int y = 0; y < bitmap.getHeight(); y += 2) {
            for (int x = 0; x < bitmap.getWidth(); x += 2) {
                int px = bitmap.getPixel(x, y);
                int max = Math.max(Color.red(px), Math.max(Color.green(px), Color.blue(px)));
                int min = Math.min(Color.red(px), Math.min(Color.green(px), Color.blue(px)));
                if (max - min > 45 && max > 70) colored++;
            }
        }
        bitmap.recycle();
        return colored;
    }

    private static boolean nativePlaying(ActivityScenario<PlayerActivity> scenario) {
        AtomicReference<tv.danmaku.ijk.media.player.IjkMediaPlayer> result = new AtomicReference<>();
        scenario.onActivity(activity -> {
            try {
                result.set((tv.danmaku.ijk.media.player.IjkMediaPlayer) field("ijkPlayer").get(activity));
            } catch (ReflectiveOperationException error) {
                throw new AssertionError(error);
            }
        });
        assertTrue("返回后播放器实例丢失", result.get() != null);
        return result.get().isPlaying();
    }

    @Test public void finishingThenReopeningDrawsFramesOnTheNewPlayer() {
        try (ActivityScenario<PlayerActivity> first = ActivityScenario.launch(intent())) {
            awaitFrames(first, 0, 0);
            first.onActivity(PlayerActivity::finish);
            try (ActivityScenario<PlayerActivity> reopened = ActivityScenario.launch(intent())) {
                awaitFrames(reopened, 0, 0);
            }
        }
    }

    @Test public void watchLaterForegroundSeekAdvancesOnlyWhenTheSameVideoFinishes() {
        assertTrue(prefs.edit().putBoolean("player_loop", false).commit());
        final long fixtureCid = 108L;
        final int resumeAtMs = 6000;
        // The shared 45 s fixture is a local file. No aid, account data, network or fake completion.
        Intent fixtureIntent = intent().putExtra("cid", fixtureCid)
                .putExtra("progress", resumeAtMs)
                .putExtra(WatchLaterQueue.EXTRA_ACTIVE, true)
                .putExtra(WatchLaterQueue.EXTRA_HAS_NEXT, true);
        try (ActivityScenario<PlayerActivity> player = ActivityScenario.launchActivityForResult(fixtureIntent)) {
            State resumed = awaitFrames(player, 0, resumeAtMs - 600);
            assertTrue("真实播放没有从本视频的定位附近开始", resumed.position < resumeAtMs + 5000);
            AtomicInteger target = new AtomicInteger();
            player.onActivity(activity -> {
                try {
                    assertEquals(fixtureCid, field("cid").getLong(activity));
                    int duration = field("video_all").getInt(activity);
                    assertTrue("离线素材太短，不能区分跳转与自然播完", duration >= 25000);
                    target.set(duration - 7000);
                    // Same production entry used by the progress bar/seek controls.
                    Method userSeek = PlayerActivity.class.getDeclaredMethod("seekToPosition", long.class);
                    userSeek.setAccessible(true);
                    userSeek.invoke(activity, (long) target.get());
                } catch (ReflectiveOperationException error) {
                    throw new AssertionError(error);
                }
            });
            State afterSeek = awaitFrames(player, resumed.frames, target.get() - 1500);
            assertTrue("拖动不应直接结束当前视频", afterSeek.playing);
            player.onActivity(activity -> {
                try {
                    assertEquals(fixtureCid, field("cid").getLong(activity));
                    assertFalse("拖动不应触发换条", field("watchLaterAdvance").getBoolean(activity));
                } catch (ReflectiveOperationException error) {
                    throw new AssertionError(error);
                }
            });

            long deadline = SystemClock.elapsedRealtime() + 20000L;
            while (player.getState() != Lifecycle.State.DESTROYED
                    && SystemClock.elapsedRealtime() < deadline) {
                SystemClock.sleep(100);
            }
            assertEquals("离线素材自然播完后应结束当前播放页", Lifecycle.State.DESTROYED, player.getState());
            Instrumentation.ActivityResult result = player.getResult();
            assertEquals(Activity.RESULT_OK, result.getResultCode());
            assertTrue("缺少播放器回传数据", result.getResultData() != null);
            assertEquals(fixtureCid, result.getResultData().getLongExtra("cid", -1));
            assertTrue("前台自然播完后应通知跳转页推进",
                    result.getResultData().getBooleanExtra(WatchLaterQueue.EXTRA_ADVANCE, false));
        }
    }

    @Test(timeout = 80000) public void watchLaterNaturalCompletionLooksUpAndLaunchesNextCidOffline()
            throws Exception {
        final long firstAid = 91001, firstCid = 108, nextAid = 91002, nextCid = 207;
        String path = intent().getStringExtra("url");
        assertTrue("测试片源必须是本地文件", path != null && new File(path).isFile());
        String savedPlayer = prefs.getString("player", null);
        String savedWbiKey = prefs.getString("wbi_mixin_key", null);
        java.util.Map<String, ?> saved = prefs.getAll();
        String[] temporaryBooleans = {IjkBackend.DASH_KEY, "privacy_mode", "player_from_last", "player_loop"};
        assertTrue(prefs.edit().putString("player", "terminalPlayer")
                .putString("wbi_mixin_key", "01234567890123456789012345678901")
                .putLong("last_wbi_time", System.currentTimeMillis())
                .putBoolean(IjkBackend.DASH_KEY, false).putBoolean("privacy_mode", true)
                .putBoolean("player_from_last", true).putBoolean("player_loop", false).commit());

        AtomicInteger lookups = new AtomicInteger(), streams = new AtomicInteger(), writes = new AtomicInteger();
        final String media = JSONObject.quote(path);
        OkHttpClient fixture = new OkHttpClient.Builder().addInterceptor(chain -> {
            okhttp3.Request request = chain.request();
            okhttp3.HttpUrl url = request.url();
            String response = "{\"code\":-404}";
            // Never call chain.proceed(); even unexpected requests cannot leave the process.
            if (!"GET".equals(request.method())) {
                writes.incrementAndGet();
            } else if ("api.bilibili.com".equals(url.host())) {
                if ("/x/web-interface/view".equals(url.encodedPath())
                        && Long.toString(nextAid).equals(url.queryParameter("aid"))) {
                    lookups.incrementAndGet();
                    response = "{\"code\":0,\"data\":{\"aid\":" + nextAid
                            + ",\"title\":\"offline-next\",\"duration\":45,\"pages\":[{\"cid\":" + nextCid
                            + ",\"part\":\"only-P\"}]}}";
                } else if ("/x/player/wbi/playurl".equals(url.encodedPath())
                        && Long.toString(nextAid).equals(url.queryParameter("avid"))
                        && Long.toString(nextCid).equals(url.queryParameter("cid"))) {
                    streams.incrementAndGet();
                    response = "{\"code\":0,\"data\":{\"timelength\":45000,\"quality\":32,"
                            + "\"durl\":[{\"url\":" + media + "}]}}";
                }
            }
            return new Response.Builder().request(request).protocol(Protocol.HTTP_1_1)
                    .code(200).message("synthetic fixture")
                    .body(ResponseBody.create(MediaType.parse("application/json"), response)).build();
        }).build();
        Field instance = NetWorkUtil.class.getDeclaredField("INSTANCE");
        instance.setAccessible(true);
        @SuppressWarnings("unchecked")
        AtomicReference<OkHttpClient> processClient = (AtomicReference<OkHttpClient>) instance.get(null);
        OkHttpClient oldClient = processClient.getAndSet(fixture);
        Instrumentation inst = InstrumentationRegistry.getInstrumentation();
        Instrumentation.ActivityMonitor firstMonitor = null, nextMonitor = null;
        JumpToPlayerActivity jump = null;
        PlayerActivity first = null, next = null;
        try {
            firstMonitor = inst.addMonitor(PlayerActivity.class.getName(), null, false);
            PlayerData initial = new PlayerData(PlayerData.TYPE_VIDEO);
            initial.title = "offline-first";
            initial.aid = firstAid;
            initial.cid = firstCid;
            initial.progress = 6000;
            initial.videoUrl = path;
            initial.timeStamp = System.currentTimeMillis();
            Intent launch = new Intent(context, JumpToPlayerActivity.class)
                    .putExtra("data", initial)
                    .putExtra(WatchLaterQueue.EXTRA_ITEMS, new long[]{firstAid, nextAid})
                    .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
            // The parent handles the child result and may finish itself. Do not let
            // ActivityScenario.close() concurrently drive that lifecycle to DESTROYED.
            jump = (JumpToPlayerActivity) inst.startActivitySync(launch);
            first = (PlayerActivity) inst.waitForMonitorWithTimeout(firstMonitor, 14000);
            assertTrue("跳转页未启动当前视频", first != null);
            waitForQueuedLocalPlayback(inst, first, firstAid, firstCid, 5000);
            assertEquals("当前稿件未播完不能请求下一条", 0, lookups.get());
            nextMonitor = inst.addMonitor(PlayerActivity.class.getName(), null, false);
            final PlayerActivity firstPlayer = first;
            inst.runOnMainSync(() -> {
                try {
                    int duration = field("video_all").getInt(firstPlayer);
                    assertTrue("测试片源太短", duration >= 25000);
                    Method seek = PlayerActivity.class.getDeclaredMethod("seekToPosition", long.class);
                    seek.setAccessible(true);
                    seek.invoke(firstPlayer, (long) duration - 5000L);
                } catch (ReflectiveOperationException error) {
                    throw new AssertionError(error);
                }
            });
            next = (PlayerActivity) inst.waitForMonitorWithTimeout(nextMonitor, 23000);
            assertTrue("自然播完后未启动下一条播放器", next != null && next != first);
            waitForQueuedLocalPlayback(inst, next, nextAid, nextCid, 250);
            assertEquals(1, lookups.get());
            assertEquals(1, streams.get());
            assertEquals(0, writes.get());
            assertTrue(next.getIntent().getBooleanExtra(WatchLaterQueue.EXTRA_ACTIVE, false));
            assertFalse(next.getIntent().getBooleanExtra(WatchLaterQueue.EXTRA_HAS_NEXT, true));
            awaitDestroyed(inst, first, "自然播完的旧播放器应销毁");
            inst.runOnMainSync(next::finish);
            awaitDestroyed(inst, next, "退出的下一条播放器应销毁");
            awaitDestroyed(inst, jump, "下一条正常返回后跳转页应自行退出");
        } finally {
            final JumpToPlayerActivity remainingJump = jump;
            final Activity remainingFirst = first != null ? first
                    : firstMonitor == null ? null : firstMonitor.getLastActivity();
            final Activity remainingNext = next != null ? next
                    : nextMonitor == null ? null : nextMonitor.getLastActivity();
            inst.runOnMainSync(() -> {
                // Finish the parent first on a failure, so outstanding callbacks cannot open another player.
                finishIfOpen(remainingJump);
                finishIfOpen(remainingNext);
                finishIfOpen(remainingFirst);
            });
            inst.waitForIdleSync();
            if (firstMonitor != null) inst.removeMonitor(firstMonitor);
            if (nextMonitor != null) inst.removeMonitor(nextMonitor);
            processClient.compareAndSet(fixture, oldClient);
            SharedPreferences.Editor restore = prefs.edit();
            if (savedPlayer == null) restore.remove("player");
            else restore.putString("player", savedPlayer);
            if (savedWbiKey == null) restore.remove("wbi_mixin_key");
            else restore.putString("wbi_mixin_key", savedWbiKey);
            Object savedWbiTime = saved.get("last_wbi_time");
            if (savedWbiTime instanceof Long) restore.putLong("last_wbi_time", (Long) savedWbiTime);
            else restore.remove("last_wbi_time");
            for (String key : temporaryBooleans) {
                Object value = saved.get(key);
                if (value instanceof Boolean) restore.putBoolean(key, (Boolean) value);
                else restore.remove(key);
            }
            restore.commit();
        }
    }

    private static void finishIfOpen(Activity activity) {
        if (activity != null && !activity.isFinishing() && !activity.isDestroyed()) activity.finish();
    }

    private static void awaitDestroyed(Instrumentation inst, Activity activity, String message) {
        long deadline = SystemClock.elapsedRealtime() + 5000L;
        AtomicReference<Boolean> destroyed = new AtomicReference<>(false);
        do {
            inst.runOnMainSync(() -> destroyed.set(activity.isDestroyed()));
            if (destroyed.get()) return;
            SystemClock.sleep(100);
        } while (SystemClock.elapsedRealtime() < deadline);
        fail(message);
    }

    private static void waitForQueuedLocalPlayback(Instrumentation inst, PlayerActivity activity,
            long aid, long cid, int position) {
        long deadline = SystemClock.elapsedRealtime() + 12000L;
        while (SystemClock.elapsedRealtime() < deadline) {
            AtomicReference<Boolean> ready = new AtomicReference<>(false);
            inst.runOnMainSync(() -> {
                try {
                    assertEquals(aid, field("aid").getLong(activity));
                    assertEquals(cid, field("cid").getLong(activity));
                    ready.set(field("isPrepared").getBoolean(activity)
                            && field("isPlaying").getBoolean(activity)
                            && field("video_now").getInt(activity) >= position
                            && field("textureFrameSerial").getLong(activity) > 1);
                } catch (ReflectiveOperationException error) {
                    throw new AssertionError(error);
                }
            });
            if (ready.get()) return;
            SystemClock.sleep(100);
        }
        fail("没有播放预期的离线稿件 aid=" + aid + ", cid=" + cid);
    }

    @Test(timeout = 40000) public void pausedCacheSubtitleOffClearsTextInTheSameUiTurn() throws Exception {
        String[] modified = {"player_ui_style", "player_subtitle_start_mode", "player_subtitle_autoshow",
                "player_audio_only", "player_hide_play_button"};
        java.util.Map<String, ?> before = prefs.getAll();
        File folder = File.createTempFile("local-subtitle-smoke-", ".dir", context.getCacheDir());
        assertTrue(folder.delete() && folder.mkdir());
        File media = new File(folder, "video.mp4");
        File subtitleDir = new File(folder, "subtitles");
        File subtitle = new File(subtitleDir, "中文（中国）.json");
        final String cue = "离线字幕暂停回归";
        try {
            assertTrue(prefs.edit().putInt("player_ui_style", 0)
                    .putInt("player_subtitle_start_mode", 1)
                    .putBoolean("player_subtitle_autoshow", false)
                    .putBoolean("player_audio_only", false)
                    .putBoolean("player_hide_play_button", false).commit());
            Intent launch = intent();
            copyFixture(new File(launch.getStringExtra("url")), media);
            assertTrue(subtitleDir.mkdir());
            try (FileOutputStream out = new FileOutputStream(subtitle)) {
                String json = "{\"body\":[{\"from\":0,\"to\":44,\"content\":\"" + cue + "\"}]}";
                out.write(json.getBytes(StandardCharsets.UTF_8));
            }
            // The cache player uses this local path's parent for subtitles, even with no danmaku file.
            launch.putExtra("url", media.getAbsolutePath())
                    .putExtra("danmaku", new File(folder, "danmaku.xml").getAbsolutePath());
            try (ActivityScenario<PlayerActivity> player = ActivityScenario.launch(launch)) {
                awaitSubtitleUi(player, "离线中文轨未自动显示", 20000, activity -> {
                    TextView text = activity.findViewById(R.id.text_subtitle);
                    return text != null && text.getVisibility() == View.VISIBLE
                            && cue.contentEquals(text.getText()) && playerIsPlaying(activity);
                });
                player.onActivity(activity -> {
                    assertTrue("播放暂停键未响应", activity.findViewById(R.id.button_video).performClick());
                    assertFalse("切换字幕前必须已暂停", playerIsPlaying(activity));
                    TextView progress = activity.findViewById(R.id.text_progress);
                    android.widget.SeekBar slider = activity.findViewById(R.id.videoprogress);
                    assertTrue("测试片源应有已知时长", slider.getMax() >= 1000);
                    assertEquals("已出帧后应显示进度条的当前位置和时长",
                            com.RobinNotBad.BiliClient.util.StringUtil.toTime(slider.getProgress() / 1000)
                                    + "/" + com.RobinNotBad.BiliClient.util.StringUtil.toTime(slider.getMax() / 1000),
                            progress.getText().toString());
                    assertTrue("更多按钮未响应", activity.findViewById(R.id.menu_btn).performClick());
                    assertTrue("字幕按钮未响应", activity.findViewById(R.id.subtitle_btn).performClick());
                });
                awaitSubtitleUi(player, "离线字幕列表未展开", 5000, activity -> {
                    RecyclerView list = activity.findViewById(R.id.subtitle_list);
                    return activity.findViewById(R.id.subtitle_card).getVisibility() == View.VISIBLE
                            && list.getAdapter() != null && list.getAdapter().getItemCount() == 2;
                });
                player.onActivity(activity -> {
                    RecyclerView list = activity.findViewById(R.id.subtitle_list);
                    list.scrollToPosition(1); // one real track plus the final OFF row
                });
                awaitSubtitleUi(player, "未找到不显示字幕的实际列表条目", 5000, activity -> {
                    RecyclerView list = activity.findViewById(R.id.subtitle_list);
                    return list.findViewHolderForAdapterPosition(1) != null;
                });
                captureWatchAuditPng("watch-audit-player-subtitle-menu-before");
                player.onActivity(activity -> {
                    TextView text = activity.findViewById(R.id.text_subtitle);
                    RecyclerView list = activity.findViewById(R.id.subtitle_list);
                    RecyclerView.ViewHolder holder = list.findViewHolderForAdapterPosition(1);
                    assertTrue("字幕项在点击前被回收", holder != null);
                    TextView off = holder.itemView.findViewById(R.id.chip_text);
                    assertEquals("不显示字幕", off.getText().toString());
                    assertFalse("仍应处于暂停态", playerIsPlaying(activity));
                    assertEquals("关字幕前必须有真实可见字幕", View.VISIBLE, text.getVisibility());
                    assertEquals(cue, text.getText().toString());
                    assertTrue("不显示字幕项未响应", off.performClick());
                    // Same UI turn: do not let a future playback tick hide the line for us.
                    assertEquals(View.GONE, text.getVisibility());
                    assertEquals("", text.getText().toString());
                    assertFalse("关字幕不应恢复播放", playerIsPlaying(activity));
                });
                captureWatchAuditPng("watch-audit-player-subtitle-off");
            }
        } finally {
            SharedPreferences.Editor restore = prefs.edit();
            for (String key : modified) {
                Object value = before.get(key);
                if (value instanceof Boolean) restore.putBoolean(key, (Boolean) value);
                else if (value instanceof Integer) restore.putInt(key, (Integer) value);
                else restore.remove(key);
            }
            restore.commit();
            subtitle.delete();
            subtitleDir.delete();
            media.delete();
            folder.delete();
        }
    }

    @Test public void roundLiveClockStaysAboveBottomControlsAfterTheyHide() {
        org.junit.Assume.assumeTrue("round".equals(
                InstrumentationRegistry.getArguments().getString("shape")));
        String styleKey = "player_ui_style";
        String roundKey = "player_ui_round";
        String shapeKey = "round_ui_mode";
        String[] keys = {styleKey, roundKey, shapeKey};
        java.util.Map<String, ?> saved = prefs.getAll();
        try {
            for (int style = 0; style <= 1; style++) {
                final int layout = style;
                assertTrue(prefs.edit().putInt(styleKey, style).putBoolean(roundKey, true)
                        .putString(shapeKey, "round").commit());
                try (ActivityScenario<PlayerActivity> player = ActivityScenario.launch(
                        intent().putExtra("live_mode", true).putExtra("title", "圆屏直播计时回归"))) {
                    awaitSubtitleUi(player, "未更新直播时间", 20000L, activity -> {
                        TextView time = activity.findViewById(R.id.text_progress);
                        String value = time.getText().toString();
                        return value.matches("[0-9]+(:[0-9]{2}){1,2}")
                                && value.matches(".*[1-9].*");
                    });
                    int[] shown = new int[1];
                    player.onActivity(activity -> setPlayerControlsShown(activity, true));
                    awaitSubtitleUi(player, "底栏没有显示", 2000L, activity ->
                            activity.findViewById(R.id.bottom_control).getVisibility() == View.VISIBLE);
                    player.onActivity(activity -> shown[0] = assertClockInsideRoundScreen(activity));
                    captureWatchAuditPng("round-live-timer-" + layout + "-shown");

                    player.onActivity(activity -> setPlayerControlsShown(activity, false));
                    awaitSubtitleUi(player, "底栏没有收起", 2500L, activity ->
                            activity.findViewById(R.id.bottom_control).getVisibility() == View.INVISIBLE);
                    player.onActivity(activity -> assertEquals("收起底栏不能把直播计时推向表圈",
                            shown[0], assertClockInsideRoundScreen(activity)));
                    captureWatchAuditPng("round-live-timer-" + layout + "-hidden");
                }
            }
        } finally {
            SharedPreferences.Editor restore = prefs.edit();
            for (String key : keys) {
                Object value = saved.get(key);
                if (value instanceof Integer) restore.putInt(key, (int) value);
                else if (value instanceof Boolean) restore.putBoolean(key, (boolean) value);
                else if (value instanceof String) restore.putString(key, (String) value);
                else restore.remove(key);
            }
            restore.commit();
        }
    }

    private static void setPlayerControlsShown(PlayerActivity activity, boolean shown) {
        try {
            Method fade = PlayerActivity.class.getDeclaredMethod("fadeControls", boolean.class);
            fade.setAccessible(true);
            fade.invoke(activity, shown);
        } catch (ReflectiveOperationException error) {
            throw new AssertionError(error);
        }
    }

    private static int assertClockInsideRoundScreen(PlayerActivity activity) {
        View root = activity.findViewById(R.id.control_layout);
        View bottom = activity.findViewById(R.id.bottom_control);
        TextView time = activity.findViewById(R.id.text_progress);
        assertEquals(View.GONE, activity.findViewById(R.id.videoprogress).getVisibility());
        assertEquals(View.VISIBLE, time.getVisibility());
        int[] rootXY = new int[2], timeXY = new int[2], bottomXY = new int[2];
        root.getLocationInWindow(rootXY);
        time.getLocationInWindow(timeXY);
        bottom.getLocationInWindow(bottomXY);
        int y = timeXY[1] - rootXY[1] + time.getHeight();
        assertTrue("直播计时必须在底栏上方", timeXY[1] + time.getHeight() < bottomXY[1]);
        android.text.Layout line = time.getLayout();
        assertNotNull(line);
        assertEquals(1, line.getLineCount());
        float x = timeXY[0] - rootXY[0] + time.getTotalPaddingLeft();
        float cx = root.getWidth() / 2f;
        float cy = root.getHeight() / 2f;
        float r = Math.min(root.getWidth(), root.getHeight()) / 2f;
        for (float edge : new float[]{line.getLineLeft(0), line.getLineRight(0)}) {
            for (int yy : new int[]{y - time.getHeight(), y}) {
                assertTrue("直播计时被表圈裁切: x=" + (x + edge) + ", y=" + yy,
                        Math.hypot(x + edge - cx, yy - cy) < r);
            }
        }
        return y;
    }

    private void captureWatchAuditPng(String name) {
        String shape = InstrumentationRegistry.getArguments().getString("watchVisualAudit");
        if (!"round".equals(shape) && !"square".equals(shape)) return;
        File shotDir = new File(context.getExternalFilesDir(null), "ui-shots");
        assertTrue("无法创建截图目录：" + shotDir, shotDir.isDirectory() || shotDir.mkdirs());
        File output = new File(shotDir, name + ".png");
        UiDevice device = UiDevice.getInstance(InstrumentationRegistry.getInstrumentation());
        assertTrue("截图失败：" + output, device.takeScreenshot(output));
        BitmapFactory.Options dimensions = new BitmapFactory.Options();
        dimensions.inJustDecodeBounds = true;
        BitmapFactory.decodeFile(output.getAbsolutePath(), dimensions);
        assertTrue("截图并非有效 PNG：" + output,
                dimensions.outWidth > 0 && dimensions.outHeight > 0 && "image/png".equals(dimensions.outMimeType));
    }

    private static void copyFixture(File file, File target) throws IOException {
        try (FileInputStream in = new FileInputStream(file); FileOutputStream out = new FileOutputStream(target)) {
            byte[] buffer = new byte[32 * 1024];
            int read;
            while ((read = in.read(buffer)) != -1) out.write(buffer, 0, read);
        }
    }

    private static boolean playerIsPlaying(PlayerActivity activity) {
        try {
            return field("isPlaying").getBoolean(activity);
        } catch (ReflectiveOperationException error) {
            throw new AssertionError(error);
        }
    }

    private interface SubtitleUiCondition {
        boolean test(PlayerActivity activity);
    }

    private static void awaitSubtitleUi(ActivityScenario<PlayerActivity> scenario, String message,
                                        long timeoutMillis, SubtitleUiCondition condition) {
        long deadline = SystemClock.elapsedRealtime() + timeoutMillis;
        do {
            AtomicReference<Boolean> observed = new AtomicReference<>(false);
            scenario.onActivity(activity -> observed.set(condition.test(activity)));
            if (observed.get()) return;
            SystemClock.sleep(100);
        } while (SystemClock.elapsedRealtime() < deadline);
        fail(message);
    }

    private Intent intent() {
        File fixture = new File(context.getFilesDir(), "player-resume-fixture.mp4");
        assertTrue("设备没有离线播放器测试素材", fixture.isFile() && fixture.length() > 0);
        return new Intent(context, PlayerActivity.class)
                .putExtra("url", fixture.getAbsolutePath()).putExtra("title", "离线画面恢复回归");
    }

    private static State awaitFrames(ActivityScenario<PlayerActivity> scenario, long afterFrame, int afterPosition) {
        long deadline = SystemClock.elapsedRealtime() + 20000;
        State current;
        do {
            current = state(scenario);
            if (current.playing && current.frames > afterFrame + 1
                    && current.position >= afterPosition + 300) return current;
            SystemClock.sleep(100);
        } while (SystemClock.elapsedRealtime() < deadline);
        fail("没有看到播放进度与新画面同时推进：frames=" + current.frames
                + ", position=" + current.position + ", playing=" + current.playing);
        throw new AssertionError();
    }

    private static State state(ActivityScenario<PlayerActivity> scenario) {
        AtomicReference<State> result = new AtomicReference<>();
        scenario.onActivity(activity -> result.set(state(activity)));
        return result.get();
    }

    private static State state(PlayerActivity activity) {
        try {
            return new State(field("textureFrameSerial").getLong(activity),
                    field("video_now").getInt(activity), field("isPlaying").getBoolean(activity),
                    field("pausedRepaintPlayer").get(activity) != null);
        } catch (ReflectiveOperationException error) {
            throw new AssertionError(error);
        }
    }

    private static Field field(String name) throws ReflectiveOperationException {
        Field value = PlayerActivity.class.getDeclaredField(name);
        value.setAccessible(true);
        return value;
    }

    private static final class State {
        final long frames;
        final int position;
        final boolean playing;
        final boolean repainting;

        State(long frames, int position, boolean playing, boolean repainting) {
            this.frames = frames;
            this.position = position;
            this.playing = playing;
            this.repainting = repainting;
        }
    }
}
