package com.RobinNotBad.BiliClient.ui;

import android.app.Instrumentation;
import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;
import android.graphics.Bitmap;
import android.os.SystemClock;
import android.os.Build;
import android.os.Bundle;
import android.widget.SeekBar;
import android.view.TextureView;
import android.view.View;
import android.widget.TextView;

import androidx.test.ext.junit.runners.AndroidJUnit4;
import androidx.test.platform.app.InstrumentationRegistry;

import com.RobinNotBad.BiliClient.R;
import com.RobinNotBad.BiliClient.activity.video.shortvideo.ShortVideoPlayerActivity;

import org.junit.Test;
import org.junit.runner.RunWith;
import java.io.File;
import java.net.InetAddress;
import java.util.Map;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;
import okhttp3.*;
import okhttp3.mockwebserver.*;
import static org.junit.Assert.*;

/** Real short-feed screen and native IJK. Only the feed/playurl replies and CDN are fixtures. */
@RunWith(AndroidJUnit4.class)
public class ShortVideoLoadDeviceTest {
    @Test(timeout=65000) public void expiredSourceIsReacquiredThenRenders() throws Exception { run(InstrumentationRegistry.getInstrumentation(), false); }
    @Test(timeout=65000) public void repeatedExpiredAddressStopsUntilUserRetries() throws Exception { run(InstrumentationRegistry.getInstrumentation(), true); }

    @Test(timeout=65000) public void softwareOnlyRecoversAndRendersUsingAllowedTransport() throws Exception {
        run(InstrumentationRegistry.getInstrumentation(), false, Build.VERSION.SDK_INT < 23);
    }

    // Entry for the existing API 19/21/28 IJK matrix; apply the same pixel/clock checks on all three.
    public static String run(Instrumentation runner, Bundle args) throws Exception {
        assertEquals(Integer.parseInt(args.getString("expectedSdk")), Build.VERSION.SDK_INT);
        boolean legacySoft = "native-soft".equals(args.getString("shortTransport"));
        if (legacySoft) assertTrue(Build.VERSION.SDK_INT < 23);
        run(runner, false, Build.VERSION.SDK_INT < 23, legacySoft);
        return "PASS SHORT-TRANSPORT api=" + Build.VERSION.SDK_INT + " pixels+clock credentials=0 mode=" + (legacySoft ? "native-soft" : Build.VERSION.SDK_INT < 23 ? "transport" : "relay-refresh");
    }

    static void run(Instrumentation runner, boolean sameOnRefresh) throws Exception {
        run(runner, sameOnRefresh, false);
    }

    private static void run(Instrumentation runner, boolean sameOnRefresh, boolean transport) throws Exception {
        run(runner, sameOnRefresh, transport, false);
    }

    private static void run(Instrumentation runner, boolean sameOnRefresh, boolean transport, boolean legacySoft) throws Exception {
        run(runner, sameOnRefresh, transport, legacySoft, false);
    }

    static void enhanced(Instrumentation runner) throws Exception {
        run(runner, false, false, false, true);
    }

