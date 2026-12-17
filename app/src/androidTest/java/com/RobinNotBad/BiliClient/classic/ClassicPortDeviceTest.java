package com.RobinNotBad.BiliClient.classic;

import android.app.Activity;
import android.app.Instrumentation;
import android.content.Context;
import android.content.SharedPreferences;
import android.graphics.Bitmap;
import android.graphics.Color;
import android.os.Build;
import android.os.SystemClock;
import androidx.test.ext.junit.runners.AndroidJUnit4;
import androidx.test.platform.app.InstrumentationRegistry;
import com.RobinNotBad.BiliClient.api.PlayerApi;
import com.RobinNotBad.BiliClient.classic.diag.ClassicDiag;
import com.RobinNotBad.BiliClient.classic.diag.ClassicExport;
import com.RobinNotBad.BiliClient.model.PlayerData;
import java.io.ByteArrayOutputStream;
import java.io.FileInputStream;
import java.io.InputStream;
import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.nio.charset.StandardCharsets;
import java.util.HashMap;
import java.util.Map;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicReference;
import java.util.zip.ZipEntry;
import java.util.zip.ZipInputStream;
import org.json.JSONObject;
import org.junit.Test;
import org.junit.runner.RunWith;
import tv.biliclassic.ClassicPlayback;
import tv.biliclassic.ClassicSession;
import tv.biliclassic.player.BiliPlayerActivity;
import tv.danmaku.ijk.media.player.IjkMediaPlayer;
import static org.junit.Assert.*;

/**
 * Use only on a clean, dedicated AVD. Routes through the actual Re entry and
 * Classic HTTP, IJK and Surface paths. Only the remote API/media are fixtures.
 */
@RunWith(AndroidJUnit4.class)
public final class ClassicPortDeviceTest {
    private Instrumentation instrumentation;
    private Context app;
    private SharedPreferences prefs;

    @Test public void userEntryProducesRealFramesAndSanitizedEvidence() throws Exception {
        instrumentation = InstrumentationRegistry.getInstrumentation();
        app = instrumentation.getTargetContext();
        assertTrue("laboratory package only", app.getPackageName().contains(".classiclab"));
        prefs = app.getSharedPreferences("default", Context.MODE_PRIVATE);
        assertTrue("refuse any signed-in fixture", prefs.getString("cookies", "").isEmpty());
        assertTrue("diagnostics enabled on clean device", ClassicDiag.enabled());
        assertFalse("DASH must require opt-in", prefs.getBoolean("classic_dash", false));
        assertTrue(prefs.edit().putBoolean("setup", true).putBoolean("crash_report_enable", false)
                .putBoolean("usage_stats_enable", false).putBoolean("crash_report_notice_121", true)
                .putBoolean("disclaimer_shown", true).putBoolean("night_reminder_enable", false)
                .putInt("classic_decoder", 2).putInt("classic_renderer", 0)
                .putInt("classic_mp4_qn", 80).putInt("classic_dash_qn", 80).commit());
        int level = ClassicDiag.level();
        ClassicDiag.setLevel(2);
        try (ClassicFixture fixture = new ClassicFixture(instrumentation.getContext().getAssets())) {
            ClassicSession.loopbackFixture(instrumentation, fixture.port());
            try {
                String single = play(false, false);
                assertEquals("single must use fnval=1", 1, fixture.mp4.get());
                assertTrue("direct MP4 bytes", fixture.readsCombined.get() > 0);
                assertEquals("single does not read separate audio", 0, fixture.readsAudio.get());
                String split = play(true, false);
                assertEquals("DASH must use fnval=4048", 1, fixture.dashboards.get());
                assertTrue("DASH video and audio each fetched", fixture.readsVideo.get() > 0 && fixture.readsAudio.get() > 0);
                assertEquals("both UGC requests carry normal WBI signature", 2, fixture.signed.get());
                assertTrue("content view and Range requests", fixture.views.get() > 0 && fixture.ranged.get() > 0);
                String pgc = play(true, true);
                assertTrue("episode resolved and dedicated PlayURL used", fixture.seasons.get() > 0 && fixture.pgc.get() > 0);
                assertFalse("fixture must never see authorization", fixture.unexpectedAuth);
                verifyExport(single, split, pgc);
            } finally {
                ClassicSession.loopbackFixture(instrumentation, 0);
            }
        } finally {
            ClassicDiag.setLevel(level);
            prefs.edit().remove("classic_mp4_qn").remove("classic_dash_qn").remove("classic_dash")
                    .remove("classic_decoder").remove("classic_renderer").remove("classic_dedicated_pgc").commit();
        }
    }

