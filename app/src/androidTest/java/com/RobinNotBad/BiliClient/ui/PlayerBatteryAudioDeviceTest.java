package com.RobinNotBad.BiliClient.ui;

import static org.junit.Assert.*;

import android.app.UiAutomation;
import android.content.Context;
import android.os.Build;
import android.view.accessibility.AccessibilityEvent;
import android.content.Intent;
import android.content.IntentFilter;
import android.content.SharedPreferences;
import android.os.BatteryManager;
import android.os.ParcelFileDescriptor;
import android.os.SystemClock;
import android.view.View;
import androidx.test.core.app.ActivityScenario;
import androidx.test.ext.junit.runners.AndroidJUnit4;
import androidx.test.platform.app.InstrumentationRegistry;
import com.RobinNotBad.BiliClient.R;
import com.RobinNotBad.BiliClient.util.IjkBackend;
import com.RobinNotBad.BiliClient.activity.player.PlayerActivity;
import com.RobinNotBad.BiliClient.activity.player.PlayerBatteryAudioPolicy;
import com.RobinNotBad.BiliClient.util.BatteryLowAlert;
import com.RobinNotBad.BiliClient.util.NetWorkUtil;
import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileInputStream;
import java.io.IOException;
import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.net.InetAddress;
import java.util.Map;
import java.util.concurrent.TimeoutException;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;
import tv.danmaku.ijk.media.player.AbstractMediaPlayer;
import tv.danmaku.ijk.media.player.IMediaPlayer;
import tv.danmaku.ijk.media.player.IjkMediaPlayer;
import okhttp3.MediaType;
import okhttp3.OkHttpClient;
import okhttp3.Protocol;
import okhttp3.Request;
import okhttp3.Response;
import okhttp3.ResponseBody;
import okhttp3.mockwebserver.Dispatcher;
import okhttp3.mockwebserver.MockResponse;
import okhttp3.mockwebserver.MockWebServer;
import okhttp3.mockwebserver.RecordedRequest;
import okio.Buffer;
import org.junit.Test;
import org.junit.runner.RunWith;

@RunWith(AndroidJUnit4.class)
public class PlayerBatteryAudioDeviceTest {
    private static final long AID = 790101L;
    private static final long CID = 790102L;
    private static final String[] PREF_KEYS = {
            "player_display", "player_codec", "player_from_last", "player_show_viewpoints",
            "player_subtitle_autoshow", "privacy_mode", "battery_low_alert_enable", IjkBackend.DASH_KEY,
            "battery_low_threshold", "wbi_mixin_key", "last_wbi_time",
            PlayerBatteryAudioPolicy.KEY_OPT_IN
    };

