package com.RobinNotBad.BiliClient.ui;

import android.app.Instrumentation;
import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;
import android.graphics.Bitmap;
import android.os.SystemClock;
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

    static void run(Instrumentation runner, boolean sameOnRefresh) throws Exception {
        Context ctx = runner.getTargetContext();
        SharedPreferences prefs = ctx.getSharedPreferences("default", Context.MODE_PRIVATE);
        Map<String, ?> before = prefs.getAll();
        String[] keys = {"short_video_home_feed","short_video_prebuffer","player_codec","short_video_seen_aids","wbi_mixin_key","last_wbi_time"};
        byte[] media = PlayerBatteryAudioDeviceTest.readFixture(new File(ctx.getFilesDir(),"player-battery-audio-fixture.mp4"));
        AtomicInteger rejects = new AtomicInteger(), reads = new AtomicInteger(), queries = new AtomicInteger();
        AtomicReference<String> qn = new AtomicReference<>();
        AtomicBoolean wrongRequest = new AtomicBoolean();
        AtomicReference<OkHttpClient> process = PlayerBatteryAudioDeviceTest.networkClient();
        try (MockWebServer cdn = new MockWebServer()) {
            cdn.setDispatcher(new okhttp3.mockwebserver.Dispatcher() {
                @Override public MockResponse dispatch(RecordedRequest req) {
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
                    json = "{\"code\":0,\"data\":{\"timelength\":45000,\"quality\":32,\"durl\":[{\"url\":\""
                            + cdn.url(expired ? "/expired.mp4" : "/fresh.mp4") + "\"}]}}";
                }
                return new Response.Builder().request(req).protocol(Protocol.HTTP_1_1).code(200).message("fixture")
                        .body(ResponseBody.create(MediaType.parse("application/json"),json)).build();
            }).build();
            OkHttpClient saved = process.getAndSet(fixture);
            try {
                assertTrue(prefs.edit().putBoolean(keys[0], false).putBoolean(keys[1], false)
                        .putBoolean(keys[2], false).remove(keys[3])
                        .putString(keys[4], "01234567890123456789012345678901")
                        .putLong(keys[5], System.currentTimeMillis()).commit());
                Intent intent = new Intent(ctx, ShortVideoPlayerActivity.class).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
                ShortVideoPlayerActivity activity = (ShortVideoPlayerActivity) runner.startActivitySync(intent);
                try {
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
                    assertTrue(rejects.get()>0 && reads.get()>0);
                    assertEquals(sameOnRefresh ? 3 : 2, queries.get());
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
