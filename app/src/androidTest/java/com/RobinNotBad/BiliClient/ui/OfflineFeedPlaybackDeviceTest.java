package com.RobinNotBad.BiliClient.ui;

import android.app.Activity;
import android.app.Instrumentation;
import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;
import android.graphics.Bitmap;
import android.graphics.Rect;
import android.graphics.drawable.ColorDrawable;
import android.os.Build;
import android.os.SystemClock;
import android.view.InputDevice;
import android.view.KeyEvent;
import android.view.MotionEvent;
import android.view.TextureView;
import android.view.View;
import android.widget.SeekBar;
import android.widget.TextView;

import androidx.test.ext.junit.runners.AndroidJUnit4;
import androidx.test.platform.app.InstrumentationRegistry;

import com.RobinNotBad.BiliClient.BuildConfig;
import com.RobinNotBad.BiliClient.R;
import com.RobinNotBad.BiliClient.activity.video.local.LocalListActivity;
import com.RobinNotBad.BiliClient.activity.video.local.LocalCacheDataSource;
import com.RobinNotBad.BiliClient.activity.video.local.OfflineFeedActivity;
import com.RobinNotBad.BiliClient.activity.video.shortvideo.ShortVideoFeedFragment;
import com.RobinNotBad.BiliClient.model.ShortVideoItem;
import com.RobinNotBad.BiliClient.util.FileUtil;
import com.RobinNotBad.BiliClient.util.ScreenProfile;
import com.RobinNotBad.BiliClient.util.SharedPreferencesUtil;

import org.junit.Test;
import org.junit.runner.RunWith;

import java.io.File;
import java.io.FileOutputStream;
import java.net.InetAddress;
import java.util.Map;
import java.security.MessageDigest;
import java.util.Locale;
import java.util.concurrent.ThreadPoolExecutor;
import java.util.concurrent.TimeUnit;
import tv.danmaku.ijk.media.player.IjkMediaPlayer;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;

import okhttp3.MediaType;
import okhttp3.OkHttpClient;
import okhttp3.Protocol;
import okhttp3.Response;
import okhttp3.ResponseBody;
import okhttp3.mockwebserver.MockWebServer;
import okhttp3.mockwebserver.MockResponse;
import okhttp3.mockwebserver.RecordedRequest;

import static org.junit.Assert.*;

/** Real cache header touch, IJK decode, local error/retry and swipe; never contacts a production endpoint. */
@RunWith(AndroidJUnit4.class)
public class OfflineFeedPlaybackDeviceTest {
    @Test(timeout = 165000)
    public void cacheFeedRetriesSameFileWithoutNetworkAndReleasesOnPause() throws Exception {
        Instrumentation inst = InstrumentationRegistry.getInstrumentation();
        run(inst, ScreenProfile.isRoundUi(inst.getTargetContext()), false);
    }

    static void run(Instrumentation inst, boolean round) throws Exception {
        run(inst, round, true);
    }