    private String play(boolean dash, boolean episode) throws Exception {
        assertTrue(prefs.edit().putBoolean("classic_dash", dash).putBoolean("classic_dedicated_pgc", episode).commit());
        PlayerData data = new PlayerData(episode ? PlayerData.TYPE_BANGUMI : PlayerData.TYPE_VIDEO);
        data.aid = episode ? 0 : ClassicFixture.AID;
        data.cid = episode ? 0 : ClassicFixture.CID;
        data.epid = episode ? ClassicFixture.EID : 0;
        data.currentPageIndex = 1;
        data.title = "Classic laboratory";
        // Prove neither Re's stale URL nor Re's qn can choose a route or rendition.
        data.qn = 64;
        data.videoUrl = "https://invalid.invalid/unused";
        data.timeStamp = System.currentTimeMillis();
        data.forceProgressMs = episode ? 64800 : -1;
        Instrumentation.ActivityMonitor monitor = instrumentation.addMonitor(BiliPlayerActivity.class.getName(), null, false);
        BiliPlayerActivity player = null;
        try {
            instrumentation.runOnMainSync(() -> PlayerApi.startGettingUrl(data));
            Activity observed = instrumentation.waitForMonitorWithTimeout(monitor, 40000);
            assertNotNull("Re user entry must reach Classic; check API fixture or setup", observed);
            assertTrue(observed instanceof BiliPlayerActivity);
            player = (BiliPlayerActivity) observed;
            String id = player.getIntent().getStringExtra(ClassicPlayback.SESSION);
            assertNotNull("shared session", id);
            assertFalse("session not blank", id.isEmpty());
            assertEquals(80, player.getIntent().getIntExtra("current_qn", -1));
            assertEquals(64800, player.getIntent().getIntExtra("resume_position", -1));
            assertEquals(dash, player.getIntent().hasExtra("audio_url"));
            if (!episode) assertEquals("selected P2", 1, player.getIntent().getIntExtra("part_index", -1));
            String route = episode ? "pgc" : (dash ? "dash" : "mp4");
            awaitFrame(player, true, 61000, 83999, route + ":start");
            if (!episode) {
                seek(player, 12500L);
                awaitFrame(player, false, 8500, 30000, route + ":seek-back");
                // Leave time for two post-seek clock snapshots; no synthetic clock injections.
                SystemClock.sleep(1300);
                seek(player, 66000L);
                awaitFrame(player, true, 61000, 83999, route + ":seek-forward");
            }
            SystemClock.sleep(1300);
            return id;
        } finally {
            instrumentation.removeMonitor(monitor);
            if (player != null) {
                BiliPlayerActivity activity = player;
                instrumentation.runOnMainSync(activity::finish);
                instrumentation.waitForIdleSync();
                long deadline = SystemClock.elapsedRealtime() + 6000;
                while (!activity.isDestroyed() && SystemClock.elapsedRealtime() < deadline) SystemClock.sleep(75);
                assertTrue("player must finish and release resources", activity.isDestroyed());
            }
        }
    }

    private void seek(BiliPlayerActivity player, long ms) throws Exception {
        Method request = BiliPlayerActivity.class.getDeclaredMethod("seekVideo", long.class);
        request.setAccessible(true);
        AtomicBoolean accepted = new AtomicBoolean(false);
        instrumentation.runOnMainSync(() -> {
            try { accepted.set(Boolean.TRUE.equals(request.invoke(player, ms))); }
            catch (ReflectiveOperationException ignored) { /* assertion below */ }
        });
        assertTrue("player rejected a normal seek", accepted.get());
    }

