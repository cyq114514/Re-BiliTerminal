package com.RobinNotBad.BiliClient.ui;

import static org.junit.Assert.*;

import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;
import android.graphics.Bitmap;
import android.graphics.Color;
import android.os.SystemClock;
import android.view.TextureView;

import androidx.test.core.app.ActivityScenario;
import androidx.test.ext.junit.runners.AndroidJUnit4;
import androidx.test.platform.app.InstrumentationRegistry;

import com.RobinNotBad.BiliClient.activity.player.PlayerActivity;
import com.RobinNotBad.BiliClient.util.IjkBackend;
import com.RobinNotBad.BiliClient.util.NetWorkUtil;

import org.junit.Test;
import org.junit.runner.RunWith;

import java.io.DataInputStream;
import java.io.File;
import java.io.FileInputStream;
import java.lang.reflect.Field;
import java.net.InetAddress;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Map;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;

import okhttp3.MediaType;
import okhttp3.OkHttpClient;
import okhttp3.Protocol;
import okhttp3.Response;
import okhttp3.ResponseBody;
import okhttp3.mockwebserver.Dispatcher;
import okhttp3.mockwebserver.MockResponse;
import okhttp3.mockwebserver.MockWebServer;
import okhttp3.mockwebserver.RecordedRequest;
import okio.Buffer;
import tv.danmaku.ijk.media.player.IjkMediaPlayer;
import tv.danmaku.ijk.media.player.misc.ITrackInfo;

/** Same encoded packets. Red before 60s; green after. A prepared player alone cannot pass. */
@RunWith(AndroidJUnit4.class)
public class DashStartupDeviceTest {
    private static final int TARGET_MS = 64_800;
    private static final String[] KEYS = {"player_display", "player_codec", IjkBackend.DASH_KEY,
            "player_from_last", "player_subtitle_autoshow", "player_show_viewpoints",
            "player_speed_remember", "privacy_mode"};

    @Test(timeout = 90000)
    public void mp4AndDashRenderAt1080pAfterSlowResumeRanges() throws Exception {
        runFixture(false);
    }

    @Test(timeout = 60000)
    public void failedDashOpenFallsBackOnceAndKeepsTheResumePosition() throws Exception {
        runFixture(true);
    }

    private void runFixture(boolean fallback) throws Exception {
        Context context = InstrumentationRegistry.getInstrumentation().getTargetContext();
        SharedPreferences prefs = context.getSharedPreferences("default", Context.MODE_PRIVATE);
        Map<String, ?> original = prefs.getAll();
        AtomicReference<OkHttpClient> client = network();
        AtomicReference<String> replacement = new AtomicReference<>();
        AtomicInteger reloads = new AtomicInteger();
        OkHttpClient offline = new OkHttpClient.Builder().addInterceptor(chain -> {
            okhttp3.HttpUrl url = chain.request().url();
            boolean request = fallback && "api.bilibili.com".equals(url.host())
                    && "/x/player/wbi/playurl".equals(url.encodedPath())
                    && "790201".equals(url.queryParameter("avid")) && "790202".equals(url.queryParameter("cid"));
            if (request) reloads.incrementAndGet();
            boolean single = request && "1".equals(url.queryParameter("fnval")) && replacement.get() != null;
            String body = single ? "{\"code\":0,\"data\":{\"timelength\":84000,\"quality\":80,"
                    + "\"durl\":[{\"url\":" + org.json.JSONObject.quote(replacement.get()) + "}]}}"
                    : "{\"code\":-400}";
            return new Response.Builder().request(chain.request()).protocol(Protocol.HTTP_1_1)
                    .code(single ? 200 : 404).message("Offline")
                    .body(ResponseBody.create(MediaType.parse("application/json"), body)).build();
        }).build();
        OkHttpClient previous = client.getAndSet(offline);
        try {
            assertTrue(prefs.edit().putBoolean("player_display", true)
                    .putBoolean("player_codec", false).putBoolean("player_from_last", true)
                    .putBoolean("player_subtitle_autoshow", false).putBoolean("player_show_viewpoints", false)
                    .putBoolean("player_speed_remember", false).putBoolean("privacy_mode", true).commit());
            if (fallback) {
                assertTrue(prefs.edit().putString("wbi_mixin_key", "01234567890123456789012345678901")
                        .putLong("last_wbi_time", System.currentTimeMillis()).commit());
                resume(context, prefs, false, replacement);
                assertEquals("Must request a single MP4 fallback", 1, reloads.get());
            } else {
                resume(context, prefs, false, null);
                resume(context, prefs, true, null);
            }
        } finally {
            client.compareAndSet(offline, previous);
            SharedPreferences.Editor restore = prefs.edit();
            for (String key : KEYS) {
                Object v = original.get(key);
                if (v instanceof Boolean) restore.putBoolean(key, (Boolean) v);
                else restore.remove(key);
            }
            if (fallback) {
                for (String key : new String[]{"wbi_mixin_key", "last_wbi_time"}) {
                    Object v = original.get(key);
                    if (v instanceof Long) restore.putLong(key, (Long) v);
                    else if (v instanceof String) restore.putString(key, (String) v);
                    else restore.remove(key);
                }
            }
            assertTrue(restore.commit());
        }
    }