    private static void run(Instrumentation inst, boolean round, boolean highZoom) throws Exception {
        Context ctx = inst.getTargetContext();
        assertTrue("only disposable debug emulator fixture", BuildConfig.DEBUG &&
                (Build.PRODUCT.contains("sdk") || Build.FINGERPRINT.contains("generic")));
        SharedPreferences prefs = ctx.getSharedPreferences("default", Context.MODE_PRIVATE);
        assertEquals("no authenticated test account", 0L, prefs.getLong(SharedPreferencesUtil.mid, 0L));
        Map<String, ?> before = prefs.getAll();
        String[] keys = {"save_path_video", "dpi", ScreenProfile.KEY_MODE, ScreenProfile.KEY_ROUND_ENABLED,
                "player_codec", "short_video_home_feed", "short_video_prebuffer", "setup", "disclaimer_shown",
                "update_log_seen_code", "update_check_on_start", "message_update_check_enable",
                "dynamic_update_check_enable", "crash_report_enabled_v2", "crash_report_notice_v2",
                "crash_report_notice_121", "usage_stats_enabled_v2", "async_inflate_enable"};
        android.util.Log.i("RBOfflineFeed", "RB_OFFLINE_PROOF_BEGIN");
        File root = File.createTempFile("offline-feed-private-path-", ".dir", ctx.getCacheDir());
        assertTrue(root.delete() && root.mkdirs());
        File good = folder(root, "good"), bad = folder(root, "bad");
        File goodFile = new File(good, "video.mp4"), badFile = new File(bad, "video.mp4");
        // Valid neutral artwork keeps the existing cache list from logging failed image loads
        // during the media path audit. Playback still must remove the actual cover.
        writeNeutralCover(good);
        writeNeutralCover(bad);
        byte[] clip = PlayerBatteryAudioDeviceTest.readFixture(new File(ctx.getFilesDir(), "offline-cache-fixture.mp4"));
        byte[] ts = PlayerBatteryAudioDeviceTest.readFixture(new File(ctx.getFilesDir(), "offline-cache-fixture.ts"));
        String manifest = new String(PlayerBatteryAudioDeviceTest.readFixture(
                new File(ctx.getFilesDir(), "offline-cache-fixture.sha256")), "UTF-8");
        String expectedMp4 = fixtureHash(manifest,"offline-cache-fixture.mp4");
        String expectedTs = fixtureHash(manifest,"offline-cache-fixture.ts");
        assertEquals("host MP4 fixture SHA before use",expectedMp4,sha256(clip));
        assertEquals("host TS fixture SHA before use",expectedTs,sha256(ts));
        write(goodFile, ts);
        MockWebServer denied = new MockWebServer();
        denied.setDispatcher(new okhttp3.mockwebserver.Dispatcher() {
            @Override public MockResponse dispatch(RecordedRequest request) {
                return new MockResponse().setResponseCode(404);
            }
        });
        denied.start(InetAddress.getByName("127.0.0.1"), 0);
        // It is named video.mp4 but contains a hostile playlist. Native IJK must not try HTTP.
        write(badFile, ("#EXTM3U\n#EXT-X-VERSION:3\n#EXT-X-TARGETDURATION:5\n#EXTINF:5,\n"
                + denied.url("/must-not-open.ts") + "\n#EXT-X-ENDLIST\n").getBytes("UTF-8"));
        File audioOnly=folder(root,"audio-only");
        write(new File(audioOnly,"audio.m4a"),new byte[]{1});
        writeNeutralCover(audioOnly);
        File loading = folder(root, "downloading");
        writeNeutralCover(loading);
        write(new File(loading, "video.mp4"), clip);
        assertTrue(new File(loading, ".DOWNLOADING").createNewFile());

        AtomicInteger requests = new AtomicInteger();
        AtomicReference<OkHttpClient> client = PlayerBatteryAudioDeviceTest.networkClient();
        OkHttpClient fixture = new OkHttpClient.Builder().addInterceptor(chain -> {
            requests.incrementAndGet();
            return new Response.Builder().request(chain.request()).protocol(Protocol.HTTP_1_1)
                    .code(404).message("offline-cache test denied network")
                    .body(ResponseBody.create(MediaType.parse("application/json"), "{\"code\":-404}")).build();
        }).build();
        OkHttpClient saved = client.getAndSet(fixture);
        LocalListActivity list = null, blocker = null;
        OfflineFeedActivity feed = null;
        Instrumentation.ActivityMonitor monitor = null;
        try {
            // Standard tests share one process; do not alter density or shape there. The legacy
            // runner executes each forced 1.8x shape in an independent instrumentation invocation.
            SharedPreferences.Editor fixturePrefs = prefs.edit().putString(keys[0], root.getAbsolutePath());
            if (highZoom) fixturePrefs.putFloat("dpi", 1.8f)
                    .putString(ScreenProfile.KEY_MODE, round ? ScreenProfile.MODE_NAME_ROUND : ScreenProfile.MODE_NAME_SQUARE)
                    .putBoolean(ScreenProfile.KEY_ROUND_ENABLED, round);
            assertTrue(fixturePrefs.putBoolean("player_codec", false).putBoolean("short_video_home_feed", true)
                    .putBoolean("short_video_prebuffer", true).putBoolean("setup", true)
                    .putBoolean("disclaimer_shown", true).putInt("update_log_seen_code", Integer.MAX_VALUE)
                    .putBoolean("update_check_on_start", false).putBoolean("message_update_check_enable", false)
                    .putBoolean("dynamic_update_check_enable", false).putBoolean("crash_report_enabled_v2", false)
                    .putBoolean("crash_report_notice_v2", true).putBoolean("crash_report_notice_121", true)
                    .putBoolean("usage_stats_enabled_v2", false).putBoolean("async_inflate_enable", false).commit());
            list = (LocalListActivity) inst.startActivitySync(new Intent(ctx, LocalListActivity.class).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK));
            final LocalListActivity listing = list;
            if (highZoom) inst.runOnMainSync(() -> assertLegacyGeometry(listing, round));
            // Header may be taller than a small 1.8x watch. Use actual touch scroll until its third card is reachable.
            monitor = inst.addMonitor(OfflineFeedActivity.class.getName(), null, false);
            assertTrue("cache header never exposes a tappable 刷视频 card", await(inst, 10000, () ->
                    listing.hasWindowFocus() && listing.findViewById(R.id.local_feed_entry) != null
                    && listing.findViewById(R.id.local_feed_entry).getVisibility() == View.VISIBLE));
            for (int i = 0; i < 9 && !visible(inst, list, R.id.local_feed_entry); i++) {
                swipe(inst, list, R.id.recyclerView, true);
                SystemClock.sleep(200);
            }
            tap(inst, list, R.id.local_feed_entry);
            Activity opened = inst.waitForMonitorWithTimeout(monitor, 10000);
            assertTrue("physical tap did not launch cache feed", opened instanceof OfflineFeedActivity);
            feed = (OfflineFeedActivity) opened;
            final OfflineFeedActivity playing = feed;
            assertTrue("no first local item", await(inst, 12000, () -> item(playing) != null));
            AtomicBoolean initiallyBad = new AtomicBoolean();
            inst.runOnMainSync(() -> {
                assertEquals(round, ScreenProfile.isRoundUi(playing));
                if (highZoom) assertLegacyGeometry(playing, round);
                assertEquals(2, playing.<androidx.recyclerview.widget.RecyclerView>findViewById(R.id.recyclerView).getAdapter().getItemCount());
                initiallyBad.set("bad".equals(item(playing).title));
                assertTrue("unexpected cached media", initiallyBad.get() || "good".equals(item(playing).title));
            });
            if (highZoom) receipt(inst, "OFFLINE_GEOMETRY width=240 height=240 density=288 round="+round);
            if (!initiallyBad.get()) {
                pixelsAndClock(inst, playing, true);
                seekActual(inst,playing,true);
                awaitControlsHidden(inst, playing);
                swipe(inst, playing, R.id.recyclerView, true);
            }
            assertTrue("corrupt local source must reach retry UI in same page", await(inst, 25000, () ->
                    item(playing) != null && "bad".equals(item(playing).title) && terminal(playing)));
            assertTrue(badFile.delete());
            tap(inst, feed, R.id.textPlayHint);
            assertTrue("deleted source retry must report local file unavailable", await(inst, 10000, () ->
                    terminal(playing) && ((TextView) playing.findViewById(R.id.textPlayHint)).getText().toString().contains("缓存文件")));
            write(badFile, clip);
            tap(inst, feed, R.id.textPlayHint);
            // Leave the actual Activity while prepare may still be queued. (No mocked IJK callbacks.)
            blocker = (LocalListActivity) inst.startActivitySync(new Intent(ctx, LocalListActivity.class).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK));
            assertTrue("background local feed did not retire its player", await(inst, 6000, () ->
                    field(fragment(playing), "player") == null && !Boolean.TRUE.equals(field(fragment(playing), "localForeground"))));
            drainRetirement();
            SystemClock.sleep(700);
            inst.runOnMainSync(() -> {
                assertNull("late callback recreated a background player",field(fragment(playing),"player"));
                assertNull("queued prepare left a pending opened cache handle",field(fragment(playing),"pendingLocalOpen"));
                assertNull("background local source was not detached",field(fragment(playing),"activeLocalSource"));
            });
            receipt(inst,"OFFLINE_PREPARE_RETIRE player=null pending=null source=null");
            final LocalListActivity cover = blocker;
            inst.runOnMainSync(cover::finish);
            blocker = null;
            assertTrue("retry did not reopen same repaired local source", await(inst, 12000, () ->
                    item(playing) != null && "bad".equals(item(playing).title)));
            pixelsAndClock(inst, playing, false);
            seekActual(inst,playing,false);
            exercisePausedResume(inst,ctx,playing);
            awaitControlsHidden(inst, playing);
            swipe(inst, playing, R.id.recyclerView, initiallyBad.get());
            assertTrue("next/previous cache not selected", await(inst, 10000, () -> item(playing) != null && "good".equals(item(playing).title)));
            pixelsAndClock(inst, playing, true);
            seekActual(inst,playing,true);
            inst.runOnMainSync(() -> {
                ShortVideoFeedFragment f = fragment(playing);
                assertNull("local feed must not construct remote stream resolver", field(f, "streamRequests"));
                assertNull("local feed must not construct network proxy", field(f, "activeProxy"));
                assertEquals(View.GONE, playing.findViewById(R.id.actionColumn).getVisibility());
            });
            AtomicReference<LocalCacheDataSource> lastSource=new AtomicReference<>();
            inst.runOnMainSync(() -> lastSource.set((LocalCacheDataSource) field(fragment(playing),"activeLocalSource")));
            assertNotNull(lastSource.get());
            inst.sendKeyDownUpSync(KeyEvent.KEYCODE_BACK);
            assertTrue("system back must finish actual feed", await(inst, 10000, () -> playing.isFinishing() || playing.isDestroyed()));
            assertTrue("system back must return to original cache page", await(inst, 10000, listing::hasWindowFocus));
            drainRetirement();
            assertEquals("released source must be closed after native retirement",-1,lastSource.get().readAt(0,new byte[1],0,1));
            assertEquals("offline feed must issue zero Java HTTP requests", 0, requests.get());
            assertEquals("disguised playlist must issue zero native HTTP requests", 0, denied.getRequestCount());
            assertTrue("feed must not mutate downloadable media", goodFile.isFile() && badFile.isFile()
                    && goodFile.length() == ts.length && badFile.length() == clip.length
                    && new File(loading, ".DOWNLOADING").isFile());
            assertEquals("original TS cache bytes unchanged", expectedTs, sha256(PlayerBatteryAudioDeviceTest.readFixture(goodFile)));
            assertEquals("repaired MP4 cache bytes unchanged", expectedMp4, sha256(PlayerBatteryAudioDeviceTest.readFixture(badFile)));
            receipt(inst,"OFFLINE_FEED_HASH mp4="+expectedMp4+" ts="+expectedTs+" java_http="+requests.get()
                    +" native_hls_http="+denied.getRequestCount()+" released=true");
        } catch (Exception | AssertionError failure) {
            // Preserve the actual failed compositor frame, without passing on another window's
            // pixels or suppressing the original exception if screen capture is unavailable.
            Activity observed = feed != null ? feed : list;
            if (observed != null) {
                try {
                    Bitmap screen = captureScreen(inst, observed);
                    if (screen != null) try { saveProof(ctx, screen, "failure"); }
                    finally { screen.recycle(); }
                } catch (Exception | AssertionError unavailable) {
                    android.util.Log.w("RBOfflineFeed", "Failure compositor capture unavailable");
                }
            }
            throw failure;
        } finally {
            if (monitor != null) inst.removeMonitor(monitor);
            final Activity a = feed, b = blocker, c = list;
            inst.runOnMainSync(() -> {
                if (a != null && !a.isFinishing()) a.finish();
                if (b != null && !b.isFinishing()) b.finish();
                if (c != null && !c.isFinishing()) c.finish();
            });
            inst.waitForIdleSync();
            try {
                drainRetirement(); // No source cleanup leaks into the next test.
            } finally {
                client.set(saved);
                denied.shutdown();
                SharedPreferences.Editor restore = prefs.edit();
                for (String key : keys) {
                    Object v = before.get(key);
                    if (v == null) restore.remove(key);
                    else if (v instanceof String) restore.putString(key, (String) v);
                    else if (v instanceof Float) restore.putFloat(key, (Float) v);
                    else if (v instanceof Boolean) restore.putBoolean(key, (Boolean) v);
                    else if (v instanceof Integer) restore.putInt(key, (Integer) v);
                    else if (v instanceof Long) restore.putLong(key, (Long) v);
                    else throw new AssertionError(key);
                }
                assertTrue(restore.commit());
                FileUtil.deleteFolder(root); // only this test's newly created fixture directory
                android.util.Log.i("RBOfflineFeed", "RB_OFFLINE_PROOF_END");
            }
        }
    }

    private static ShortVideoFeedFragment fragment(OfflineFeedActivity a) {
        return (ShortVideoFeedFragment) a.getSupportFragmentManager().findFragmentById(R.id.feed_container);
    }
    private static ShortVideoItem item(OfflineFeedActivity a) {
        ShortVideoFeedFragment f = fragment(a);
        return f == null ? null : f.currentItem();
    }
    private static Object field(Object object, String name) {
        if (object == null) return null;
        try {
            java.lang.reflect.Field f = object.getClass().getDeclaredField(name); f.setAccessible(true); return f.get(object);
        } catch (ReflectiveOperationException e) { throw new AssertionError(e); }
    }
    private static boolean terminal(Activity a) {
        TextView hint = a.findViewById(R.id.textPlayHint);
        return hint != null && hint.isShown() && hint.getText().toString().contains("上滑跳过");
    }
    private static void awaitControlsHidden(Instrumentation inst, OfflineFeedActivity a) {
        assertTrue("feed controls did not auto-hide", await(inst, 6000, () -> {
            View cell = activeCell(a);
            View info = cell == null ? null : cell.findViewById(R.id.bottomInfo);
            return info != null && info.getVisibility() != View.VISIBLE;
        }));
    }
    private static View activeCell(OfflineFeedActivity a) {
        androidx.recyclerview.widget.RecyclerView rv = a.findViewById(R.id.recyclerView);
        Object index = field(fragment(a), "currentIndex");
        if (rv != null && index instanceof Integer) {
            androidx.recyclerview.widget.RecyclerView.ViewHolder vh =
                    rv.findViewHolderForAdapterPosition((Integer) index);
            if (vh != null) return vh.itemView;
        }
        return null;
    }
    private static IjkMediaPlayer nativePlayer(OfflineFeedActivity a) {
        return (IjkMediaPlayer) field(fragment(a),"player");
    }

    private static long nativePosition(OfflineFeedActivity a) {
        IjkMediaPlayer player=nativePlayer(a);
        if (player==null) return -1;
        try { return player.getCurrentPosition(); } catch (RuntimeException released) { return -1; }
    }

    private static boolean nativePlaying(OfflineFeedActivity a) {
        IjkMediaPlayer player=nativePlayer(a);
        if (player==null) return false;
        try { return player.isPlaying(); } catch (RuntimeException released) { return false; }
    }

    private static boolean foregroundFrameVisible(OfflineFeedActivity a,boolean blue) {
        TextureView v=a.findViewById(R.id.videoTexture);
        View cell=activeCell(a),hint=a.findViewById(R.id.textPlayHint);
        if (!a.hasWindowFocus() || cell==null || v==null || !v.isAvailable()
                || hint==null || hint.isShown() || !nativePlaying(a)) return false;
        View cover=cell.findViewById(R.id.coverImage);
        View page=cell.findViewById(R.id.pageRoot);
        if (cover==null || cover.getVisibility()==View.VISIBLE || page==null
                || !(page.getBackground() instanceof ColorDrawable)
                || (((ColorDrawable)page.getBackground()).getColor()>>>24)!=0) return false;
        Bitmap sample=v.getBitmap(16,16);
        if (sample==null) return false;
        try { return colorVotes(sample,new Rect(0,0,sample.getWidth(),sample.getHeight()),blue)>=16; }
        finally { sample.recycle(); }
    }

    private static int colorVotes(Bitmap bitmap,Rect area,boolean blue) {
        if (!area.intersect(0,0,bitmap.getWidth(),bitmap.getHeight())) return 0;
        int votes=0;
        for(int y=1;y<=5;y++) for(int x=1;x<=5;x++) {
            int p=bitmap.getPixel(area.left+area.width()*x/6,area.top+area.height()*y/6);
            int r=(p>>16)&255,g=(p>>8)&255,b=p&255;
            if (blue ? b>140 && b-r>60 && b-g>60 : r>140 && r-b>60 && r-g>60) votes++;
        }
        return votes;
    }

    /** Resource zoom and actual native guest geometry, not just saved preferences. */
    private static void assertLegacyGeometry(Activity a, boolean round) {
        android.util.DisplayMetrics metrics = new android.util.DisplayMetrics();
        a.getWindowManager().getDefaultDisplay().getRealMetrics(metrics);
        assertEquals("legacy physical width", 240, metrics.widthPixels);
        assertEquals("legacy physical height", 240, metrics.heightPixels);
        assertEquals("legacy effective 1.8x density", 288, a.getResources().getDisplayMetrics().densityDpi);
        assertEquals("legacy actual shape", round, ScreenProfile.isRoundUi(a));
    }

    /** Native screenshot on API21+ avoids UiAutomation's old resampled/stale framebuffer. */
    private static Bitmap captureScreen(Instrumentation inst, Activity a) {
        final android.util.DisplayMetrics metrics = new android.util.DisplayMetrics();
        inst.runOnMainSync(() -> a.getWindowManager().getDefaultDisplay().getRealMetrics(metrics));
        Bitmap screen;
        if (Build.VERSION.SDK_INT >= 21) {
            try (android.os.ParcelFileDescriptor.AutoCloseInputStream png =
                         new android.os.ParcelFileDescriptor.AutoCloseInputStream(
                                 inst.getUiAutomation().executeShellCommand("screencap -p"))) {
                screen = android.graphics.BitmapFactory.decodeStream(png);
            } catch (java.io.IOException unavailable) {
                throw new AssertionError("native compositor capture unavailable", unavailable);
            }
        } else screen = inst.getUiAutomation().takeScreenshot();
        if (screen != null && (screen.getWidth() != metrics.widthPixels || screen.getHeight() != metrics.heightPixels)) {
            int width = screen.getWidth(), height = screen.getHeight();
            screen.recycle();
            throw new AssertionError("actual compositor dimensions "+width+"x"+height
                    +" differ from "+metrics.widthPixels+"x"+metrics.heightPixels);
        }
        return screen;
    }

    private static void pixelsAndClock(Instrumentation inst,OfflineFeedActivity a,boolean blue) {
        assertTrue("current holder must expose the real expected IJK frame",await(inst,25000,() -> foregroundFrameVisible(a,blue)));
        long deadline=SystemClock.uptimeMillis()+6000;
        boolean frame=false;
        int stable=0;
        do {
            Rect area=bounds(inst,a,R.id.videoTexture);
            Bitmap screen=captureScreen(inst,a);
            boolean correct=false;
            if (screen!=null) {
                try {
                    AtomicBoolean current=new AtomicBoolean();
                    inst.runOnMainSync(() -> current.set(foregroundFrameVisible(a, blue)));
                    correct=current.get() && area.equals(bounds(inst,a,R.id.videoTexture)) && colorVotes(screen,area,blue)>=16;
                    if (correct && ++stable>=2) {
                        saveProof(inst.getTargetContext(),screen,blue?"ts-playing":"mp4-playing");
                        frame=true;
                    }
                } finally { screen.recycle(); }
            }
            if (!correct) stable=0;
            if (frame) break;
            SystemClock.sleep(100);
        } while (SystemClock.uptimeMillis()<deadline);
        assertTrue("composited screen (not an obscured TextureView) must show distinct expected color",frame);
        java.util.concurrent.atomic.AtomicLong start=new java.util.concurrent.atomic.AtomicLong(-1);
        assertTrue("real native clock did not advance",await(inst,5000,() -> {
            long clock=nativePosition(a);
            if (clock<0 || !foregroundFrameVisible(a,blue)) return false;
            start.compareAndSet(-1,clock);
            return clock-start.get()>=350;
        }));
        AtomicInteger progressStart=new AtomicInteger(-1);
        assertTrue("visible progress clock never advanced", await(inst,5000,() -> {
            View cell=activeCell(a);
            SeekBar progress=cell==null?null:cell.findViewById(R.id.seekBar);
            if (progress==null || progress.getMax()<=0) return false;
            progressStart.compareAndSet(-1,progress.getProgress());
            return progress.getProgress()>progressStart.get();
        }));
        receipt(inst,"OFFLINE_FRAME format="+(blue?"TS":"MP4")+" compositor=expected-color holder=transparent native_clock=advanced");
    }

    private static void showControls(Instrumentation inst,OfflineFeedActivity a) {
        if (!activeVisible(inst,a,R.id.btnPlayPause)) {
            Rect video=bounds(inst,a,R.id.videoTexture);
            assertTrue("no usable video for controls gesture",!video.isEmpty());
            int[] point=safePoint(a,video); assertNotNull(point);
            touch(inst,point[0],point[1]);
        }
        assertTrue("real playback controls are not reachable",await(inst,3000,() -> {
            View cell=activeCell(a);
            View button=cell==null?null:cell.findViewById(R.id.btnPlayPause);
            return button!=null && button.isShown();
        }));
    }

    private static boolean activeVisible(Instrumentation inst,OfflineFeedActivity a,int id) {
        return safePoint(a,activeBounds(inst,a,id))!=null;
    }

    private static Rect activeBounds(Instrumentation inst,OfflineFeedActivity a,int id) {
        Rect out=new Rect();
        inst.runOnMainSync(() -> {
            View cell=activeCell(a),v=cell==null?null:cell.findViewById(id);
            if (v!=null && v.isShown()) v.getGlobalVisibleRect(out);
        });
        return out;
    }

    private static void tapActive(Instrumentation inst,OfflineFeedActivity a,int id) {
        Rect b=activeBounds(inst,a,id);
        assertTrue("active holder touch target unavailable",b.width()>=8 && b.height()>=8);
        int[] point=safePoint(a,b); assertNotNull("actual round-safe holder point",point);
        touch(inst,point[0],point[1]);
    }

    private static void seekActual(Instrumentation inst,OfflineFeedActivity a,boolean blue) {
        showControls(inst,a);
        final int[] point={0,0,0};
        final long[] before={-1};
        final ShortVideoItem[] same={null};
        inst.runOnMainSync(() -> {
            same[0]=item(a);
            before[0]=nativePosition(a);
            View cell=activeCell(a);
            SeekBar bar=cell==null?null:cell.findViewById(R.id.seekBar);
            assertNotNull(bar);
            assertTrue("seek needs a genuine sufficiently long fixture",bar.getMax()>=20);
            int desired=before[0]<7000 ? Math.min(bar.getMax()-5,14):3;
            int[] xy=new int[2];bar.getLocationOnScreen(xy);
            int width=bar.getWidth()-bar.getPaddingLeft()-bar.getPaddingRight();
            point[0]=xy[0]+bar.getPaddingLeft()+Math.round((float) width*desired/bar.getMax());
            point[1]=xy[1]+bar.getHeight()/2;
            point[2]=desired*1000;
            Rect actual=new Rect();
            assertTrue(bar.getGlobalVisibleRect(actual));
            assertTrue("seek gesture point outside actual track",actual.contains(point[0],point[1]));
            assertTrue("seek gesture point outside actual round safe area",insideRound(a,point[0],point[1]));
            assertTrue("seek target too close to the old native clock",Math.abs(point[2]-before[0])>=3500);
        });
        touch(inst,point[0],point[1]);
        // The old clock could not naturally move this far in the wrong direction or short window.
        java.util.concurrent.atomic.AtomicLong landed=new java.util.concurrent.atomic.AtomicLong(-1);
        assertTrue("actual IJK seek did not reach requested region",await(inst,4200,() -> {
            long value=nativePosition(a);
            if (item(a)!=same[0] || Math.abs(value-point[2])>1400) return false;
            if (point[2]>before[0] && value-before[0]<3500) return false;
            if (point[2]<before[0] && before[0]-value<2100) return false;
            landed.set(value);
            return true;
        }));
        assertTrue("native seek clock stuck or switched clip",await(inst,3500,() -> item(a)==same[0]
                && nativePlaying(a) && nativePosition(a)-landed.get()>=330 && nativePosition(a)<point[2]+5000));
        receipt(inst,"OFFLINE_SEEK format="+(blue?"TS":"MP4")+" before="+before[0]
                +" requested="+point[2]+" landed="+landed.get()+" clock=advanced");
    }

    private static void exercisePausedResume(Instrumentation inst,Context ctx,OfflineFeedActivity a) throws Exception {
        showControls(inst,a);
        tapActive(inst,a,R.id.btnPlayPause);
        assertTrue("genuine pause touch did not pause native playback",await(inst,4000,() ->
                pausedReady(a)));
        java.util.concurrent.atomic.AtomicLong pausedPosition=new java.util.concurrent.atomic.AtomicLong();
        AtomicReference<LocalCacheDataSource> previousSource=new AtomicReference<>();
        inst.runOnMainSync(() -> {
            pausedPosition.set(nativePosition(a));
            previousSource.set((LocalCacheDataSource) field(fragment(a),"activeLocalSource"));
            assertTrue("paused seek position must be positive",pausedPosition.get()>1000);
            assertNotNull(previousSource.get());
        });
        assertClockStationary(inst,a,pausedPosition.get(),700);
        LocalListActivity blocker=(LocalListActivity) inst.startActivitySync(new Intent(ctx,LocalListActivity.class)
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK));
        try {
            assertTrue("actively paused background clip did not retire",await(inst,6000,() ->
                    nativePlayer(a)==null && field(fragment(a),"activeLocalSource")==null
                    && !Boolean.TRUE.equals(field(fragment(a),"localForeground"))));
            drainRetirement();
            assertEquals("active retired source still open",-1,previousSource.get().readAt(0,new byte[1],0,1));
        } finally { inst.runOnMainSync(blocker::finish); }
        assertTrue("restored prepared player has wrong pause intent or position",await(inst,16000,() ->
                pausedReady(a) && Math.abs(nativePosition(a)-pausedPosition.get())<=1500));
        java.util.concurrent.atomic.AtomicLong restored=new java.util.concurrent.atomic.AtomicLong();
        inst.runOnMainSync(() -> restored.set(nativePosition(a)));
        assertClockStationary(inst,a,restored.get(),1000);
        Bitmap pausedFrame=captureScreen(inst,a);
        assertNotNull("real paused restore screenshot",pausedFrame);
        try {
            inst.runOnMainSync(() -> assertTrue("actual foreground paused UI has changed before capture",pausedReady(a)));
            assertTrue("paused continue control must be physically reachable",activeVisible(inst,a,R.id.btnPlayPause));
            saveProof(ctx,pausedFrame,"paused-restored");
        } finally { pausedFrame.recycle(); }
        showControls(inst,a);
        tapActive(inst,a,R.id.btnPlayPause);
        assertTrue("continue touch must resume near retained native position",await(inst,7000,() ->
                nativePlaying(a) && nativePosition(a)>=restored.get()+350
                && nativePosition(a)<=pausedPosition.get()+4500 && foregroundFrameVisible(a,false)));
        receipt(inst,"OFFLINE_PAUSE_RESTORE paused="+pausedPosition.get()+" restored="+restored.get()
                +" stationary=true watchdog=null closed=true resumed=true");
    }

    private static boolean pausedReady(OfflineFeedActivity a) {
        ShortVideoFeedFragment f=fragment(a);
        View cell=activeCell(a),button=cell==null?null:cell.findViewById(R.id.btnPlayPause);
        View icon=cell==null?null:cell.findViewById(R.id.playIcon);
        return a.hasWindowFocus() && Boolean.TRUE.equals(field(f,"prepared"))
                && Boolean.TRUE.equals(field(f,"userPaused")) && nativePlayer(a)!=null && !nativePlaying(a)
                && field(f,"watchdog")==null && button!=null && button.getContentDescription()!=null
                && "继续播放".contentEquals(button.getContentDescription())
                && icon!=null && icon.getVisibility()==View.VISIBLE;
    }

    private static void assertClockStationary(Instrumentation inst,OfflineFeedActivity a,long position,int delay) {
        SystemClock.sleep(delay);
        inst.runOnMainSync(() -> {
            assertTrue("pause state lost",pausedReady(a));
            assertTrue("paused native clock advanced",Math.abs(nativePosition(a)-position)<=250);
        });
    }

    private static void touch(Instrumentation inst,int x,int y) {
        long now=SystemClock.uptimeMillis();
        pointer(inst,now,MotionEvent.ACTION_DOWN,x,y);
        SystemClock.sleep(45);
        pointer(inst,now,MotionEvent.ACTION_UP,x,y);
    }

    /** Test-only barrier confirms native release and opened-handle closure, not a player callback. */
    private static void drainRetirement() throws Exception {
        java.lang.reflect.Field ops=ShortVideoFeedFragment.class.getDeclaredField("SHORT_PLAYER_OPS");
        ops.setAccessible(true);
        ((ThreadPoolExecutor)ops.get(null)).submit(() -> {}).get(15,TimeUnit.SECONDS);
    }

    private static void saveProof(Context ctx,Bitmap frame,String name) {
        try {
            java.io.ByteArrayOutputStream bytes=new java.io.ByteArrayOutputStream();
            assertTrue(frame.compress(Bitmap.CompressFormat.PNG,100,bytes));
            byte[] png=bytes.toByteArray();
            File external=ctx.getExternalFilesDir(null);
            assertNotNull(external);
            File shots=new File(external,"ui-shots");
            assertTrue(shots.isDirectory() || shots.mkdirs());
            write(new File(shots,"offline-feed-"+name+".png"),png);
            // KitKat adb shell cannot safely pipe arbitrary PNG bytes to host, use private base64.
            File proof=new File(ctx.getFilesDir(),"offline-feed-proof");
            assertTrue(proof.isDirectory() || proof.mkdirs());
            write(new File(proof,name+".png.b64"),android.util.Base64.encode(png,android.util.Base64.NO_WRAP));
        } catch (Exception failure) { throw new AssertionError("offline compositor proof capture failed",failure); }
    }

    private static void receipt(Instrumentation inst,String line) {
        android.os.Bundle b=new android.os.Bundle();
        b.putString("stream","\n"+line+"\n");
        inst.sendStatus(2,b);
    }

    private static String fixtureHash(String manifest,String filename) {
        for(String row:manifest.split("\\r?\\n")) {
            String[] values=row.trim().split("\\s+",2);
            if(values.length==2 && filename.equals(values[1]) && values[0].matches("[0-9a-f]{64}"))
                return values[0];
        }
        throw new AssertionError("missing verified host fixture SHA");
    }

    private static String sha256(byte[] bytes) throws Exception {
        StringBuilder value=new StringBuilder();
        for(byte b:MessageDigest.getInstance("SHA-256").digest(bytes))
            value.append(String.format(Locale.US,"%02x",b&255));
        return value.toString();
    }

    private interface Check { boolean get(); }
    private static boolean await(Instrumentation i, long timeout, Check c) {
        long end = SystemClock.uptimeMillis() + timeout;
        AtomicBoolean hit = new AtomicBoolean();
        do {
            i.runOnMainSync(() -> hit.set(c.get()));
            if (hit.get()) return true;
            SystemClock.sleep(90);
        } while (SystemClock.uptimeMillis() < end);
        return false;
    }
    private static Rect bounds(Instrumentation i, Activity a, int id) {
        Rect out = new Rect();
        i.runOnMainSync(() -> {
            View v=a.findViewById(id);
            if (v != null && v.isShown()) v.getGlobalVisibleRect(out);
        });
        return out;
    }
    private static boolean visible(Instrumentation i, Activity a, int id) {
        Rect r=bounds(i,a,id); return r.width()>=10 && r.height()>=18 && safePoint(a,r)!=null;
    }
    private static void tap(Instrumentation i, Activity a, int id) {
        Rect r=bounds(i,a,id);
        assertTrue("touch target unavailable #" + id, r.width()>=10 && r.height()>=10);
        int[] point=safePoint(a,r);
        assertNotNull("round-safe touch target unavailable",point);
        touch(i,point[0],point[1]);
    }
    private static boolean insideRound(Activity a,int x,int y) {
        ScreenProfile.Profile profile=ScreenProfile.current(a);
        return !profile.roundUi || com.RobinNotBad.BiliClient.util.RoundGeometry.isInsideCircle(
                x,y,profile.widthPx/2,profile.heightPx/2,Math.max(1,profile.radius-2));
    }

    private static int[] safePoint(Activity a,Rect bounds) {
        Rect r=new Rect(bounds);
        r.inset(2,2);
        if (r.isEmpty()) return null;
        ScreenProfile.Profile profile=ScreenProfile.current(a);
        int x=profile.roundUi?Math.max(r.left,Math.min(r.right-1,profile.widthPx/2)):r.centerX();
        int y=profile.roundUi?Math.max(r.top,Math.min(r.bottom-1,profile.heightPx/2)):r.centerY();
        return insideRound(a,x,y)?new int[]{x,y}:null;
    }
    private static void swipe(Instrumentation i, Activity a, int id, boolean up) {
        Rect r=bounds(i,a,id);
        assertTrue(r.height()>60);
        int x=r.centerX(), from=r.top+r.height()*(up?72:28)/100, to=r.top+r.height()*(up?28:72)/100;
        long now=SystemClock.uptimeMillis();
        pointer(i,now,MotionEvent.ACTION_DOWN,x,from);
        for(int n=1;n<=7;n++) { SystemClock.sleep(35); pointer(i,now,MotionEvent.ACTION_MOVE,x,from+(to-from)*n/7); }
        pointer(i,now,MotionEvent.ACTION_UP,x,to);
    }
    private static void pointer(Instrumentation i,long down,int action,int x,int y) {
        MotionEvent e=MotionEvent.obtain(down,SystemClock.uptimeMillis(),action,x,y,0);
        e.setSource(InputDevice.SOURCE_TOUCHSCREEN);
        try { i.sendPointerSync(e); } finally { e.recycle(); }
    }
    private static void writeNeutralCover(File folder) throws Exception {
        Bitmap cover=Bitmap.createBitmap(8,8,Bitmap.Config.ARGB_8888);
        cover.eraseColor(0xff444444);
        try (FileOutputStream out=new FileOutputStream(new File(folder,"cover.png"))) {
            assertTrue(cover.compress(Bitmap.CompressFormat.PNG,100,out));
        } finally { cover.recycle(); }
    }
    private static File folder(File root,String name) { File f=new File(root,name); assertTrue(f.mkdirs()); return f; }
    private static void write(File target,byte[] bytes) throws Exception {
        try(FileOutputStream out=new FileOutputStream(target)) { out.write(bytes); }
    }
}