    @Test public void optInOfferSwitchesPlayingVideoToAudioAtTheCurrentPosition() throws Exception {
        Context context = InstrumentationRegistry.getInstrumentation().getTargetContext();
        SharedPreferences prefs = context.getSharedPreferences("default", Context.MODE_PRIVATE);
        Map<String, ?> previous = prefs.getAll();
        byte[] clip = readFixture(new File(context.getFilesDir(), "player-battery-audio-fixture.mp4"));
        AtomicReference<OkHttpClient> network = networkClient();
        OkHttpClient original = network.get();
        try (MockWebServer server = new MockWebServer()) {
            server.setDispatcher(new Dispatcher() {
                @Override public MockResponse dispatch(RecordedRequest req) {
                    return "/battery-test.mp4".equals(req.getPath()) ? serveMedia(req, clip)
                            : new MockResponse().setResponseCode(404);
                }
            });
            server.start(InetAddress.getByName("127.0.0.1"), 0);
            String media = "http://127.0.0.1:" + server.getPort() + "/battery-test.mp4";
            OkHttpClient fixtures = new OkHttpClient.Builder().addInterceptor(chain -> {
                Request req = chain.request();
                if (media.equals(req.url().toString()) && ("GET".equals(req.method()) || "HEAD".equals(req.method())))
                    return chain.proceed(req);
                return respondWithoutNetwork(req);
            }).build();
            network.set(fixtures);
            try {
                assertTrue(prefs.edit().putBoolean("player_display", true)
                        .putBoolean("player_codec", false).putBoolean("player_from_last", false)
                        .putBoolean("player_subtitle_autoshow", false).putBoolean("player_show_viewpoints", false)
                        .putBoolean("privacy_mode", true).putBoolean("battery_low_alert_enable", true)
                        .putInt("battery_low_threshold", 3).remove("wbi_mixin_key").remove("last_wbi_time")
                        .remove(PlayerBatteryAudioPolicy.KEY_OPT_IN).commit());
                battery("unplug");
                // Unplug only clears charger sources; it does not change the status on API 26/30.
                battery("set status " + BatteryManager.BATTERY_STATUS_DISCHARGING);
                battery("set level 15");
                Intent intent = new Intent(context, PlayerActivity.class)
                        .putExtra("url", media).putExtra("title", "合成音视频")
                        .putExtra("aid", AID).putExtra("cid", CID);
                try (ActivityScenario<PlayerActivity> scenario = ActivityScenario.launch(intent)) {
                    State initial = await(scenario, s -> s.ordinary && s.percent == 15
                            && !s.charging && s.eligible && s.playing && s.position >= 8000);
                    assertEquals("测试使用 20% 低电量阈值", 20, initial.threshold);
                    assertFalse("提示开关默认关闭", initial.enabled);
                    assertFalse("默认关闭时不应弹出提示", initial.offer);
                    battery("set level 80");
                    await(scenario, s -> s.percent == 80 && !s.charging && !s.offer);
                    assertTrue(prefs.edit().putBoolean(PlayerBatteryAudioPolicy.KEY_OPT_IN, true).commit());
                    battery("set status " + BatteryManager.BATTERY_STATUS_CHARGING);
                    await(scenario, s -> s.percent == 80 && s.charging && s.enabled);
                    battery("set level 15");
                    State charging = await(scenario, s -> s.percent == 15 && s.charging
                            && s.enabled && s.eligible && s.playing);
                    assertFalse("即使拔线，系统仍报告充电时也不应提示", charging.offer);
                    Intent sample = context.registerReceiver(null, new IntentFilter(Intent.ACTION_BATTERY_CHANGED));
                    assertNotNull("缺少系统电量广播", sample);
                    assertEquals(0, sample.getIntExtra(BatteryManager.EXTRA_PLUGGED, -1));
                    assertEquals(BatteryManager.BATTERY_STATUS_CHARGING,
                            sample.getIntExtra(BatteryManager.EXTRA_STATUS, -1));

                    battery("set status " + BatteryManager.BATTERY_STATUS_DISCHARGING);
                    await(scenario, s -> s.percent == 15 && !s.charging && s.enabled && s.offer);
                    AtomicReference<State> beforeClick = new AtomicReference<>();
                    scenario.onActivity(activity -> {
                        State before = state(activity);
                        assertTrue(before.playing && before.offer && before.video);
                        beforeClick.set(before);
                        View action = activity.findViewById(R.id.player_battery_offer_switch);
                        assertTrue("提示按钮未执行", action != null && action.performClick());
                    });
                    State before = beforeClick.get();
                    State after = await(scenario, s -> s.player != null && s.player != before.player
                            && s.audio && !s.video && !s.offer && s.playing);
                    // The position cache can briefly still show the old player. Require advancement
                    // near the pre-click position before playback from zero could catch up.
                    State advanced = await(scenario, 4400, s -> s.player == after.player && s.audio
                            && s.playing && s.position >= before.position + 650);
                    assertTrue("切换后位置不能过度超前", advanced.position <= before.position + 5500);
                }
            } finally {
                network.compareAndSet(fixtures, original);
                try { resetBattery(context); } finally { restorePrefs(prefs, previous); }
            }
        }
    }