    private void resume(Context context, SharedPreferences prefs, boolean dash,
                        AtomicReference<String> replacement) throws Exception {
        boolean fallback = replacement != null;
        AtomicInteger failures = new AtomicInteger();
        assertTrue(prefs.edit().putBoolean(IjkBackend.DASH_KEY, dash || fallback).commit());
        byte[] video = read(context, dash ? "v" : "mux");
        byte[] audio = dash ? read(context, "a") : null;
        AtomicInteger deepVideo = new AtomicInteger(), deepAudio = new AtomicInteger(), backups = new AtomicInteger();
        try (MockWebServer server = new MockWebServer()) {
            server.setDispatcher(new Dispatcher() {
                @Override public MockResponse dispatch(RecordedRequest req) {
                    String path = req.getPath();
                    if (fallback && "/unavailable.mp4".equals(path)) {
                        failures.incrementAndGet();
                        return new MockResponse().setResponseCode(404);
                    }
                    boolean sound = path != null && path.startsWith("/a.mp4");
                    byte[] bytes = sound ? audio : video;
                    if (bytes == null || path == null || (!sound && !path.startsWith("/v.mp4")))
                        return new MockResponse().setResponseCode(404);
                    int start = 0, end = bytes.length - 1;
                    MockResponse response = new MockResponse().setHeader("Accept-Ranges", "bytes")
                            .setHeader("Content-Type", sound ? "audio/mp4" : "video/mp4");
                    String range = req.getHeader("Range");
                    if (range != null) {
                        if (!range.matches("bytes=[0-9]+-[0-9]*")) return new MockResponse().setResponseCode(416);
                        String[] offsets = range.substring(6).split("-", -1);
                        start = Integer.parseInt(offsets[0]);
                        if (!offsets[1].isEmpty()) end = Math.min(end, Integer.parseInt(offsets[1]));
                        if (start > end) return new MockResponse().setResponseCode(416);
                        response.setResponseCode(206).setHeader("Content-Range",
                                "bytes " + start + "-" + end + "/" + bytes.length);
                    }
                    // FFmpeg checks the last four bytes for an mfra during prepare.
                    // Never mistake that probe for this fixture's ~77% history seek.
                    if (start >= bytes.length / 2 && start < bytes.length - 4096) {
                        (sound ? deepAudio : deepVideo).incrementAndGet();
                        if (path.contains("backup")) backups.incrementAndGet();
                        else response.setBodyDelay(1500, TimeUnit.MILLISECONDS);
                    }
                    if (!"HEAD".equals(req.getMethod()))
                        response.setBody(new Buffer().write(bytes, start, end - start + 1));
                    return response.setHeader("Content-Length", end - start + 1);
                }
            });
            server.start(InetAddress.getByName("127.0.0.1"), 0);
            String base = "http://127.0.0.1:" + server.getPort();
            Intent launch = new Intent(context, PlayerActivity.class)
                    .putExtra("url", base + "/v.mp4")
                    .putExtra("aid", 790201L).putExtra("cid", 790202L)
                    .putExtra("title", "1080P 续播验证").putExtra("durationMs", 84_000L)
                    .putExtra("actualQuality", 80).putExtra("requestedQuality", 80)
                    .putExtra("progress", TARGET_MS);
            if (dash) {
                launch.putExtra("dashAudio", base + "/a.mp4");
                for (String track : new String[]{"video", "audio"}) {
                    String name = track.equals("video") ? "/v.mp4" : "/a.mp4";
                    launch.putStringArrayListExtra(track + "Candidates",
                            new ArrayList<>(Collections.singletonList(base + name + "?backup=1")));
                }
            }
            if (fallback) {
                replacement.set(base + "/v.mp4");
                launch.putExtra("url", base + "/unavailable.mp4").putExtra("dashAudio", base + "/missing.m4a");
            }
            long started = SystemClock.elapsedRealtime();
            try (ActivityScenario<PlayerActivity> scenario = ActivityScenario.launch(launch)) {
                Observation observation = new Observation();
                while (SystemClock.elapsedRealtime() - started < 25_000) {
                    scenario.onActivity(a -> observation.poll(a, started, dash));
                    if (observation.advancing) break;
                    SystemClock.sleep(60);
                }
                String line = "DASH_STARTUP mode=" + (fallback ? "fallback" : dash ? "dash" : "mp4")
                        + " targetMs=" + TARGET_MS + " renderedSampleMs=" + observation.rendered
                        + " greenFrameSampleMs=" + observation.green + " firstGreenPosition=" + observation.firstPosition
                        + " finalPosition=" + observation.position + " videoDeep=" + deepVideo.get()
                        + " audioDeep=" + deepAudio.get() + " backup=" + backups.get();
                android.util.Log.i("DashStartupTest", line);
                System.out.println(line);
                assertTrue("No actual target frame and continuing clock: " + line, observation.advancing);
                if (fallback) assertTrue("Initial failed DASH stream was not requested", failures.get() > 0);
                assertTrue("Target video Range was not exercised: " + line, deepVideo.get() > 0);
                if (dash) {
                    assertTrue("Target audio Range was not exercised: " + line, deepAudio.get() > 0);
                    assertTrue("No alternate requested on slow primary: " + line, backups.get() > 0);
                } else assertEquals("Unexpected MP4 backup", 0, backups.get());
            }
        }
    }