    private void awaitFrame(BiliPlayerActivity player, boolean green, long low, long high, String phase) throws Exception {
        Field current = BiliPlayerActivity.class.getDeclaredField("mediaPlayer");
        current.setAccessible(true);
        long deadline = SystemClock.elapsedRealtime() + 45000, previous = -1;
        final AtomicReference<long[]> state = new AtomicReference<>();
        int inRange = 0, screenshots = 0, wrongColor = 0;
        String uiState = "not sampled";
        while (SystemClock.elapsedRealtime() < deadline) {
            assertFalse("player exited before frame", player.isFinishing());
            instrumentation.runOnMainSync(() -> {
                try {
                    Object mp = current.get(player);
                    if (!(mp instanceof IjkMediaPlayer)) { state.set(null); return; }
                    IjkMediaPlayer ijk = (IjkMediaPlayer)mp;
                    state.set(new long[]{ijk.getCurrentPosition(), ijk.getVideoWidth(), ijk.getVideoHeight(),
                            ijk.getVideoDecoder(), ijk.isPlaying() ? 1 : 0,
                            player.hasWindowFocus() ? 1 : 0});
                } catch (IllegalAccessException | RuntimeException ignored) { state.set(null); }
            });
            long[] now = state.get();
            if (now != null && now[0] >= low && now[0] <= high && now[1] == 1920 && now[2] == 1080
                    && now[4] == 1 && previous > 0 && now[0] > previous) {
                ++inRange;
                Bitmap screen = instrumentation.getUiAutomation().takeScreenshot();
                if (screen != null) {
                    ++screenshots;
                    boolean hit = colorVisible(screen, green);
                    if (!hit && wrongColor++ == 0) {
                        uiState = "screen=" + screen.getWidth() + "x" + screen.getHeight()
                                + ", focus=" + now[5] + ", sawOpposite=" + colorVisible(screen, !green)
                                + ", positionMs=" + now[0];
                    }
                    screen.recycle();
                    if (hit) {
                        android.os.Bundle measurement = new android.os.Bundle();
                        measurement.putString("classic", "sdk=" + Build.VERSION.SDK_INT + " phase=" + phase + " frame=" + (green ? "green" : "red")
                                + " actual=" + now[1] + "x" + now[2] + " position_ms=" + now[0] + " decoder=" + now[3]);
                        instrumentation.sendStatus(2, measurement);
                        return;
                    }
                }
            }
            previous = now != null ? now[0] : -1;
            SystemClock.sleep(225);
        }
        fail("phase=" + phase + ", expected visible 1080p " + (green ? "green" : "red")
                + " frame and advancing clock, inRange=" + inRange + ", screenshots=" + screenshots
                + ", wrongColor=" + wrongColor + ", firstMismatch=[" + uiState + "], last state="
                + java.util.Arrays.toString(state.get()));
    }
    private static boolean colorVisible(Bitmap screen, boolean green) {
        int hit = 0, total = 0;
        for (int y = screen.getHeight()/4; y < screen.getHeight()*3/4; y += 5) {
            for (int x = screen.getWidth()/6; x < screen.getWidth()*5/6; x += 5) {
                int pixel = screen.getPixel(x, y);
                int r = Color.red(pixel), g = Color.green(pixel), b = Color.blue(pixel);
                if (green ? g > 110 && g > r + 65 && g > b + 65 : r > 110 && r > g + 65 && r > b + 65) hit++;
                total++;
            }
        }
        return total > 0 && hit * 8 > total;
    }

    private void verifyExport(String... sessions) throws Exception {
        ClassicExport.Saved zip = ClassicExport.save(app, true);
        assertTrue("public local-save path", zip.publicFile);
        Map<String, String> timelines = new HashMap<>();
        InputStream input = zip.uri != null ? app.getContentResolver().openInputStream(zip.uri) : new FileInputStream(zip.path);
        assertNotNull(input);
        try (ZipInputStream in = new ZipInputStream(input)) {
            for (ZipEntry z; (z = in.getNextEntry()) != null;) {
                ByteArrayOutputStream bytes = new ByteArrayOutputStream();
                byte[] buffer = new byte[8192];
                for (int size; (size = in.read(buffer)) > 0;) bytes.write(buffer, 0, size);
                String text = new String(bytes.toByteArray(), StandardCharsets.UTF_8);
                assertFalse("signed URL content escaped", text.contains(ClassicFixture.CANARY));
                if (z.getName().endsWith("/timeline.jsonl")) {
                    for (String session : sessions) if (z.getName().contains(session)) timelines.put(session, text);
                }
            }
        }
        for (String id : sessions) {
            String timeline = timelines.get(id);
            assertNotNull("no real device diagnostics timeline", timeline);
            boolean render = false, request = false, select = false, perf = false, nativeRequired = false;
            boolean trace = false, transfer = false;
            for (String line : timeline.split("\n")) {
                if (line.isEmpty()) continue;
                JSONObject event = new JSONObject(line);
                String type = event.optString("event");
                assertEquals(id, event.getString("session_id"));
                assertFalse("player fatal error", "fatal".equals(type));
                if ("first_frame".equals(type)) render |= event.optInt("first_frame_ms", -1) > 0;
                if ("playurl".equals(type)) request |= event.optInt("requested_qn") == 80;
                if ("selection".equals(type)) select |= event.optInt("selected_qn") == 80;
                if ("sample".equals(type)) perf |= event.optInt("width") == 1920 && event.optInt("height") == 1080;
                if ("network".equals(type)) transfer |= event.has("ttfb_ms");
                if ("sync".equals(type)) {
                    nativeRequired |= event.optBoolean("native_trace");
                    trace |= event.has("video_pts_us") && event.has("video_dts_us")
                            && event.has("audio_pts_us") && event.has("audio_dts_us") && event.has("rendered_pts_us");
                }
            }
            assertTrue("missing real playback/HTTP data", render && request && select && perf && transfer);
            if ("com.RobinNotBad.BiliClient.re.classiclab".equals(app.getPackageName())) {
                assertTrue("source-built Release must actually sample instrumented IJK", nativeRequired && trace);
            }
        }
    }
}