    @Test public void stalledOnlineVodReloadsOnceAndResumesNearItsPosition() throws Exception {
        Context context = InstrumentationRegistry.getInstrumentation().getTargetContext();
        SharedPreferences prefs = context.getSharedPreferences("default", Context.MODE_PRIVATE);
        Map<String, ?> previous = prefs.getAll();
        byte[] clip = readFixture(new File(context.getFilesDir(), "player-battery-audio-fixture.mp4"));
        AtomicReference<OkHttpClient> network = networkClient();
        OkHttpClient original = network.get();
        AtomicInteger reloads = new AtomicInteger();
        try (MockWebServer server = new MockWebServer()) {
            server.setDispatcher(new Dispatcher() {
                @Override public MockResponse dispatch(RecordedRequest req) {
                    return req.getPath() != null && req.getPath().endsWith(".mp4")
                            ? serveMedia(req, clip) : new MockResponse().setResponseCode(404);
                }
            });
            server.start(InetAddress.getByName("127.0.0.1"), 0);
            String base = "http://127.0.0.1:" + server.getPort();
            OkHttpClient fixtures = new OkHttpClient.Builder().addInterceptor(chain -> {
                Request req = chain.request();
                if (req.url().encodedPath().equals("/x/player/wbi/playurl")
                        && Long.toString(AID).equals(req.url().queryParameter("avid"))
                        && Long.toString(CID).equals(req.url().queryParameter("cid"))) {
                    reloads.incrementAndGet();
                    String json = "{\"code\":0,\"data\":{\"timelength\":45000,\"quality\":32,"
                            + "\"durl\":[{\"url\":" + org.json.JSONObject.quote(base + "/replacement.mp4") + "}]}}";
                    return new Response.Builder().request(req).protocol(Protocol.HTTP_1_1)
                            .code(200).message("synthetic playback address")
                            .body(ResponseBody.create(MediaType.parse("application/json"), json)).build();
                }
                return respondWithoutNetwork(req);
            }).build();
            network.set(fixtures);
            try {
                assertTrue(prefs.edit().putBoolean("player_display", true)
                        .putBoolean("player_codec", false).putBoolean(IjkBackend.DASH_KEY, false)
                        .putBoolean("player_from_last", false).putBoolean("privacy_mode", true)
                        .putBoolean("player_subtitle_autoshow", false)
                        .putBoolean("player_show_viewpoints", false)
                        .putString("wbi_mixin_key", "01234567890123456789012345678901")
                        .putLong("last_wbi_time", System.currentTimeMillis()).commit());
                Intent launch = new Intent(context, PlayerActivity.class)
                        .putExtra("url", base + "/initial.mp4").putExtra("title", "缓冲恢复回归")
                        .putExtra("aid", AID).putExtra("cid", CID)
                        .putExtra("force_progress_ms", 8000);
                try (ActivityScenario<PlayerActivity> scenario = ActivityScenario.launch(launch)) {
                    State before = await(scenario, s -> s.playing && s.position >= 8500);
                    scenario.onActivity(activity -> simulateStoppedClock(activity, before));
                    State replacement = await(scenario, 14000,
                            s -> s.player != null && s.player != before.player && s.playing);
                    // From zero, this short sample window cannot catch up to the 8s+ checkpoint.
                    State advanced = await(scenario, 4400, s -> s.player == replacement.player
                            && s.playing && s.position >= before.position + 800);
                    assertTrue("重新取流后不能跳到远离断点的位置", advanced.position < before.position + 5000);
                    assertEquals("自动重取只能发出一次", 1, reloads.get());
                    scenario.onActivity(activity -> simulateStoppedClock(activity, advanced));
                    await(scenario, 4000, s -> !s.playing && s.player == null);
                    assertEquals("连续停住后应停在手动重试，不得再次取流", 1, reloads.get());
                    scenario.onActivity(activity -> {
                        android.widget.TextView status = activity.findViewById(R.id.loading_text0);
                        assertTrue(status.getText().toString().contains("点播放键重试"));
                    });
                }
            } finally {
                network.compareAndSet(fixtures, original);
                restorePrefs(prefs, previous);
            }
        }
    }