    private static final class Observation {
        long rendered = -1, green = -1, firstPosition = -1, position;
        boolean advancing;
        IjkMediaPlayer firstPlayer;

        void poll(PlayerActivity activity, long started, boolean dash) {
            try {
                IjkMediaPlayer p = (IjkMediaPlayer) readField(activity, "ijkPlayer");
                if (p == null || !(boolean) readField(activity, "isPrepared")) return;
                if (firstPlayer == null) firstPlayer = p;
                assertSame("Unexpected player restart", firstPlayer, p);
                assertEquals("Unexpected source fallback", dash, readField(activity, "dashAudio") != null);
                if (!(boolean) readField(activity, "hasRenderedVideo")) return;
                if (rendered < 0) rendered = SystemClock.elapsedRealtime() - started;
                TextureView texture = (TextureView) readField(activity, "textureView");
                if (texture == null || !texture.isAvailable()) return;
                position = p.getCurrentPosition();
                Bitmap b = texture.getBitmap(32, 18);
                if (b == null) return;
                int pixel = b.getPixel(16, 9);
                b.recycle();
                if (Color.green(pixel) < 140 || Color.red(pixel) > 100 || Color.blue(pixel) > 100) return;
                if (green < 0) {
                    assertEquals(1920, p.getVideoWidth());
                    assertEquals(1080, p.getVideoHeight());
                    boolean sound = false;
                    for (ITrackInfo track : p.getTrackInfo()) sound |= track.getTrackType() == ITrackInfo.MEDIA_TRACK_TYPE_AUDIO;
                    assertTrue("Audio track missing", sound);
                    green = SystemClock.elapsedRealtime() - started;
                }
                if (position < TARGET_MS - 1000 || !p.isPlaying()) return;
                assertTrue("Resume position too far from target: " + position, position < TARGET_MS + 8000);
                if (firstPosition < 0) firstPosition = position;
                advancing = position >= firstPosition + 700;
            } catch (ReflectiveOperationException e) {
                throw new AssertionError(e);
            }
        }
    }

    private static byte[] read(Context context, String name) throws Exception {
        File f = new File(context.getFilesDir(), "resume-" + name + ".mp4");
        assertTrue("Missing/invalid synthetic fixture: " + name, f.isFile() && f.length() > 0 && f.length() < 8_388_608);
        byte[] bytes = new byte[(int) f.length()];
        try (DataInputStream in = new DataInputStream(new FileInputStream(f))) { in.readFully(bytes); }
        return bytes;
    }

    @SuppressWarnings("unchecked")
    private static AtomicReference<OkHttpClient> network() throws Exception {
        Field f = NetWorkUtil.class.getDeclaredField("INSTANCE");
        f.setAccessible(true);
        return (AtomicReference<OkHttpClient>) f.get(null);
    }

    private static Object readField(PlayerActivity a, String name) throws ReflectiveOperationException {
        Field f = PlayerActivity.class.getDeclaredField(name);
        f.setAccessible(true);
        return f.get(a);
    }
}