    private static void run(Instrumentation runner, boolean sameOnRefresh, boolean transport,
                            boolean legacySoft, boolean enhanced) throws Exception {
        Context ctx = runner.getTargetContext();
        SharedPreferences prefs = ctx.getSharedPreferences("default", Context.MODE_PRIVATE);
        Map<String, ?> before = prefs.getAll();
        String[] keys = {"short_video_home_feed","short_video_prebuffer","player_codec","short_video_seen_aids","wbi_mixin_key","last_wbi_time","short_video_fork_policy"};
        byte[] media = PlayerBatteryAudioDeviceTest.readFixture(new File(ctx.getFilesDir(),"player-battery-audio-fixture.mp4"));
        AtomicInteger rejects = new AtomicInteger(), reads = new AtomicInteger(), queries = new AtomicInteger();
        AtomicReference<String> qn = new AtomicReference<>();
        AtomicBoolean wrongRequest = new AtomicBoolean();
        AtomicReference<ShortVideoPlayerActivity> page = new AtomicReference<>();
        AtomicInteger credentials = new AtomicInteger();
        AtomicInteger hops = new AtomicInteger();
        java.util.concurrent.CountDownLatch injected = new java.util.concurrent.CountDownLatch(1);
        AtomicReference<OkHttpClient> process = PlayerBatteryAudioDeviceTest.networkClient();
        try (MockWebServer cdn = new MockWebServer()) {
            cdn.setDispatcher(new okhttp3.mockwebserver.Dispatcher() {
                @Override public MockResponse dispatch(RecordedRequest req) {
                    if (req.getHeader("Cookie") != null || req.getHeader("Authorization") != null) credentials.incrementAndGet();
                    if ("/switch.mp4".equals(req.getPath())) {
                        // Observe the real fragment's chosen transport, rather than guessing it from IJK headers.
                        AtomicBoolean switched = new AtomicBoolean();
                        runner.runOnMainSync(() -> {
                            ShortVideoPlayerActivity activity = page.get();
                            if (activity == null) return;
                            try {
                                java.lang.reflect.Field feed = ShortVideoPlayerActivity.class.getDeclaredField("feedFragment");
                                feed.setAccessible(true);
                                Object fragment = feed.get(activity);
                                if (fragment == null) return;
                                java.lang.reflect.Field proxy = fragment.getClass().getDeclaredField("activeProxy");
                                proxy.setAccessible(true);
                                boolean relayed = proxy.get(fragment) != null;
                                if (legacySoft) {
                                    // Deliberately reject working-from-Java. The original native+SW
                                    // path must survive even when the other transport cannot open.
                                    java.lang.reflect.Field attempts = fragment.getClass().getDeclaredField("attempts");
                                    attempts.setAccessible(true);
                                    Object plan = attempts.get(fragment);
                                    java.lang.reflect.Method soft = plan.getClass().getDeclaredMethod("soft");
                                    soft.setAccessible(true);
                                    switched.set(!relayed && Boolean.TRUE.equals(soft.invoke(plan)));
                                } else switched.set(relayed != (Build.VERSION.SDK_INT >= 23));
                            } catch (ReflectiveOperationException e) { throw new AssertionError(e); }
                        });
                        if (!switched.get()) { rejects.incrementAndGet(); return new MockResponse().setResponseCode(403); }
                        reads.incrementAndGet();
                        return PlayerBatteryAudioDeviceTest.serveMedia(req, media);
                    }
                    if ("/expired.mp4".equals(req.getPath())) {
                        rejects.incrementAndGet();
                        return new MockResponse().setResponseCode(403);
                    }
                    if ("/fresh.mp4".equals(req.getPath())) {
                        reads.incrementAndGet();
                        return PlayerBatteryAudioDeviceTest.serveMedia(req, media);
                    }
                    return new MockResponse().setResponseCode(404);
                }
            });
            cdn.start(InetAddress.getByName("127.0.0.1"), 0);
            OkHttpClient fixture = new OkHttpClient.Builder().addInterceptor(chain -> {
                Request req = chain.request();
                HttpUrl url = req.url();
                String path = url.encodedPath(), json = "{\"code\":-404}";
                if ("/x/v2/feed/index/story".equals(path)) {
                    json = "{\"code\":0,\"data\":{\"items\":[{\"goto\":\"vertical_av\",\"title\":\"离线短视频\","
                            + "\"player_args\":{\"aid\":972011,\"cid\":972012,\"duration\":45}}]}}";
                } else if (path.endsWith("/playurl")) {
                    String quality = url.queryParameter("qn");
                    if (!"972011".equals(url.queryParameter("avid")) || !"972012".equals(url.queryParameter("cid"))
                            || !"1".equals(url.queryParameter("fnval")) || quality == null
                            || (qn.get() != null && !qn.get().equals(quality))) wrongRequest.set(true);
                    qn.set(quality);
                    boolean expired = queries.incrementAndGet() <= (sameOnRefresh ? 2 : 1);
                    if (enhanced) {
                        try {
                            if (!injected.await(10, java.util.concurrent.TimeUnit.SECONDS))
                                throw new java.io.IOException("missing instance fixture");
                        } catch (InterruptedException stop) {
                            Thread.currentThread().interrupt();
                            throw new java.io.IOException(stop);
                        }
                    }
                    json = "{\"code\":0,\"data\":{\"timelength\":45000,\"quality\":32,\"durl\":[{\"url\":\""
                            + (enhanced ? "https://fixture.bilivideo.com" + (expired ? "/expired.mp4" : "/fresh.mp4")
                            : cdn.url(transport ? "/switch.mp4" : expired ? "/expired.mp4" : "/fresh.mp4")) + "\"}]}}";
                }
                return new Response.Builder().request(req).protocol(Protocol.HTTP_1_1).code(200).message("fixture")
                        .body(ResponseBody.create(MediaType.parse("application/json"),json)).build();
            }).build();
            OkHttpClient saved = process.getAndSet(fixture);
            try {
                // No saved key exercises the production default. Old tests remain explicit OFF.
                assertTrue((enhanced ? prefs.edit().remove(keys[6]) : prefs.edit().putBoolean(keys[6], false)).commit());
                assertEquals(enhanced, com.RobinNotBad.BiliClient.util.IjkBackend.shortVideoForkPolicy());
                assertTrue(prefs.edit().putBoolean(keys[0], false).putBoolean(keys[1], false)
                        .putBoolean(keys[2], legacySoft).remove(keys[3])
                        .putString(keys[4], "01234567890123456789012345678901")
                        .putLong(keys[5], System.currentTimeMillis()).commit());
                Intent intent = new Intent(ctx, ShortVideoPlayerActivity.class).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
                ShortVideoPlayerActivity activity = (ShortVideoPlayerActivity) runner.startActivitySync(intent);
                page.set(activity);
                try {
                    if (enhanced) {
                        OkHttpClient loopback = new OkHttpClient.Builder().followRedirects(false)
                                .proxy(java.net.Proxy.NO_PROXY).build();
                        Interceptor origin = call -> {
                            Request req = call.request();
                            if (req.header("Cookie") != null || req.header("Authorization") != null)
                                credentials.incrementAndGet();
                            String host = req.url().host();
                            if ("fixture.bilivideo.com".equals(host)) {
                                hops.incrementAndGet();
                                return new Response.Builder().request(req).protocol(Protocol.HTTP_1_1)
                                        .code(302).message("fixture").header("Set-Cookie","ignored=fixture; Domain=bilivideo.com")
                                        .header("Location", "https://mirror.bilivideo.com" + req.url().encodedPath())
                                        .body(ResponseBody.create(null, new byte[0])).build();
                            }
                            if (!"mirror.bilivideo.com".equals(host) || !req.url().isHttps()
                                    || !req.url().encodedPath().matches("/(expired|fresh)[.]mp4"))
                                throw new java.io.IOException("unexpected fixture request");
                            return loopback.newCall(req.newBuilder().url(cdn.url(req.url().encodedPath())).build())
                                    .execute().newBuilder().request(req).build();
                        };
                        runner.runOnMainSync(() -> {
                            try {
                                java.lang.reflect.Field feed = activity.getClass().getDeclaredField("feedFragment");
                                feed.setAccessible(true);
                                Object fragment = feed.get(activity);
                                java.lang.reflect.Field field = fragment.getClass().getDeclaredField("shortFixture");
                                field.setAccessible(true);
                                field.set(fragment, origin);
                            } catch (ReflectiveOperationException e) { throw new AssertionError(e); }
                        });
                        injected.countDown();
                    }
                    if (sameOnRefresh) {
                        assertTrue("identical rejected sources must stop at the real retry UI", await(runner, activity, a -> {
                            TextView hint = a.findViewById(R.id.textPlayHint);
                            return hint != null && hint.isShown() && hint.getText().toString().contains("上滑跳过");
                        }));
                        assertEquals(2, queries.get());
                        int rejectedBeforeTap = rejects.get();
                        SystemClock.sleep(600);
                        assertEquals(2, queries.get());
                        assertEquals(rejectedBeforeTap, rejects.get());
                        runner.runOnMainSync(() -> assertTrue(activity.findViewById(R.id.textPlayHint).performClick()));
                    }
                    assertTrue("replacement MP4 did not render actual colored pixels in short-video TextureView", await(runner, activity, a -> {
                        TextureView output = a.findViewById(R.id.videoTexture);
                        View hint = a.findViewById(R.id.textPlayHint);
                        if (output == null || !output.isAvailable() || hint == null || hint.isShown()) return false;
                        Bitmap sample = output.getBitmap(16,16);
                        if (sample == null) return false;
                        try {
                            for (int y=1; y<16; y+=2) for (int x=1; x<16; x+=2) {
                                int argb = sample.getPixel(x,y);
                                int r=(argb>>16)&255, g=(argb>>8)&255, b=argb&255;
                                if (Math.max(r,Math.max(g,b))-Math.min(r,Math.min(g,b))>70) return true;
                            }
                            return false;
                        } finally { sample.recycle(); }
                    }));
                    // The displayed seek bar is populated only from this IJK instance's current position.
                    AtomicInteger start = new AtomicInteger(-1);
                    assertTrue("decoded pixels but playback clock did not advance", await(runner, activity, a -> {
                        SeekBar progress = a.findViewById(R.id.seekBar);
                        if (progress == null || progress.getMax() <= 0) return false;
                        start.compareAndSet(-1,progress.getProgress());
                        return progress.getProgress() > start.get();
                    }));
                    if (enhanced) assertTrue("real expired and fresh redirect chain", hops.get() >= 2);
                    if (enhanced || Build.VERSION.SDK_INT >= 23) {
                        AtomicBoolean relay = new AtomicBoolean();
                        runner.runOnMainSync(() -> { try {
                            java.lang.reflect.Field ff = ShortVideoPlayerActivity.class.getDeclaredField("feedFragment");
                            ff.setAccessible(true); Object fragment = ff.get(activity);
                            java.lang.reflect.Field pf = fragment.getClass().getDeclaredField("activeProxy");
                            pf.setAccessible(true); relay.set(pf.get(fragment) != null);
                        } catch (ReflectiveOperationException e) { throw new AssertionError(e); } });
                        assertTrue("expected actual relay for rendered media",relay.get());
                    }
                    assertEquals(0, credentials.get());
                    assertTrue(rejects.get()>0 && reads.get()>0);
                    assertEquals(transport ? 1 : sameOnRefresh ? 3 : 2, queries.get());
                    assertFalse("refresh changed part/quality/stream type", wrongRequest.get());
                } finally {
                    runner.runOnMainSync(activity::finish);
                    runner.waitForIdleSync();
                }
            } finally {
                process.set(saved);
                SharedPreferences.Editor edit = prefs.edit();
                for (String key : keys) {
                    Object v=before.get(key);
                    if (v instanceof Boolean) edit.putBoolean(key,(Boolean)v);
                    else if (v instanceof String) edit.putString(key,(String)v);
                    else if (v instanceof Long) edit.putLong(key,(Long)v);
                    else edit.remove(key);
                }
                assertTrue(edit.commit());
            }
        }
    }

    private interface Check { boolean check(ShortVideoPlayerActivity activity); }
    private static boolean await(Instrumentation runner, ShortVideoPlayerActivity activity, Check check) {
        long end = SystemClock.elapsedRealtime()+25000;
        AtomicBoolean hit=new AtomicBoolean();
        do {
            runner.runOnMainSync(() -> hit.set(check.check(activity)));
            if (hit.get()) return true;
            SystemClock.sleep(120);
        } while (SystemClock.elapsedRealtime()<end);
        return false;
    }
}