    @Test(timeout = 50000)
    public void rapidBackwardSeeksClearBufferingOnlyAfterPlaybackResumes() throws Exception {
        Context context = InstrumentationRegistry.getInstrumentation().getTargetContext();
        SharedPreferences prefs = context.getSharedPreferences("default", Context.MODE_PRIVATE);
        Map<String, ?> previous = prefs.getAll();
        byte[] clip = readFixture(new File(context.getFilesDir(), "player-battery-audio-fixture.mp4"));
        AtomicReference<OkHttpClient> network = networkClient();
        OkHttpClient original = network.get();
        try (MockWebServer server = new MockWebServer()) {
            server.setDispatcher(new Dispatcher() {
                @Override public MockResponse dispatch(RecordedRequest req) {
                    return "/backward-seek.mp4".equals(req.getPath()) ? serveMedia(req, clip)
                            : new MockResponse().setResponseCode(404);
                }
            });
            server.start(InetAddress.getByName("127.0.0.1"), 0);
            OkHttpClient fixtures = new OkHttpClient.Builder().addInterceptor(chain ->
                    respondWithoutNetwork(chain.request())).build();
            network.set(fixtures);
            try {
                assertTrue(prefs.edit().putBoolean("player_display", true)
                        .putBoolean("player_codec", false).putBoolean(IjkBackend.DASH_KEY, false)
                        .putBoolean("player_from_last", false).putBoolean("privacy_mode", true)
                        .putBoolean("player_subtitle_autoshow", false)
                        .putBoolean("player_show_viewpoints", false)
                        .remove(PlayerBatteryAudioPolicy.KEY_OPT_IN).commit());
                Intent intent = new Intent(context, PlayerActivity.class)
                        .putExtra("url", "http://127.0.0.1:" + server.getPort() + "/backward-seek.mp4")
                        .putExtra("title", "向后跳播回归").putExtra("aid", AID).putExtra("cid", CID)
                        .putExtra("force_progress_ms", 14000);
                try (ActivityScenario<PlayerActivity> scenario = ActivityScenario.launch(intent)) {
                    State before = await(scenario, s -> s.playing && s.position >= 14500);
                    Method seek = PlayerActivity.class.getDeclaredMethod("seekToPosition", long.class);
                    Method buffering = PlayerActivity.class.getDeclaredMethod("showBuffering");
                    seek.setAccessible(true);
                    buffering.setAccessible(true);
                    Field listenerField = AbstractMediaPlayer.class.getDeclaredField("mOnInfoListener");
                    listenerField.setAccessible(true);
                    AtomicReference<IMediaPlayer.OnInfoListener> previousInfo = new AtomicReference<>();
                    IjkMediaPlayer player = (IjkMediaPlayer) before.player;
                    try {
                        scenario.onActivity(activity -> {
                            try {
                                IMediaPlayer.OnInfoListener delegate =
                                        (IMediaPlayer.OnInfoListener) listenerField.get(player);
                                previousInfo.set(delegate);
                                assertNotNull("The production IJK callback must be installed", delegate);
                                // Emulate the reported missing BUFFERING_END without replacing seek or playback.
                                player.setOnInfoListener((mp, what, extra) ->
                                        what != IMediaPlayer.MEDIA_INFO_BUFFERING_END
                                                && delegate.onInfo(mp, what, extra));
                                buffering.invoke(activity);
                                assertTrue("Buffering overlay must initially be visible",
                                        visible(activity, R.id.loading_info));
                                seek.invoke(activity, 9000L);
                                seek.invoke(activity, 3500L);
                                assertTrue("The timestamp jump alone must not dismiss the overlay",
                                        visible(activity, R.id.loading_info));
                            } catch (ReflectiveOperationException e) {
                                throw new AssertionError(e);
                            }
                        });
                        // Require actual progress near the second target, far below the pre-seek anchor.
                        // Without the fix the overlay is gated at the old 14.5s+ position.
                        AtomicInteger advanced = new AtomicInteger();
                        await(scenario, 9000, s -> {
                            if (s.player != player || !s.playing || s.position < 4000 || s.position >= 11000)
                                return false;
                            if (advanced.get() == 0) advanced.set(s.position);
                            return s.position >= advanced.get() + 800;
                        });
                        scenario.onActivity(activity -> assertFalse("The clock advanced after a backward seek",
                                visible(activity, R.id.loading_info)));
                    } finally {
                        scenario.onActivity(activity -> {
                            if (previousInfo.get() != null) player.setOnInfoListener(previousInfo.get());
                        });
                    }
                }
            } finally {
                network.compareAndSet(fixtures, original);
                restorePrefs(prefs, previous);
            }
        }
    }

    private static void simulateStoppedClock(PlayerActivity activity, State frozen) {
        try {
            IjkMediaPlayer nativePlayer = (IjkMediaPlayer) frozen.player;
            nativePlayer.pause(); // Native clock stops while the UI still intends to play.
            Method probe = PlayerActivity.class.getDeclaredMethod(
                    "checkMidstreamPlayback", IjkMediaPlayer.class, int.class, long.class);
            probe.setAccessible(true);
            // Drive the same sampled-clock callback at 1s intervals without dragging CI out.
            long start = SystemClock.elapsedRealtime() + 5000L;
            for (long ms = 0; ms <= 25_000; ms += 1000) {
                probe.invoke(activity, nativePlayer, frozen.position, start + ms);
            }
        } catch (ReflectiveOperationException error) {
            throw new AssertionError(error);
        }
    }

    private static Response respondWithoutNetwork(Request req) {
        String body = "{\"code\":-400,\"data\":null}";
        int code = 404;
        if ("GET".equals(req.method()) && "api.bilibili.com".equals(req.url().host())) {
            String path = req.url().encodedPath();
            if ("/x/player/wbi/v2".equals(path)
                    && Long.toString(AID).equals(req.url().queryParameter("aid"))
                    && Long.toString(CID).equals(req.url().queryParameter("cid"))) {
                code = 200;
                body = "{\"code\":0,\"data\":{\"aid\":" + AID + ",\"cid\":" + CID + ",\"view_points\":[]}}";
            } else if ("/x/web-interface/nav".equals(path)) {
                String asset = "https://example.invalid/00000000000000000000000000000000.png";
                code = 200;
                body = "{\"code\":0,\"data\":{\"wbi_img\":{\"img_url\":\"" + asset
                        + "\",\"sub_url\":\"" + asset + "\"}}}";
            }
        }
        return new Response.Builder().request(req).protocol(Protocol.HTTP_1_1).code(code)
                .message(code == 200 ? "OK" : "Offline fixture")
                .body(ResponseBody.create(MediaType.parse("application/json"), body)).build();
    }

    static MockResponse serveMedia(RecordedRequest req, byte[] media) {
        String range = req.getHeader("Range");
        int first = 0, last = media.length - 1;
        MockResponse result = new MockResponse().setHeader("Content-Type", "video/mp4")
                .setHeader("Accept-Ranges", "bytes");
        if (range != null) {
            if (!range.matches("bytes=[0-9]+-[0-9]*")) return new MockResponse().setResponseCode(416);
            String[] bounds = range.substring(6).split("-", -1);
            first = Integer.parseInt(bounds[0]);
            if (!bounds[1].isEmpty()) last = Math.min(last, Integer.parseInt(bounds[1]));
            if (first > last) return new MockResponse().setResponseCode(416);
            result.setResponseCode(206).setHeader("Content-Range",
                    "bytes " + first + "-" + last + "/" + media.length);
        }
        int length = last - first + 1;
        if (!"HEAD".equals(req.getMethod()))
            result.setBody(new Buffer().write(media, first, length));
        return result.setHeader("Content-Length", length);
    }

    static byte[] readFixture(File file) throws IOException {
        assertTrue("Missing generated H.264+AAC fixture", file.isFile() && file.length() > 0
                && file.length() <= 8 * 1024 * 1024);
        try (FileInputStream input = new FileInputStream(file);
             ByteArrayOutputStream out = new ByteArrayOutputStream()) {
            byte[] buffer = new byte[8192];
            for (int n; (n = input.read(buffer)) != -1; ) out.write(buffer, 0, n);
            return out.toByteArray();
        }
    }

    @SuppressWarnings("unchecked")
    static AtomicReference<OkHttpClient> networkClient() throws Exception {
        Field field = NetWorkUtil.class.getDeclaredField("INSTANCE");
        field.setAccessible(true);
        return (AtomicReference<OkHttpClient>) field.get(null);
    }

    // On API 30 Wear, restoring AC can start ChargingActivity asynchronously,
    // overtaking the next ActivityScenario.launch. Observe the transition before
    // returning from teardown. Never inject input or dismiss a system window.
    private static void resetBattery(Context context) throws IOException {
        if (Build.VERSION.SDK_INT != 30
                || !"round".equals(InstrumentationRegistry.getArguments().getString("shape"))
                || !context.getPackageManager().hasSystemFeature("android.hardware.type.watch")) {
            battery("reset");
            return;
        }
        boolean[] started = {false};
        try {
            UiAutomation ui = InstrumentationRegistry.getInstrumentation().getUiAutomation();
            AccessibilityEvent event = ui.executeAndWaitForEvent(() -> {
                started[0] = true;
                try {
                    battery("reset");
                } catch (IOException failure) {
                    throw new IllegalStateException("battery reset failed", failure);
                }
            }, e -> e.getEventType() == AccessibilityEvent.TYPE_WINDOW_STATE_CHANGED
                    && "com.google.android.wearable.sysui".equals(e.getPackageName())
                    && "com.google.android.clockwork.sysui.experiences.charging.ChargingActivity"
                            .equals(e.getClassName()), 3000);
            event.recycle();
            android.util.Log.i("WearProbe", "battery reset: charging window observed");
        } catch (TimeoutException absent) {
            // A reset does not always reconnect power. No window is required.
            android.util.Log.i("WearProbe", "battery reset: no charging window observed");
        } finally {
            // Even if UiAutomation fails before scheduling the action, restore power.
            if (!started[0]) battery("reset");
        }
    }

    private static void battery(String args) throws IOException {
        try (FileInputStream output = new ParcelFileDescriptor.AutoCloseInputStream(
                InstrumentationRegistry.getInstrumentation().getUiAutomation()
                        .executeShellCommand("dumpsys battery " + args))) {
            byte[] buffer = new byte[256];
            while (output.read(buffer) != -1) { }
        }
    }

    private static void restorePrefs(SharedPreferences prefs, Map<String, ?> previous) {
        SharedPreferences.Editor editor = prefs.edit();
        for (String key : PREF_KEYS) {
            Object value = previous.get(key);
            if (value instanceof Boolean) editor.putBoolean(key, (Boolean) value);
            else if (value instanceof Integer) editor.putInt(key, (Integer) value);
            else if (value instanceof Long) editor.putLong(key, (Long) value);
            else if (value instanceof String) editor.putString(key, (String) value);
            else editor.remove(key);
        }
        assertTrue(editor.commit());
    }

    private interface Condition { boolean test(State state); }

    private static State await(ActivityScenario<PlayerActivity> scenario, Condition condition) {
        return await(scenario, 22000, condition);
    }

    private static State await(ActivityScenario<PlayerActivity> scenario, long timeoutMs, Condition condition) {
        long deadline = SystemClock.elapsedRealtime() + timeoutMs;
        AtomicReference<State> observed = new AtomicReference<>();
        do {
            scenario.onActivity(activity -> observed.set(state(activity)));
            if (condition.test(observed.get())) return observed.get();
            SystemClock.sleep(70);
        } while (SystemClock.elapsedRealtime() < deadline);
        throw new AssertionError("Playback condition timed out: " + observed.get());
    }

    private static boolean visible(PlayerActivity activity, int id) {
        View view = activity.findViewById(id);
        return view != null && view.getVisibility() == View.VISIBLE && view.isShown();
    }

    private static Object field(PlayerActivity activity, String name) throws ReflectiveOperationException {
        Field field = PlayerActivity.class.getDeclaredField(name);
        field.setAccessible(true);
        return field.get(activity);
    }

    private static boolean gate(PlayerActivity activity, String name) throws ReflectiveOperationException {
        Method method = PlayerActivity.class.getDeclaredMethod(name);
        method.setAccessible(true);
        return (boolean) method.invoke(activity);
    }

    private static State state(PlayerActivity activity) {
        try {
            return new State((int) field(activity, "video_now"), (int) field(activity, "batteryOfferPercent"),
                    (boolean) field(activity, "isPlaying"), (long) field(activity, "batteryOfferOrdinaryAid") == AID
                    && (long) field(activity, "batteryOfferOrdinaryCid") == CID,
                    visible(activity, R.id.player_battery_offer_switch), visible(activity, R.id.videoArea),
                    visible(activity, R.id.audio_only_layout), field(activity, "ijkPlayer"),
                    (boolean) field(activity, "batteryOfferCharging"), gate(activity, "batteryAudioOfferEnabled"),
                    gate(activity, "batteryAudioEligible"), BatteryLowAlert.thresholdPercent());
        } catch (ReflectiveOperationException e) {
            throw new AssertionError(e);
        }
    }

    private static final class State {
        final int position, percent, threshold;
        final boolean playing, ordinary, offer, video, audio, charging, enabled, eligible;
        final Object player;
        State(int position, int percent, boolean playing, boolean ordinary, boolean offer, boolean video,
              boolean audio, Object player, boolean charging, boolean enabled, boolean eligible, int threshold) {
            this.position = position;
            this.percent = percent;
            this.playing = playing;
            this.ordinary = ordinary;
            this.offer = offer;
            this.video = video;
            this.audio = audio;
            this.player = player;
            this.charging = charging;
            this.enabled = enabled;
            this.eligible = eligible;
            this.threshold = threshold;
        }
        @Override public String toString() {
            return "ms=" + position + ", battery=" + percent + ", playing=" + playing
                    + ", ordinary=" + ordinary + ", offer=" + offer + ", audio=" + audio
                    + ", charging=" + charging + ", enabled=" + enabled + ", eligible=" + eligible
                    + ", threshold=" + threshold;
        }
    }
}
