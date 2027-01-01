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
import com.RobinNotBad.BiliClient.activity.video.shortvideo.ShortVideoPagerAdapter;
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
        run(inst, ScreenProfile.isRoundUi(inst.getTargetContext()), false, false);
    }

    static void run(Instrumentation inst, boolean round, boolean allowKnownAcore) throws Exception {
        run(inst, round, true, allowKnownAcore);
    }

    private static void run(Instrumentation inst, boolean round, boolean highZoom, boolean allowKnownAcore) throws Exception {
        Context ctx = inst.getTargetContext();
        assertTrue("only disposable debug emulator fixture", BuildConfig.DEBUG &&
                (Build.PRODUCT.contains("sdk") || Build.FINGERPRINT.contains("generic")));
        SharedPreferences prefs = ctx.getSharedPreferences("default", Context.MODE_PRIVATE);
        assertEquals("no authenticated test account", 0L, prefs.getLong(SharedPreferencesUtil.mid, 0L));
        Map<String, ?> before = prefs.getAll();
        String[] keys = {"save_path_video", "dpi", ScreenProfile.KEY_MODE, ScreenProfile.KEY_ROUND_ENABLED,
                "player_codec", "short_video_home_feed", "short_video_prebuffer", "setup", "disclaimer_shown",
                "hiwear_announcement_auto_check", "update_log_seen_code", "update_check_on_start", "message_update_check_enable",
                "dynamic_update_check_enable", "crash_report_enabled_v2", "crash_report_notice_v2",
                "crash_report_notice_121", "usage_stats_enabled_v2", "async_inflate_enable"};
        android.util.Log.i("RBOfflineFeed", "RB_OFFLINE_PROOF_BEGIN");
        File root = File.createTempFile("offline-feed-private-path-", ".dir", ctx.getCacheDir());
        assertTrue(root.delete() && root.mkdirs());
        File good = folder(root, "good"), bad = folder(root, "bad");
        File goodFile = new File(good, "video.mp4"), badFile = new File(bad, "video.mp4");
        // Valid neutral artwork keeps the existing cache list from logging failed image loads
        // during the media path audit. Playback still must remove the actual cover.
        writeFixtureCover(good);
        writeFixtureCover(bad);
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
        writeFixtureCover(audioOnly);
        File loading = folder(root, "downloading");
        writeFixtureCover(loading);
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
        OfflineFeedDeviceEvidence.Route<OfflineFeedActivity> watcher=null;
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
                    .putBoolean("hiwear_announcement_auto_check", false).putBoolean("update_check_on_start", false).putBoolean("message_update_check_enable", false)
                    .putBoolean("dynamic_update_check_enable", false).putBoolean("crash_report_enabled_v2", false)
                    .putBoolean("crash_report_notice_v2", true).putBoolean("crash_report_notice_121", true)
                    .putBoolean("usage_stats_enabled_v2", false).putBoolean("async_inflate_enable", false).commit());
            list = (LocalListActivity) inst.startActivitySync(new Intent(ctx, LocalListActivity.class).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK));
            final LocalListActivity listing = list;
            if (highZoom) OfflineFeedDeviceEvidence.main(() -> assertLegacyGeometry(listing, round));
            // Keep the flags from the exact main-thread poll that failed, not
            // a later window snapshot after instrumentation has unwound.
            boolean[] entryState = new boolean[4];
            Check entryCheck=()->{
                View v=listing.findViewById(R.id.local_feed_entry);
                entryState[0] = listing.hasWindowFocus();
                entryState[1] = v != null;
                entryState[2] = v != null && v.getVisibility() == View.VISIBLE;
                entryState[3] = v != null && v.isClickable();
                return entryState[0] && entryState[1] && entryState[2] && entryState[3];
            };
            OfflineAcoreCrash acore=OfflineAcoreCrash.create(inst,listing,highZoom&&allowKnownAcore,
                    (frame,name)->saveProof(ctx,frame,name));
            boolean ready=acore==null?await(inst,10000,entryCheck):acore.awaitEntry(entryCheck::get,entryState);
            assertTrue("cache header never exposes a clickable 刷视频 card focus=" + entryState[0]
                    + " present=" + entryState[1] + " visible=" + entryState[2]
                    + " clickable=" + entryState[3], ready);
            watcher=new OfflineFeedDeviceEvidence.Route<>(listing.getApplication(),OfflineFeedActivity.class);
            final OfflineFeedDeviceEvidence.Route<OfflineFeedActivity> route=watcher;
            OfflineFeedDeviceEvidence.main(route::register);
            OfflineFeedDeviceEvidence.EntryTarget target=OfflineFeedDeviceEvidence.reach(inst,listing,(frame,name)->saveProof(ctx,frame,name));
            AtomicReference<OfflineFeedDeviceEvidence.EntryTarget> current=new AtomicReference<>();
            OfflineFeedDeviceEvidence.main(()->current.set(OfflineFeedDeviceEvidence.target(listing)));
            assertTrue("entry changed after actual composited title proof",target.same(current.get()));
            receipt(inst,"OFFLINE_ENTRY_TOUCH card="+target.card+" title="+target.title+" ink="+target.ink+" point="+target.x+","+target.y);
            OfflineFeedDeviceEvidence.requireOwnedWindow(inst,listing);
            OfflineFeedDeviceEvidence.main(()->current.set(OfflineFeedDeviceEvidence.target(listing)));
            assertTrue("entry glyph geometry changed at injection",target.same(current.get()));
            touch(inst,target.x,target.y);
            boolean entered=await(inst,10000,route::focused);
            feed=route.created.get();
            receipt(inst,"OFFLINE_ENTRY_ROUTE created="+route.count.get()+" history="+route.history+" actualFocused="+entered);
            assertTrue("physical click did not create exactly one new focused cache feed",entered);
            OfflineFeedDeviceEvidence.main(route::unregister);
            watcher=null;
            final OfflineFeedActivity playing = feed;
            receipt(inst,"OFFLINE_STAGE entry-focused wait-first-item");
            assertTrue("no first local item", await(inst, 12000, () -> item(playing) != null));
            AtomicBoolean initiallyBad = new AtomicBoolean();
            OfflineFeedDeviceEvidence.main(() -> {
                assertEquals(round, ScreenProfile.isRoundUi(playing));
                if (highZoom) assertLegacyGeometry(playing, round);
                assertEquals(2, playing.<androidx.recyclerview.widget.RecyclerView>findViewById(R.id.recyclerView).getAdapter().getItemCount());
                initiallyBad.set("bad".equals(item(playing).title));
                assertTrue("unexpected cached media", initiallyBad.get() || "good".equals(item(playing).title));
            });
            if (highZoom) receipt(inst, "OFFLINE_GEOMETRY width=240 height=240 density=288 round="+round);
            receipt(inst,"OFFLINE_STAGE first-item ready initiallyBad="+initiallyBad.get());
            if (!initiallyBad.get()) {
                pixelsAndClock(inst, playing, true);
                seekActual(inst,playing,true);
                awaitControlsHidden(inst, playing);
                swipe(inst, playing, R.id.recyclerView, true);
            }
            receipt(inst,"OFFLINE_STAGE await-terminal-bad");
            assertTrue("corrupt local source must reach retry UI in same page", await(inst, 25000, () ->
                    item(playing) != null && "bad".equals(item(playing).title) && terminal(playing)));
            receipt(inst,"OFFLINE_STAGE bad-terminal cover-rebind");
            exerciseCoverRebind(inst,ctx,playing,bad);
            assertTrue(badFile.delete());
            tap(inst, feed, R.id.textPlayHint);
            assertTrue("deleted source retry must report local file unavailable", await(inst, 10000, () ->
                    terminal(playing) && ((TextView) playing.findViewById(R.id.textPlayHint)).getText().toString().contains("缓存文件")));
            write(badFile, clip);
            tap(inst, feed, R.id.textPlayHint);
            // Leave the actual Activity while prepare may still be queued. (No mocked IJK callbacks.)
            receipt(inst,"OFFLINE_STAGE retry-background-open-blocker");
            blocker=openBackgroundBlocker(inst,playing,"preparing");
            assertTrue("background local feed did not retire its player", await(inst, 6000, () ->
                    field(fragment(playing), "player") == null && !Boolean.TRUE.equals(field(fragment(playing), "localForeground"))));
            drainRetirement();
            SystemClock.sleep(700);
            OfflineFeedDeviceEvidence.main(() -> {
                assertNull("late callback recreated a background player",field(fragment(playing),"player"));
                assertNull("queued prepare left a pending opened cache handle",field(fragment(playing),"pendingLocalOpen"));
                assertNull("background local source was not detached",field(fragment(playing),"activeLocalSource"));
            });
            receipt(inst,"OFFLINE_PREPARE_RETIRE player=null pending=null source=null");
            final LocalListActivity cover = blocker;
            OfflineFeedDeviceEvidence.finishBlocker(inst, cover, playing, round && !highZoom);
            blocker = null;
            assertTrue("retry did not reopen same repaired local source", await(inst, 12000, () ->
                    item(playing) != null && "bad".equals(item(playing).title)));
            pixelsAndClock(inst, playing, false);
            // Resume intentionally leaves auto-hide unarmed until user interaction.
            // Reuse the EXISTING real seek, then observe its natural visibility change.
            SeekWitness hiddenPrerequisite=seekActual(inst,playing,false,highZoom);
            if(highZoom)verifyHiddenControlHit(inst,ctx,playing,hiddenPrerequisite);
            exercisePausedResume(inst,ctx,playing,round && !highZoom);
            awaitControlsHidden(inst, playing);
            swipe(inst, playing, R.id.recyclerView, initiallyBad.get());
            assertTrue("next/previous cache not selected", await(inst, 10000, () -> item(playing) != null && "good".equals(item(playing).title)));
            pixelsAndClock(inst, playing, true);
            seekActual(inst,playing,true);
            OfflineFeedDeviceEvidence.main(() -> {
                ShortVideoFeedFragment f = fragment(playing);
                assertNull("local feed must not construct remote stream resolver", field(f, "streamRequests"));
                assertNull("local feed must not construct network proxy", field(f, "activeProxy"));
                assertEquals(View.GONE, playing.findViewById(R.id.actionColumn).getVisibility());
            });
            ExitOwners firstExit=exitOwners(inst,playing);
            realBack(inst,playing,listing,firstExit,"first");
            verifyIntegrity(inst,requests,denied,goodFile,badFile,loading,ts.length,clip.length,expectedTs,expectedMp4,"first");
            assertCoverReleased(inst,firstExit,"first");

            // Return through the user's real cache entry, not a direct launch or stale Activity.
            OfflineFeedActivity reopened=reenter(inst,ctx,listing,playing);
            feed=reopened;
            assertTrue("reentered cache feed has real new items",await(inst,12000,()->item(reopened)!=null));
            AtomicBoolean blue=new AtomicBoolean();
            OfflineFeedDeviceEvidence.main(()->{
                assertEquals(2,reopened.<androidx.recyclerview.widget.RecyclerView>findViewById(R.id.recyclerView).getAdapter().getItemCount());
                assertTrue("reentered unexpected media","good".equals(item(reopened).title)||"bad".equals(item(reopened).title));
                blue.set("good".equals(item(reopened).title));
                assertNull(field(fragment(reopened),"streamRequests"));assertNull(field(fragment(reopened),"activeProxy"));
                if(highZoom)assertLegacyGeometry(reopened,round);
            });
            pixelsAndClock(inst,reopened,blue.get(),"reentry-playing");
            ExitOwners secondExit=exitOwners(inst,reopened);
            realBack(inst,reopened,listing,secondExit,"reentry");
            verifyIntegrity(inst,requests,denied,goodFile,badFile,loading,ts.length,clip.length,expectedTs,expectedMp4,"final");
            assertCoverReleased(inst,secondExit,"reentry");
            receipt(inst,"OFFLINE_REENTRY actualTouch=true distinctActivity=true realClock=true secondExit=true");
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
            final OfflineFeedDeviceEvidence.Route<OfflineFeedActivity> route=watcher;
            final Activity a=feed!=null?feed:route==null?null:route.created.get(),b=blocker,c=list;
            try {
                if(route!=null)OfflineFeedDeviceEvidence.main(route::unregister);
                OfflineFeedDeviceEvidence.main(()->{
                    if(a!=null&&!a.isFinishing())a.finish();
                    if(b!=null&&!b.isFinishing())b.finish();
                    if(c!=null&&!c.isFinishing())c.finish();
                });
                assertTrue("fixture activities did not retire",await(inst,6000,()->
                        (a==null||a.isDestroyed()||a.isFinishing())&&(b==null||b.isDestroyed()||b.isFinishing())
                        &&(c==null||c.isDestroyed()||c.isFinishing())));
                drainRetirement();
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

    private static final class ExitOwners {
        final ShortVideoPagerAdapter adapter;
        final java.util.ArrayList<ShortVideoPagerAdapter.Holder> holders;
        final LocalCacheDataSource source;
        ExitOwners(ShortVideoPagerAdapter adapter,java.util.ArrayList<ShortVideoPagerAdapter.Holder> holders,LocalCacheDataSource source){
            this.adapter=adapter;this.holders=holders;this.source=source;
        }
    }

    private static ExitOwners exitOwners(Instrumentation inst,OfflineFeedActivity a) {
        AtomicReference<ExitOwners> owners=new AtomicReference<>();
        assertTrue("all live ownership tracked before actual back",await(inst,5000,()->{
            ShortVideoPagerAdapter.Holder current=currentCoverHolder(a);
            if(!coverCompleted(current,true))return false;
            ShortVideoPagerAdapter adapter=(ShortVideoPagerAdapter)a.<androidx.recyclerview.widget.RecyclerView>findViewById(R.id.recyclerView).getAdapter();
            LocalCacheDataSource source=(LocalCacheDataSource)field(fragment(a),"activeLocalSource");
            if(adapter==null||source==null)return false;
            java.util.ArrayList<ShortVideoPagerAdapter.Holder> bound=new java.util.ArrayList<>();
            for(Object h:(java.util.Set<?>)field(adapter,"boundLocalCovers"))bound.add((ShortVideoPagerAdapter.Holder)h);
            assertTrue("current real holder must belong to local cover registry",bound.contains(current));
            owners.set(new ExitOwners(adapter,bound,source));return true;
        }));
        return owners.get();
    }
    private static void realBack(Instrumentation inst,OfflineFeedActivity playing,LocalListActivity listing,ExitOwners owners,String phase) throws Exception {
        inst.sendKeyDownUpSync(KeyEvent.KEYCODE_BACK);
        assertTrue("system back must finish actual feed",await(inst,10000,()->playing.isFinishing()||playing.isDestroyed()));
        assertTrue("system back must return to original cache page",await(inst,10000,listing::hasWindowFocus));
        drainRetirement();
        assertEquals("released source must close after native retirement",-1,owners.source.readAt(0,new byte[1],0,1));
        receipt(inst,"OFFLINE_FD_EXIT phase="+phase+" closed=true actualBack=true originalListFocused=true");
    }
    private static void assertCoverReleased(Instrumentation inst,ExitOwners owners,String phase) {
        boolean all=await(inst,5000,()->{
            if(!Boolean.TRUE.equals(field(owners.adapter,"localCoversDisposed"))
                    ||!((java.util.Set<?>)field(owners.adapter,"boundLocalCovers")).isEmpty())return false;
            for(ShortVideoPagerAdapter.Holder h:owners.holders)
                if(field(h,"ownedLocalCover")!=null||h.coverImage.getDrawable()!=null
                        ||field(h,"pendingLocalCover")!=null||Boolean.TRUE.equals(field(h,"coverLoading")))return false;
            return true;
        });
        AtomicReference<String> detail=new AtomicReference<>();
        OfflineFeedDeviceEvidence.main(()->{
            int owned=0,drawable=0,pending=0,worker=0;
            for(ShortVideoPagerAdapter.Holder h:owners.holders){
                if(field(h,"ownedLocalCover")!=null)owned++;
                if(h.coverImage.getDrawable()!=null)drawable++;
                if(field(h,"pendingLocalCover")!=null)pending++;
                if(Boolean.TRUE.equals(field(h,"coverLoading")))worker++;
            }
            detail.set("OFFLINE_COVER_RECYCLE phase="+phase+" tracked="+owners.holders.size()+" ownerRefs="+owned+" drawables="+drawable
                    +" pending="+pending+" workers="+worker+" disposed="+field(owners.adapter,"localCoversDisposed")
                    +" registry="+((java.util.Set<?>)field(owners.adapter,"boundLocalCovers")).size());
        });
        receipt(inst,detail.get());
        assertTrue("actual feed exit must clear all local cover and view references",all);
    }
    private static void verifyIntegrity(Instrumentation inst,AtomicInteger requests,MockWebServer denied,File goodFile,File badFile,
                                        File loading,int tsLength,int mp4Length,String expectedTs,String expectedMp4,String phase) throws Exception {
        assertEquals("offline feed must issue zero Java HTTP requests",0,requests.get());
        assertEquals("disguised playlist must issue zero native HTTP requests",0,denied.getRequestCount());
        assertTrue("feed must not mutate downloadable media",goodFile.isFile()&&badFile.isFile()
                &&goodFile.length()==tsLength&&badFile.length()==mp4Length&&new File(loading,".DOWNLOADING").isFile());
        assertEquals("original TS cache bytes unchanged",expectedTs,sha256(PlayerBatteryAudioDeviceTest.readFixture(goodFile)));
        assertEquals("repaired MP4 cache bytes unchanged",expectedMp4,sha256(PlayerBatteryAudioDeviceTest.readFixture(badFile)));
        receipt(inst,("final".equals(phase)?"OFFLINE_FEED_HASH":"OFFLINE_FIRST_EXIT_INTEGRITY")+" mp4="+expectedMp4+" ts="+expectedTs
                +" java_http="+requests.get()+" native_hls_http="+denied.getRequestCount()+" released=true");
    }
    private static OfflineFeedActivity reenter(Instrumentation inst,Context ctx,LocalListActivity list,OfflineFeedActivity previous) {
        OfflineFeedDeviceEvidence.Route<OfflineFeedActivity> route=new OfflineFeedDeviceEvidence.Route<>(list.getApplication(),OfflineFeedActivity.class);
        OfflineFeedDeviceEvidence.main(route::register);boolean entered=false;
        try{
            OfflineFeedDeviceEvidence.EntryTarget target=OfflineFeedDeviceEvidence.reach(inst,list,
                    (frame,name)->saveProof(ctx,frame,"entry-before-touch".equals(name)?"entry-reentry"
                            :"entry-last-drag".equals(name)?"entry-reentry-last-drag":"entry-reentry-unmatched"));
            AtomicReference<OfflineFeedDeviceEvidence.EntryTarget> now=new AtomicReference<>();
            OfflineFeedDeviceEvidence.main(()->now.set(OfflineFeedDeviceEvidence.target(list)));
            assertTrue("reentry actual glyph changed before click",target.same(now.get()));
            OfflineFeedDeviceEvidence.requireOwnedWindow(inst,list);
            OfflineFeedDeviceEvidence.main(()->now.set(OfflineFeedDeviceEvidence.target(list)));
            assertTrue("reentry glyph geometry changed at injection",target.same(now.get()));
            touch(inst,target.x,target.y);
            entered=await(inst,10000,route::focused)&&route.created.get()!=previous;
            receipt(inst,"OFFLINE_REENTRY_ROUTE created="+route.count.get()+" history="+route.history+" freshFocused="+entered);
            assertTrue("real cache reentry did not launch a different focused feed",entered);
            return route.created.get();
        }finally{
            if(!entered&&route.created.get()!=null)OfflineFeedDeviceEvidence.main(route.created.get()::finish);
            OfflineFeedDeviceEvidence.main(route::unregister);
        }
    }

    private static LocalListActivity openBackgroundBlocker(Instrumentation inst,OfflineFeedActivity owner,String phase) {
        OfflineFeedDeviceEvidence.Route<LocalListActivity> route=new OfflineFeedDeviceEvidence.Route<>(owner.getApplication(),LocalListActivity.class);
        OfflineFeedDeviceEvidence.main(route::register);
        boolean entered=false;
        try {
            OfflineFeedDeviceEvidence.main(()->owner.startActivity(new Intent(owner,LocalListActivity.class)));
            entered=await(inst,10000,route::focused);
            receipt(inst,"OFFLINE_BLOCKER phase="+phase+" created="+route.count.get()+" history="+route.history+" actualFocused="+entered);
            assertTrue("real distinct cache activity did not cover the feed",entered);
            return route.created.get();
        } finally {
            if(!entered&&route.created.get()!=null)OfflineFeedDeviceEvidence.main(route.created.get()::finish);
            OfflineFeedDeviceEvidence.main(route::unregister);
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
    private static ShortVideoPagerAdapter.Holder currentCoverHolder(OfflineFeedActivity a) {
        androidx.recyclerview.widget.RecyclerView rv=a.findViewById(R.id.recyclerView);
        Object index=field(fragment(a),"currentIndex");
        if(rv==null||!(index instanceof Integer))return null;
        androidx.recyclerview.widget.RecyclerView.ViewHolder holder=rv.findViewHolderForAdapterPosition((Integer)index);
        return holder instanceof ShortVideoPagerAdapter.Holder?(ShortVideoPagerAdapter.Holder)holder:null;
    }
    private static boolean coverCompleted(ShortVideoPagerAdapter.Holder h,boolean valid) {
        if(h==null||Boolean.TRUE.equals(field(h,"coverLoading"))
                ||!field(h,"coverGeneration").equals(field(h,"coverCompletedGeneration")))return false;
        Object owned=field(h,"ownedLocalCover");
        android.graphics.drawable.Drawable drawable=h.coverImage.getDrawable();
        if(!(drawable instanceof android.graphics.drawable.BitmapDrawable))return false;
        Bitmap shown=((android.graphics.drawable.BitmapDrawable)drawable).getBitmap();
        if(valid){
            if(owned!=shown||shown==null||shown.isRecycled())return false;
            int color=shown.getPixel(shown.getWidth()/2,shown.getHeight()/2);
            return greenPixel(color);
        }
        android.graphics.drawable.Drawable expected=h.coverImage.getResources().getDrawable(R.mipmap.placeholder);
        return owned==null&&expected instanceof android.graphics.drawable.BitmapDrawable
                &&shown!=null&&shown.sameAs(((android.graphics.drawable.BitmapDrawable)expected).getBitmap());
    }
    private static boolean greenPixel(int c) {
        return Math.abs(((c>>16)&255)-34)<=12 && Math.abs(((c>>8)&255)-136)<=12
                && Math.abs((c&255)-68)<=12;
    }
    private static double greenShare(Bitmap screen,Rect area,boolean round) {
        Rect r=new Rect(area);
        if(!r.intersect(0,0,screen.getWidth(),screen.getHeight()))return 0;
        int step=Math.max(1,Math.min(screen.getWidth(),screen.getHeight())/80);
        int green=0,count=0,rad=Math.min(screen.getWidth(),screen.getHeight())/2-3;
        int[] scan=new int[r.width()];
        for(int y=r.top;y<r.bottom;y+=step){
            screen.getPixels(scan,0,scan.length,r.left,y,scan.length,1);
            for(int x=r.left;x<r.right;x+=step){
            int dx=x-screen.getWidth()/2,dy=y-screen.getHeight()/2;
            if(round && ((long)dx*dx+(long)dy*dy>(long)rad*rad))continue;
            count++;if(greenPixel(scan[x-r.left]))green++;
            }
        }
        return count==0?0:(double)green/count;
    }
    private static final class CoverFrameTarget {
        final OfflineFeedActivity activity;
        final ShortVideoPagerAdapter.Holder owner;
        final Object drawable;
        final long generation;
        final int index;
        final Rect bounds;
        final OfflineFeedDeviceEvidence.EntryTarget hint;
        final boolean round;
        CoverFrameTarget(OfflineFeedActivity activity,ShortVideoPagerAdapter.Holder owner,
                         long generation,int index,Rect bounds,OfflineFeedDeviceEvidence.EntryTarget hint,boolean round){
            this.activity=activity;this.owner=owner;this.drawable=owner.coverImage.getDrawable();
            this.generation=generation;this.index=index;this.bounds=bounds;this.hint=hint;this.round=round;
        }
        boolean same(CoverFrameTarget t){
            return t!=null&&activity==t.activity&&owner==t.owner&&drawable==t.drawable&&generation==t.generation
                    &&index==t.index&&bounds.equals(t.bounds)&&hint.same(t.hint)&&round==t.round;
        }
        String geometry(){
            return "activity="+System.identityHashCode(activity)+" holder="+System.identityHashCode(owner)
                    +" gen="+generation+" index="+index+" cover="+bounds+" hint="+hint.ink;
        }
    }
    private static CoverFrameTarget coverTarget(OfflineFeedActivity a,boolean valid) {
        ShortVideoPagerAdapter.Holder h=currentCoverHolder(a);
        if(!a.hasWindowFocus()||a.isFinishing()||a.isDestroyed()
                ||item(a)==null||!"bad".equals(item(a).title)||!terminal(a)||!coverCompleted(h,valid)
                ||!h.coverImage.isShown())return null;
        Rect shown=new Rect();
        if(!OfflineFeedDeviceEvidence.screenBounds(h.coverImage,shown))return null;
        OfflineFeedDeviceEvidence.EntryTarget hint=OfflineFeedDeviceEvidence.terminalGlyph(a);
        return hint==null?null:new CoverFrameTarget(a,h,(Long)field(h,"coverGeneration"),
                (Integer)field(fragment(a),"currentIndex"),shown,hint,ScreenProfile.isRoundUi(a));
    }

    // Evidence only: a playback failure publishes both the persistent error hint and a
    // transient Snackbar. On a high-zoom circular panel these can overlap. Do not hide,
    // dismiss, mask, or exclude the actual Snackbar from the physical pixel assertion.
    private static void collectSnackbarGeometry(View root,Rect glyph,StringBuilder out) {
        String kind=root.getClass().getName();
        if(kind.endsWith("SnackbarLayout")||kind.endsWith("SnackbarBaseLayout")){
            Rect bounds=new Rect(),overlap=new Rect();
            if(OfflineFeedDeviceEvidence.screenBounds(root,bounds)){
                float alpha=1f;
                for(View v=root;v!=null;v=v.getParent() instanceof View?(View)v.getParent():null)
                    alpha*=v.getAlpha();
                if(glyph!=null){overlap.set(bounds);if(!overlap.intersect(glyph))overlap.setEmpty();}
                if(out.length()>0)out.append('|');
                out.append("visible=").append(root.isShown()).append(",rect=").append(bounds)
                        .append(",alpha=").append(alpha).append(",glyphOverlap=").append(overlap);
            }
        }
        if(root instanceof android.view.ViewGroup){
            android.view.ViewGroup children=(android.view.ViewGroup)root;
            for(int i=0;i<children.getChildCount();i++)collectSnackbarGeometry(children.getChildAt(i),glyph,out);
        }
    }
    private static String snackbarGeometry(OfflineFeedActivity a,CoverFrameTarget target) {
        StringBuilder out=new StringBuilder();
        collectSnackbarGeometry(a.getWindow().getDecorView(),target==null?null:target.hint.ink,out);
        return out.length()==0?"none":out.toString();
    }

    /** Diagnostic compression and binder receipts must not consume the real sampling
     * window. Retain the exact original bitmaps (at most 67 native 240² frames on the
     * diagnostic API19 round lane; <16 MiB). Serialize and recycle after the verdict,
     * also when the real proof fails. Try-with-resources preserves the first failure. */
    private static final class CoverSamples implements AutoCloseable {
        final Instrumentation inst;final Context ctx;final String name;final boolean diagnostic;
        final java.util.ArrayList<String> compositor=new java.util.ArrayList<>(),detail=new java.util.ArrayList<>();
        final java.util.ArrayList<Bitmap> frames=new java.util.ArrayList<>();
        Bitmap accepted;
        CoverSamples(Instrumentation inst,Context ctx,String name,boolean diagnostic){
            this.inst=inst;this.ctx=ctx;this.name=name;this.diagnostic=diagnostic;
        }
        void add(Bitmap frame,String observed,String sample,boolean confirm){
            assertTrue("bounded diagnostic samples",frames.size()<67);
            compositor.add(observed);detail.add(sample);frames.add(diagnostic?frame:null);
            if(confirm)accepted=frame;
        }
        public void close(){
            try {
                for(int i=0;i<frames.size();i++){
                    Bitmap frame=frames.get(i);
                    if(frame!=null)saveProof(ctx,frame,name+"-sample-"+(i+1));
                    if(compositor.get(i)!=null)receipt(inst,compositor.get(i));
                    if(detail.get(i)!=null)receipt(inst,detail.get(i));
                }
                if(accepted!=null)saveProof(ctx,accepted,name);
            }finally{
                for(Bitmap frame:frames)if(frame!=null&&frame!=accepted)frame.recycle();
                if(accepted!=null)accepted.recycle();
            }
        }
    }

    // Keep both independent captures AND their actual owner/glyph observations within
    // the same original 6.5s deadline; only serializing already recorded evidence is
    // deferred. Never dismiss, mask, or accelerate the intentional Snackbar.
    private static void coverProof(Instrumentation inst,Context ctx,OfflineFeedActivity a,String name,boolean valid) {
        assertTrue("actual current error page cover and visible terminal glyph",await(inst,5000,()->coverTarget(a,valid)!=null));
        final long started=SystemClock.uptimeMillis(),deadline=started+6500;
        final boolean diagnostic=Build.VERSION.SDK_INT==19&&ScreenProfile.isRoundUi(a);
        long totalCaptureMs=0,lastValidEnd=-1;
        int sample=0;
        CoverFrameTarget anchor=null;
        try(CoverSamples samples=new CoverSamples(inst,ctx,name,diagnostic)){
            while(SystemClock.uptimeMillis()<deadline){
                AtomicReference<CoverFrameTarget> before=new AtomicReference<>(),after=new AtomicReference<>();
                AtomicReference<String> snackBefore=new AtomicReference<>("not-sampled"),snackAfter=new AtomicReference<>("not-sampled");
                android.util.DisplayMetrics displayBefore=new android.util.DisplayMetrics(),displayAfter=new android.util.DisplayMetrics();
                OfflineFeedDeviceEvidence.main(()->{
                    before.set(coverTarget(a,valid));
                    a.getWindowManager().getDefaultDisplay().getRealMetrics(displayBefore);
                    if(diagnostic)snackBefore.set(snackbarGeometry(a,before.get()));
                });
                CoverFrameTarget target=before.get();
                long request=SystemClock.uptimeMillis();
                if(request>=deadline)break;
                // Geometry measured in the actual before snapshot, checked again after.
                Bitmap screen=OfflineFeedDeviceEvidence.capture(inst,displayBefore.widthPixels,displayBefore.heightPixels);
                long returned=SystemClock.uptimeMillis(),captureMs=returned-request;
                totalCaptureMs+=captureMs;
                sample++;
                assertTrue("bounded independent compositor samples",sample<=67);
                boolean match=false,timely=false,confirm=false,retained=false;
                String observed=null,detail=null;
                try {
                    OfflineFeedDeviceEvidence.main(()->{
                        after.set(coverTarget(a,valid));
                        a.getWindowManager().getDefaultDisplay().getRealMetrics(displayAfter);
                        if(diagnostic)snackAfter.set(snackbarGeometry(a,after.get()));
                    });
                    if(screen!=null){
                        if(diagnostic)assertTrue("bounded native diagnostic framebuffer",
                                screen.getWidth()==240&&screen.getHeight()==240);
                        double[] glyph=target==null?new double[]{-1,-1}:target.hint.score(screen);
                        double green=target==null?0:greenShare(screen,target.bounds,target.round);
                        match=target!=null&&target.same(after.get())&&glyph[0]>=.45&&glyph[1]>=20
                                &&displayBefore.widthPixels==displayAfter.widthPixels
                                &&displayBefore.heightPixels==displayAfter.heightPixels
                                &&(valid?green>=.10:green<=.01);
                        long scored=SystemClock.uptimeMillis();
                        timely=match&&returned<=deadline&&scored<=deadline;
                        confirm=timely&&anchor!=null&&anchor.same(target)&&lastValidEnd<=deadline;
                        observed="OFFLINE_COVER_COMPOSITOR name="+name+" green="+green+" terminalGlyph="+glyph[0]+" contrast="+glyph[1]
                                +" stable="+(confirm?2:timely?1:0);
                        if(diagnostic)detail="OFFLINE_COVER_SAMPLE name="+name+" sample="+sample+" png=true "
                                +" request_ms="+(request-started)+" returned_ms="+(returned-started)+" capture_ms="+captureMs
                                +" totalCapture_ms="+totalCaptureMs+" observed_ms="+(scored-started)
                                +" deadline_ms=6500 extra=false match="+match
                                +" before="+(target==null?"none":target.geometry())
                                +" after="+(after.get()==null?"none":after.get().geometry())
                                +" snackbarBefore="+snackBefore.get()+" snackbarAfter="+snackAfter.get()
                                +" diagnosticsDeferred=true";
                    }else if(diagnostic)detail="OFFLINE_COVER_SAMPLE name="+name+" sample="+sample+" png=false "
                            +" request_ms="+(request-started)+" returned_ms="+(returned-started)
                            +" capture_ms="+captureMs+" totalCapture_ms="+totalCaptureMs
                            +" extra=false snackbarBefore="+snackBefore.get()+" snackbarAfter="+snackAfter.get()
                            +" diagnosticsDeferred=true";
                    samples.add(screen,observed,detail,confirm);retained=screen!=null&&(diagnostic||confirm);
                    if(confirm)return;
                }finally{if(screen!=null&&!retained)screen.recycle();}
                anchor=timely?target:null;
                lastValidEnd=anchor!=null?returned:-1;
                if(SystemClock.uptimeMillis()+100>=deadline)break;
                SystemClock.sleep(100); // Original independent-sample interval.
            }
            throw new AssertionError("no two real composited terminal cover frames for "+name);
        }
    }
    private static void rebindCurrentCover(Instrumentation inst,OfflineFeedActivity a,boolean valid) {
        AtomicReference<ShortVideoPagerAdapter.Holder> prior=new AtomicReference<>();
        java.util.concurrent.atomic.AtomicLong gen=new java.util.concurrent.atomic.AtomicLong(-1);
        OfflineFeedDeviceEvidence.main(()->{
            ShortVideoPagerAdapter.Holder h=currentCoverHolder(a);assertNotNull(h);
            prior.set(h);gen.set((Long)field(h,"coverGeneration"));
            androidx.recyclerview.widget.RecyclerView rv=a.findViewById(R.id.recyclerView);
            // Trigger the production RecyclerView bind. Never call its cover decoder directly.
            rv.getAdapter().notifyItemChanged((Integer)field(fragment(a),"currentIndex"));
        });
        assertTrue("new actual holder generation did not complete cover bind",await(inst,6000,()->{
            ShortVideoPagerAdapter.Holder h=currentCoverHolder(a);
            return h!=null&&(prior.get()!=h||(Long)field(h,"coverGeneration")!=gen.get())&&coverCompleted(h,valid);
        }));
    }
    private static void exerciseCoverRebind(Instrumentation inst,Context ctx,OfflineFeedActivity a,File badFolder) throws Exception {
        File cover=new File(badFolder,"cover.png");
        coverProof(inst,ctx,a,"cover-valid",true);
        try{
            // Valid art was scanned before the feed opened; only now corrupt/delete it.
            write(cover,new byte[]{1,2,3,4,5});rebindCurrentCover(inst,a,false);coverProof(inst,ctx,a,"cover-corrupt",false);
            assertTrue(cover.delete());rebindCurrentCover(inst,a,false);coverProof(inst,ctx,a,"cover-deleted",false);
        }finally{writeFixtureCover(badFolder);}
        rebindCurrentCover(inst,a,true);coverProof(inst,ctx,a,"cover-restored",true);
        receipt(inst,"OFFLINE_COVER valid=true corruptPlaceholder=true deletedPlaceholder=true restored=true actualRebind=true");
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

    private static Bitmap captureScreen(Instrumentation inst,Activity a) {
        return OfflineFeedDeviceEvidence.capture(inst,a);
    }

    private static void pixelsAndClock(Instrumentation inst,OfflineFeedActivity a,boolean blue) {
        pixelsAndClock(inst,a,blue,blue?"ts-playing":"mp4-playing");
    }
    private static void pixelsAndClock(Instrumentation inst,OfflineFeedActivity a,boolean blue,String proofName) {
        receipt(inst,"OFFLINE_STAGE wait-holder-and-texture format="+(blue?"TS":"MP4"));
        assertTrue("current holder must expose the real expected IJK frame",await(inst,25000,() -> foregroundFrameVisible(a,blue)));
        receipt(inst,"OFFLINE_STAGE holder-texture-ready format="+(blue?"TS":"MP4")+" wait-compositor");
        long deadline=SystemClock.uptimeMillis()+6000;
        boolean frame=false;
        int stable=0;
        do {
            Rect area=bounds(inst,a,R.id.videoTexture);
            receipt(inst,"OFFLINE_STAGE capture-start format="+(blue?"TS":"MP4"));
            Bitmap screen=captureScreen(inst,a);
            receipt(inst,"OFFLINE_STAGE capture-returned format="+(blue?"TS":"MP4")+" nonnull="+(screen!=null));
            boolean correct=false;
            if (screen!=null) {
                try {
                    AtomicBoolean current=new AtomicBoolean();
                    OfflineFeedDeviceEvidence.main(() -> current.set(foregroundFrameVisible(a, blue)));
                    correct=current.get() && area.equals(bounds(inst,a,R.id.videoTexture)) && colorVotes(screen,area,blue)>=16;
                    if (correct && ++stable>=2) {
                        saveProof(inst.getTargetContext(),screen,proofName);
                        frame=true;
                    }
                } finally { screen.recycle(); }
            }
            if (!correct) stable=0;
            if (frame) break;
            SystemClock.sleep(100);
        } while (SystemClock.uptimeMillis()<deadline);
        assertTrue("composited screen (not an obscured TextureView) must show distinct expected color",frame);
        receipt(inst,"OFFLINE_STAGE compositor-ready wait-native-clock format="+(blue?"TS":"MP4"));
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

    /** Regression for a real INVISIBLE bottomInfo retaining the old geometric hit rect
     * on API 19/21. No test-added layout, direct visibility call, or manufactured gesture
     * result: natural auto-hide, one genuine video touch, two genuine native controls. */
    private static boolean sameMedia(OfflineFeedActivity a,ShortVideoItem item,IjkMediaPlayer player) {
        return a.hasWindowFocus()&&!a.isDestroyed()&&!a.isFinishing()
                &&item(a)==item&&nativePlayer(a)==player;
    }

    /** Actual full hidden-viewport color proof for this deliberately uniform red
     * MP4 fixture, including the letterbox/Back arrow outside the video rectangle.
     * Not a general video-image comparison. Every physical safe pixel is tested. */
    private static final class HiddenPixels {
        final int red,black,bad;
        HiddenPixels(int red,int black,int bad){this.red=red;this.black=black;this.bad=bad;}
        boolean valid(){return red>0&&black>0&&bad==0;}
    }
    private static HiddenPixels hiddenPixels(Bitmap frame,Rect video,int radius){
        int w=frame.getWidth(),h=frame.getHeight();
        assertTrue("actual video bounds inside the native frame",new Rect(0,0,w,h).contains(video)&&!video.isEmpty());
        int[] pixels=new int[w*h];frame.getPixels(pixels,0,w,0,0,w,h);
        int red=0,black=0,bad=0;
        for(int y=0;y<h;y++)for(int x=0;x<w;x++){
            int dx=x-w/2,dy=y-h/2;
            if(radius>0&&(long)dx*dx+(long)dy*dy>(long)radius*radius)continue;
            int c=pixels[y*w+x],r=(c>>16)&255,g=(c>>8)&255,b=c&255;
            if(video.contains(x,y)){
                red++;
                if(r<235||g>12||b>12)bad++;
            }else{
                black++;
                if(r>12||g>12||b>12)bad++;
            }
        }
        return new HiddenPixels(red,black,bad);
    }

    private static Rect rawBounds(View v){
        int[] xy=new int[2];v.getLocationOnScreen(xy);
        return new Rect(xy[0],xy[1],xy[0]+v.getWidth(),xy[1]+v.getHeight());
    }
    private static boolean exactHiddenOwner(OfflineFeedActivity a,ShortVideoItem owner,IjkMediaPlayer player,
                                            Rect hidden,Rect video,Rect back){
        View cell=activeCell(a),bottom=cell==null?null:cell.findViewById(R.id.bottomInfo);
        View backView=a.findViewById(R.id.btnBack),action=cell==null?null:cell.findViewById(R.id.actionColumn);
        View playIcon=cell==null?null:cell.findViewById(R.id.playIcon),buffering=cell==null?null:cell.findViewById(R.id.buffering);
        View hint=a.findViewById(R.id.textPlayHint);
        Rect check=new Rect(),movie=new Rect();
        return sameMedia(a,owner,player)&&nativePlaying(a)&&!Boolean.TRUE.equals(field(fragment(a),"controlsVisible"))
                &&bottom!=null&&bottom.isAttachedToWindow()&&bottom.getVisibility()==View.INVISIBLE&&!bottom.isShown()
                &&bottom.getGlobalVisibleRect(check)&&check.equals(hidden)
                &&backView!=null&&backView.isAttachedToWindow()&&backView.getVisibility()==View.INVISIBLE&&!backView.isShown()
                &&!back.isEmpty()&&rawBounds(backView).equals(back)
                &&action!=null&&action.getVisibility()==View.GONE&&!action.isShown()
                &&playIcon!=null&&!playIcon.isShown()&&buffering!=null&&!buffering.isShown()
                &&hint!=null&&!hint.isShown()
                &&OfflineFeedDeviceEvidence.screenBounds(a.findViewById(R.id.videoTexture),movie)&&movie.equals(video);
    }

    /** Keep the original 6s natural-hide deadline, true same-owner checks before and
     * after each independent compositor capture, and no extra reveal input. A stale
     * red screen containing any visible text, progress, Back or playback controls
     * is NOT hidden proof; all safe video + letterbox pixels must match. */
    private static Bitmap captureHiddenControls(Instrumentation inst,Context ctx,OfflineFeedActivity a,
            ShortVideoItem owner,IjkMediaPlayer player,Rect hidden,Rect video,Rect back,long started,long deadline,int radius){
        Bitmap first=null,second=null,firstRejected=null;
        boolean rejectedWriteAttempted=false;
        long firstAt=-1,secondAt=-1;HiddenPixels proof=null;
        try{
            while(SystemClock.uptimeMillis()<deadline){
                OfflineFeedDeviceEvidence.main(()->assertTrue("hidden owner/geometry changed before compositor",
                        exactHiddenOwner(a,owner,player,hidden,video,back)));
                if(SystemClock.uptimeMillis()>=deadline)break;
                Bitmap frame=captureScreen(inst,a);
                long returned=SystemClock.uptimeMillis();
                boolean retained=false;
                try{
                    OfflineFeedDeviceEvidence.main(()->assertTrue("hidden owner/geometry changed after compositor",
                            exactHiddenOwner(a,owner,player,hidden,video,back)));
                    HiddenPixels count=frame==null?null:hiddenPixels(frame,video,radius);
                    boolean pixels=count!=null&&count.valid()&&colorVotes(frame,new Rect(video),false)>=16;
                    long observed=SystemClock.uptimeMillis();
                    boolean matched=pixels&&returned<=deadline&&observed<=deadline;
                    if(matched){
                        if(first==null){first=frame;firstAt=observed;retained=true;}
                        else if(observed-firstAt>=100){
                            assertTrue("independent exact native frame geometry",first.getWidth()==frame.getWidth()
                                    &&first.getHeight()==frame.getHeight());
                            second=frame;secondAt=observed;proof=count;retained=true;break;
                        }
                    }else{
                        if(first!=null){first.recycle();first=null;firstAt=-1;}
                        if(frame!=null&&firstRejected==null){firstRejected=frame;retained=true;}
                    }
                }finally{if(frame!=null&&!retained)frame.recycle();}
                if(SystemClock.uptimeMillis()+100>=deadline)break;
                SystemClock.sleep(100);
            }
            assertNotNull("two timely actual no-controls compositor frames required",second);
            assertNotNull(first);
            // Evidence writes only after sampling. Both files are required by the host
            // and independently decoded and checked against the exact video geometry.
            saveProof(ctx,first,"controls-hidden-overlap-first");
            saveProof(ctx,second,"controls-hidden-overlap");
            receipt(inst,"OFFLINE_HIDDEN_CONTROL_VISUAL frames=2 sameOwner=true fullRegion=true width="+second.getWidth()
                    +" height="+second.getHeight()+" radius="+radius+" video="+video.left+","+video.top+","+video.right+","+video.bottom
                    +" red="+proof.red+" black="+proof.black+" bad="+proof.bad
                    +" firstMs="+(firstAt-started)+" secondMs="+(secondAt-started)+" budget=6000");
            if(firstRejected!=null){rejectedWriteAttempted=true;saveProof(ctx,firstRejected,"controls-hidden-unmatched");}
            Bitmap result=second;second=null;return result;
        } catch(RuntimeException|Error failure){
            if(firstRejected!=null&&!rejectedWriteAttempted)try{
                saveProof(ctx,firstRejected,"controls-hidden-unmatched");
            }catch(RuntimeException|Error diagnostic){if(diagnostic!=failure)failure.addSuppressed(diagnostic);}
            throw failure;
        } finally{
            if(first!=null)first.recycle();
            if(second!=null)second.recycle();
            if(firstRejected!=null)firstRejected.recycle();
        }
    }

    private static void verifyHiddenControlHit(Instrumentation inst,Context ctx,OfflineFeedActivity a,SeekWitness seek) {
        assertNotNull("preceding real MP4 seek",seek);
        assertFalse("hidden fixture follows the real MP4 seek",seek.blue);
        assertTrue("real controls were shown at the preceding seek",seek.controlsShown);
        final ShortVideoItem[] owner={seek.item};final IjkMediaPlayer[] player={seek.player};
        OfflineFeedDeviceEvidence.main(()->assertTrue("same actual MP4 owner from before physical seek",
                owner[0]!=null&&player[0]!=null&&sameMedia(a,owner[0],player[0])&&foregroundFrameVisible(a,false)));
        long hideStarted=SystemClock.uptimeMillis(),hideDeadline=hideStarted+6000;
        boolean hiddenNaturally=await(inst,6000,()->{
            seek.observe(a);
            View cell=activeCell(a),info=cell==null?null:cell.findViewById(R.id.bottomInfo);
            return sameMedia(a,owner[0],player[0])&&nativePlaying(a)&&info!=null
                    &&info.getVisibility()==View.INVISIBLE&&!info.isShown()
                    &&!Boolean.TRUE.equals(field(fragment(a),"controlsVisible"));
        });
        assertEquals("all real visibility observations must keep a focused owner and consistent view","",seek.invalidObservation);
        assertTrue("same native controls did not naturally auto-hide after real seek",hiddenNaturally);
        long earlyShownElapsed=seek.earlyShownAt-seek.touchStarted;
        long naturalHideElapsed=seek.firstHiddenAt-seek.touchStarted;
        assertFalse("the original native item/player must not change during observation",seek.ownerLost);
        assertTrue("need real same-owner shown observation after seek before 3500ms",
                seek.earlyShownAt>=seek.touchStarted&&earlyShownElapsed<3500);
        assertTrue("first observed hide must follow full existing actual seek timer",
                seek.firstHiddenAt>=seek.touchStarted&&naturalHideElapsed>=3500&&earlyShownElapsed<naturalHideElapsed);
        OfflineFeedDeviceEvidence.requireOwnedWindow(inst,a);
        Rect hiddenGeometry=new Rect(),video=new Rect(),backGeometry=new Rect();
        final int[][] point={null};
        final int[] radius={0};
        OfflineFeedDeviceEvidence.main(()->{
            View cell=activeCell(a),bottom=cell==null?null:cell.findViewById(R.id.bottomInfo);
            assertTrue("same native media remains naturally auto-hidden",sameMedia(a,owner[0],player[0])&&nativePlaying(a)
                    &&!Boolean.TRUE.equals(field(fragment(a),"controlsVisible")));
            assertNotNull(bottom);
            assertEquals(View.INVISIBLE,bottom.getVisibility());assertFalse(bottom.isShown());
            // Reconstruct precisely the old production geometric check even while hidden,
            // retaining the RAW rectangle as well as screen-space clipping.
            assertTrue("hidden control must retain the old non-empty hit rectangle",bottom.getGlobalVisibleRect(hiddenGeometry));
            assertTrue(OfflineFeedDeviceEvidence.screenBounds(a.findViewById(R.id.videoTexture),video));
            Rect overlap=new Rect(hiddenGeometry);int[] offset=new int[2];
            bottom.getRootView().getLocationOnScreen(offset);overlap.offset(offset[0],offset[1]);
            assertTrue("hidden control's real geometry must overlap the actual video",overlap.intersect(hiddenGeometry)&&overlap.intersect(video));
            point[0]=safePoint(a,overlap);
            assertNotNull("actual old hidden hit region has no round-safe point",point[0]);
            assertTrue(hiddenGeometry.contains(point[0][0],point[0][1])&&video.contains(point[0][0],point[0][1]));
            View hint=a.findViewById(R.id.textPlayHint);assertTrue(hint==null||!hint.isShown());
            View back=a.findViewById(R.id.btnBack);assertNotNull(back);backGeometry.set(rawBounds(back));
            ScreenProfile.Profile profile=ScreenProfile.current(a);
            radius[0]=profile.roundUi?Math.max(1,profile.radius-2):0;
            assertTrue("actual hidden control owner and regions",exactHiddenOwner(a,owner[0],player[0],hiddenGeometry,video,backGeometry));
        });
        receipt(inst,"OFFLINE_HIDDEN_CONTROL_ARM seek=real nativeSame=true naturalHide=true elapsedMs="+naturalHideElapsed
                +" earlyShownMs="+earlyShownElapsed);
        receipt(inst,"OFFLINE_HIDDEN_HIT_GEOMETRY rawHidden="+hiddenGeometry+" actualVideo="+video+" point="+point[0][0]+","+point[0][1]);
        Bitmap hidden=captureHiddenControls(inst,ctx,a,owner[0],player[0],hiddenGeometry,video,backGeometry,hideStarted,hideDeadline,radius[0]);
        try {
            OfflineFeedDeviceEvidence.requireOwnedWindow(inst,a);
            OfflineFeedDeviceEvidence.main(()->{
                assertTrue("hidden overlap changed before physical reveal",
                        exactHiddenOwner(a,owner[0],player[0],hiddenGeometry,video,backGeometry)&&foregroundFrameVisible(a,false));
            });
            assertTrue("actual hidden frame must show the red MP4",colorVotes(hidden,new Rect(video),false)>=16);
            // EXACTLY ONE real touch at the old incorrectly blocked point. Do not retry.
            touch(inst,point[0][0],point[0][1]);
            assertTrue("a real tap on hidden old control geometry must reveal controls, without changing playback",
                    await(inst,2500,()->{
                        View cell=activeCell(a),info=cell==null?null:cell.findViewById(R.id.bottomInfo);
                        return sameMedia(a,owner[0],player[0])&&nativePlaying(a)
                                &&Boolean.TRUE.equals(field(fragment(a),"controlsVisible"))&&info!=null&&info.isShown();
                    }));
            OfflineFeedDeviceEvidence.requireOwnedWindow(inst,a);
            Rect button=activeBounds(inst,a,R.id.btnPlayPause);
            assertNotNull("visible playback control must have an actual safe touch point",safePoint(a,button));
            // A visible real control must still consume its own tap: actual paused native
            // player, same owner and controls retained after single-tap arbitration.
            tapActive(inst,a,R.id.btnPlayPause);
            assertTrue("visible pause control did not own its real tap",await(inst,3500,()->sameMedia(a,owner[0],player[0])&&pausedReady(a)));
            long[] position={-1};OfflineFeedDeviceEvidence.main(()->position[0]=nativePosition(a));
            assertTrue("visible pause did not retain a real native clock",position[0]>0);
            SystemClock.sleep(android.view.ViewConfiguration.getDoubleTapTimeout()+90L);
            OfflineFeedDeviceEvidence.main(()->assertTrue("visible pause tap toggled or replaced controls",
                    sameMedia(a,owner[0],player[0])&&pausedReady(a)&&Boolean.TRUE.equals(field(fragment(a),"controlsVisible"))
                            &&Math.abs(nativePosition(a)-position[0])<=250));
            Bitmap visible=captureScreen(inst,a);
            assertNotNull("actual visible pause compositor frame",visible);
            try {
                OfflineFeedDeviceEvidence.main(()->assertTrue("same paused control changed before visual evidence",
                        sameMedia(a,owner[0],player[0])&&pausedReady(a)));
                Rect area=activeBounds(inst,a,R.id.btnPlayPause);
                assertNotNull("actual paused control must retain safe touch area",safePoint(a,area));
                assertTrue("actual visible/hidden frame dimensions changed",visible.getWidth()==hidden.getWidth()&&visible.getHeight()==hidden.getHeight());
                assertTrue("actual paused control outside current frame",area.intersect(0,0,visible.getWidth(),visible.getHeight()));
                int changed=0;
                for(int y=area.top;y<area.bottom;y+=2)for(int x=area.left;x<area.right;x+=2){
                    int old=hidden.getPixel(x,y),now=visible.getPixel(x,y);
                    if(Math.max(Math.abs(((old>>16)&255)-((now>>16)&255)),
                            Math.max(Math.abs(((old>>8)&255)-((now>>8)&255)),Math.abs((old&255)-(now&255))))>=40)changed++;
                }
                assertTrue("actual visible control pixels did not differ from the hidden video frame",changed>=8);
                saveProof(ctx,visible,"controls-visible-paused");
            }finally{visible.recycle();}
            OfflineFeedDeviceEvidence.requireOwnedWindow(inst,a);
            tapActive(inst,a,R.id.btnPlayPause);
            SystemClock.sleep(android.view.ViewConfiguration.getDoubleTapTimeout()+90L);
            assertTrue("visible continue tap did not preserve controls and advance same real native clock",
                    await(inst,2500,()->sameMedia(a,owner[0],player[0])&&nativePlaying(a)&&nativePosition(a)>=position[0]+330
                            &&Boolean.TRUE.equals(field(fragment(a),"controlsVisible"))));
            receipt(inst,"OFFLINE_HIDDEN_CONTROL_TOUCH overlap=true realReveal=1 visiblePause=true visibleResume=true nativeSame=true clock=advanced");
        }finally{hidden.recycle();}
    }

    /** Observe the real media owner and control visibility together. A reveal may race
     * the production auto-hide timer; issue at most two ordinary video taps within the
     * original 3s window, only when that exact focused native owner is still hidden. */
    private static void showControls(Instrumentation inst,OfflineFeedActivity a) {
        final Object[] owner={null,null};
        OfflineFeedDeviceEvidence.main(()->{owner[0]=item(a);owner[1]=field(fragment(a),"player");});
        assertTrue("no real media owner for controls",owner[0]!=null&&owner[1]!=null);
        long deadline=SystemClock.uptimeMillis()+3000L,nextReveal=0;
        int reveals=0,lastWindow=-1;
        String state="unobserved";
        do{
            int window=PlayerMoreSortTouch.currentWindow(inst,a);
            final boolean[] seen={false,false};
            final int[][] point={null};
            final String[] detail={""};
            OfflineFeedDeviceEvidence.main(()->{
                View cell=activeCell(a),button=cell==null?null:cell.findViewById(R.id.btnPlayPause);
                boolean exact=item(a)==owner[0]&&field(fragment(a),"player")==owner[1]
                        &&a.hasWindowFocus()&&!a.isFinishing()&&!a.isDestroyed()&&cell!=null;
                boolean controls=Boolean.TRUE.equals(field(fragment(a),"controlsVisible"));
                Rect hit=new Rect();
                seen[0]=exact&&controls&&button!=null&&button.isEnabled()
                        &&OfflineFeedDeviceEvidence.screenBounds(button,hit)&&safePoint(a,hit)!=null;
                // A clipped or disabled but shown control is a layout/product problem,
                // not a reason to toggle the current controls arbitrarily.
                seen[1]=exact&&!controls&&button!=null&&!button.isShown();
                View texture=a.findViewById(R.id.videoTexture);Rect clip=new Rect();
                if(seen[1]&&OfflineFeedDeviceEvidence.screenBounds(texture,clip)){
                    int[] candidate=safePoint(a,clip);
                    if(candidate!=null){
                        // Do not click a visible loading/error hint or dismiss unknown UI.
                        View hint=a.findViewById(R.id.textPlayHint);Rect obstruction=new Rect();
                        if(hint==null||!OfflineFeedDeviceEvidence.screenBounds(hint,obstruction)
                                ||!obstruction.contains(candidate[0],candidate[1]))point[0]=candidate;
                    }
                }
                detail[0]="exactOwner="+exact+" controlsVisible="+controls+" buttonShown="+(button!=null&&button.isShown())
                        +" buttonSafe="+seen[0]+" video="+clip+" tap="+java.util.Arrays.toString(point[0]);
            });
            state=detail[0];lastWindow=window;
            if(window>=0&&PlayerMoreSortTouch.currentWindow(inst,a)==window){
                if(seen[0]){
                    receipt(inst,"OFFLINE_CONTROLS_READY window="+window+" realReveals="+reveals+" "+state);
                    return;
                }
                if(reveals<2&&seen[1]&&point[0]!=null&&SystemClock.uptimeMillis()>=nextReveal
                        &&SystemClock.uptimeMillis()<deadline){
                    boolean[] stillHidden={false};
                    OfflineFeedDeviceEvidence.main(()->{
                        View cell=activeCell(a),button=cell==null?null:cell.findViewById(R.id.btnPlayPause);
                        Rect now=new Rect(),obstruction=new Rect();
                        View hint=a.findViewById(R.id.textPlayHint);
                        stillHidden[0]=item(a)==owner[0]&&field(fragment(a),"player")==owner[1]
                                &&a.hasWindowFocus()&&button!=null&&!button.isShown()
                                &&!Boolean.TRUE.equals(field(fragment(a),"controlsVisible"))
                                &&OfflineFeedDeviceEvidence.screenBounds(a.findViewById(R.id.videoTexture),now)
                                &&now.contains(point[0][0],point[0][1])&&insideRound(a,point[0][0],point[0][1])
                                &&(hint==null||!OfflineFeedDeviceEvidence.screenBounds(hint,obstruction)
                                      ||!obstruction.contains(point[0][0],point[0][1]));
                    });
                    if(!stillHidden[0]||PlayerMoreSortTouch.currentWindow(inst,a)!=window)continue;
                    receipt(inst,"OFFLINE_CONTROLS_REVEAL window="+window+" gesture="+(reveals+1)+" "+state);
                    // Preserve native tap semantics (including double-tap arbitration) rather than
                    // setting production flags or calling an internal control method.
                    touch(inst,point[0][0],point[0][1]);reveals++;
                    nextReveal=SystemClock.uptimeMillis()+android.view.ViewConfiguration.getDoubleTapTimeout()+100L;
                }
            }
            SystemClock.sleep(70);
        }while(SystemClock.uptimeMillis()<deadline);
        fail("real playback controls are not reachable: window="+lastWindow+" realReveals="+reveals+" "+state);
    }

    private static boolean activeVisible(Instrumentation inst,OfflineFeedActivity a,int id) {
        return safePoint(a,activeBounds(inst,a,id))!=null;
    }

    private static Rect activeBounds(Instrumentation inst,OfflineFeedActivity a,int id) {
        Rect out=new Rect();
        OfflineFeedDeviceEvidence.main(() -> {
            View cell=activeCell(a),v=cell==null?null:cell.findViewById(id);
            OfflineFeedDeviceEvidence.screenBounds(v,out);
        });
        return out;
    }

    private static void tapActive(Instrumentation inst,OfflineFeedActivity a,int id) {
        Rect b=activeBounds(inst,a,id);
        assertTrue("active holder touch target unavailable",b.width()>=8 && b.height()>=8);
        int[] point=safePoint(a,b); assertNotNull("actual round-safe holder point",point);
        touch(inst,point[0],point[1]);
    }

    private static final class SeekWitness {
        final ShortVideoItem item;
        final IjkMediaPlayer player;
        final long touchStarted;
        final boolean blue,controlsShown,watchHide;
        volatile long earlyShownAt=-1,firstHiddenAt=-1;
        volatile boolean ownerLost;
        volatile String invalidObservation="";
        void invalid(String reason){if(invalidObservation.isEmpty())invalidObservation=reason;}
        SeekWitness(ShortVideoItem item,IjkMediaPlayer player,long touchStarted,boolean blue,
                    boolean controlsShown,boolean watchHide){
            this.item=item;this.player=player;this.touchStarted=touchStarted;this.blue=blue;
            this.controlsShown=controlsShown;this.watchHide=watchHide;
        }
        // Only sample while the existing real seek/visibility waits already inspect the UI;
        // no additional delay, gesture, timer manipulation or manufactured hidden state.
        void observe(OfflineFeedActivity a){
            if(!watchHide)return;
            if(OfflineFeedPlaybackDeviceTest.item(a)!=item||nativePlayer(a)!=player){
                ownerLost=true;invalid("native item/player changed");return;
            }
            // Decode may transiently stall, but we cannot silently lose visibility
            // evidence at a sampled point due to focus, a missing holder or split state.
            if(!a.hasWindowFocus()||a.isFinishing()||a.isDestroyed()){
                invalid("activity lost focus or retired");return;
            }
            View cell=activeCell(a),info=cell==null?null:cell.findViewById(R.id.bottomInfo);
            if(info==null||!info.isAttachedToWindow()){invalid("bottomInfo owner detached");return;}
            boolean visible=Boolean.TRUE.equals(field(fragment(a),"controlsVisible"));
            boolean shown=visible&&info.isShown()&&info.getVisibility()==View.VISIBLE;
            boolean hidden=!visible&&info.getVisibility()==View.INVISIBLE&&!info.isShown();
            if(!shown&&!hidden){invalid("visibility flag and actual control diverged");return;}
            long now=SystemClock.uptimeMillis();
            if(shown&&now-touchStarted<3500&&earlyShownAt<0)earlyShownAt=now;
            if(hidden&&firstHiddenAt<0)firstHiddenAt=now;
        }
    }
    private static SeekWitness seekActual(Instrumentation inst,OfflineFeedActivity a,boolean blue) {
        return seekActual(inst,a,blue,false);
    }
    private static SeekWitness seekActual(Instrumentation inst,OfflineFeedActivity a,boolean blue,boolean watchHide) {
        showControls(inst,a);
        final int[] point={0,0,0};
        final long[] before={-1};
        final ShortVideoItem[] same={null};
        final IjkMediaPlayer[] samePlayer={null};
        final boolean[] controlsShown={false};
        OfflineFeedDeviceEvidence.main(() -> {
            same[0]=item(a);
            samePlayer[0]=nativePlayer(a);
            before[0]=nativePosition(a);
            View cell=activeCell(a);
            SeekBar bar=cell==null?null:cell.findViewById(R.id.seekBar);
            assertNotNull(bar);
            controlsShown[0]=bar.isShown()&&Boolean.TRUE.equals(field(fragment(a),"controlsVisible"));
            assertTrue("seek needs a genuine sufficiently long fixture",bar.getMax()>=20);
            int desired=before[0]<7000 ? Math.min(bar.getMax()-5,14):3;
            int[] xy=new int[2];bar.getLocationOnScreen(xy);
            int width=bar.getWidth()-bar.getPaddingLeft()-bar.getPaddingRight();
            point[0]=xy[0]+bar.getPaddingLeft()+Math.round((float) width*desired/bar.getMax());
            point[1]=xy[1]+bar.getHeight()/2;
            point[2]=desired*1000;
            Rect actual=new Rect();
            assertTrue(OfflineFeedDeviceEvidence.screenBounds(bar,actual));
            assertTrue("seek gesture point outside actual track",actual.contains(point[0],point[1]));
            assertTrue("seek gesture point outside actual round safe area",insideRound(a,point[0],point[1]));
            assertTrue("seek target too close to the old native clock",Math.abs(point[2]-before[0])>=3500);
        });
        SeekWitness witness=new SeekWitness(same[0],samePlayer[0],SystemClock.uptimeMillis(),blue,controlsShown[0],watchHide);
        touch(inst,point[0],point[1]);
        // The old clock could not naturally move this far in the wrong direction or short window.
        java.util.concurrent.atomic.AtomicLong landed=new java.util.concurrent.atomic.AtomicLong(-1);
        assertTrue("actual IJK seek did not reach requested region",await(inst,4200,() -> {
            witness.observe(a);
            long value=nativePosition(a);
            if (item(a)!=same[0] || Math.abs(value-point[2])>1400) return false;
            if (point[2]>before[0] && value-before[0]<3500) return false;
            if (point[2]<before[0] && before[0]-value<2100) return false;
            landed.set(value);
            return true;
        }));
        assertTrue("native seek clock stuck or switched clip",await(inst,3500,() -> {
            witness.observe(a);
            return item(a)==same[0]&&nativePlaying(a)&&nativePosition(a)-landed.get()>=330&&nativePosition(a)<point[2]+5000;
        }));
        receipt(inst,"OFFLINE_SEEK format="+(blue?"TS":"MP4")+" before="+before[0]
                +" requested="+point[2]+" landed="+landed.get()+" clock=advanced");
        return witness;
    }

    private static void exercisePausedResume(Instrumentation inst,Context ctx,OfflineFeedActivity a,boolean diagnoseRoundLowZoom) throws Exception {
        showControls(inst,a);
        tapActive(inst,a,R.id.btnPlayPause);
        assertTrue("genuine pause touch did not pause native playback",await(inst,4000,() ->
                pausedReady(a)));
        java.util.concurrent.atomic.AtomicLong pausedPosition=new java.util.concurrent.atomic.AtomicLong();
        AtomicReference<LocalCacheDataSource> previousSource=new AtomicReference<>();
        OfflineFeedDeviceEvidence.main(() -> {
            pausedPosition.set(nativePosition(a));
            previousSource.set((LocalCacheDataSource) field(fragment(a),"activeLocalSource"));
            assertTrue("paused seek position must be positive",pausedPosition.get()>1000);
            assertNotNull(previousSource.get());
        });
        assertClockStationary(inst,a,pausedPosition.get(),700);
        LocalListActivity blocker=openBackgroundBlocker(inst,a,"paused");
        // Retain a failed retirement assertion if the returning window also
        // fails. The same cleanup still runs once and fails on its own errors.
        try (AutoCloseable cleanup=()->OfflineFeedDeviceEvidence.finishBlocker(inst, blocker, a, diagnoseRoundLowZoom)) {
            assertTrue("actively paused background clip did not retire",await(inst,6000,() ->
                    nativePlayer(a)==null && field(fragment(a),"activeLocalSource")==null
                    && !Boolean.TRUE.equals(field(fragment(a),"localForeground"))));
            drainRetirement();
            assertEquals("active retired source still open",-1,previousSource.get().readAt(0,new byte[1],0,1));
        }
        assertTrue("restored prepared player has wrong pause intent or position",await(inst,16000,() ->
                pausedReady(a) && Math.abs(nativePosition(a)-pausedPosition.get())<=1500));
        java.util.concurrent.atomic.AtomicLong restored=new java.util.concurrent.atomic.AtomicLong();
        OfflineFeedDeviceEvidence.main(() -> restored.set(nativePosition(a)));
        assertClockStationary(inst,a,restored.get(),1000);
        Bitmap pausedFrame=captureScreen(inst,a);
        assertNotNull("real paused restore screenshot",pausedFrame);
        try {
            OfflineFeedDeviceEvidence.main(() -> assertTrue("actual foreground paused UI has changed before capture",pausedReady(a)));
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
        OfflineFeedDeviceEvidence.main(() -> {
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
            // Legacy guests can have no mounted external storage: preserve original private PNG first.
            File proof=new File(ctx.getFilesDir(),"offline-feed-proof");
            assertTrue(proof.isDirectory() || proof.mkdirs());
            write(new File(proof,name+".png.b64"),android.util.Base64.encode(png,android.util.Base64.NO_WRAP));
            if(Build.VERSION.SDK_INT>21){
                File external=ctx.getExternalFilesDir(null);
                assertNotNull("standard screenshot directory unavailable",external);
                File shots=new File(external,"ui-shots");
                assertTrue(shots.isDirectory() || shots.mkdirs());
                write(new File(shots,"offline-feed-"+name+".png"),png);
            }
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
        return OfflineFeedDeviceEvidence.await(timeout,c::get);
    }
    private static Rect bounds(Instrumentation i, Activity a, int id) {
        Rect out = new Rect();
        OfflineFeedDeviceEvidence.main(() -> {
            View v=a.findViewById(id);
            OfflineFeedDeviceEvidence.screenBounds(v,out);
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
        OfflineFeedDeviceEvidence.requireOwnedWindow(i,a);
        AtomicReference<Rect> safe=new AtomicReference<>();
        OfflineFeedDeviceEvidence.main(()->safe.set(OfflineFeedDeviceEvidence.gestureArea(a,id)));
        Rect actual=safe.get();assertTrue("no physical same-app paging region",!actual.isEmpty());
        int x=actual.centerX(),lo=Math.max(actual.top+4,r.top+r.height()*12/100),hi=Math.min(actual.bottom-5,r.top+r.height()*88/100);
        while(lo<hi&&!insideRound(a,x,lo))lo++;
        while(hi>lo&&!insideRound(a,x,hi))hi--;
        assertTrue("real single-page gesture needs a physical >half-page span",(hi-lo)*100>=r.height()*65);
        int from=up?hi:lo,to=up?lo:hi;
        AtomicReference<String> before=new AtomicReference<>();
        OfflineFeedDeviceEvidence.main(()->{
            androidx.recyclerview.widget.RecyclerView rv=a.findViewById(id);
            assertEquals(actual,OfflineFeedDeviceEvidence.gestureArea(a,id));
            before.set("OFFLINE_SWIPE_START index="+field(fragment((OfflineFeedActivity)a),"currentIndex")
                    +" scroll="+rv.computeVerticalScrollOffset()+" up="+up+" actualTravel="+Math.abs(to-from)+" sameAppFocused=true");
        });
        receipt(i,before.get());
        long now=SystemClock.uptimeMillis();
        pointer(i,now,MotionEvent.ACTION_DOWN,x,from);
        for(int n=1;n<=10;n++) { SystemClock.sleep(40); pointer(i,now,MotionEvent.ACTION_MOVE,x,from+(to-from)*n/10); }
        pointer(i,now,MotionEvent.ACTION_UP,x,to);
        assertTrue("real feed drag did not settle",await(i,10000,()->a.<androidx.recyclerview.widget.RecyclerView>findViewById(id).getScrollState()==androidx.recyclerview.widget.RecyclerView.SCROLL_STATE_IDLE));
        AtomicReference<String> after=new AtomicReference<>();
        OfflineFeedDeviceEvidence.main(()->{
            androidx.recyclerview.widget.RecyclerView rv=a.findViewById(id);
            after.set("OFFLINE_SWIPE_SETTLED index="+field(fragment((OfflineFeedActivity)a),"currentIndex")+" scroll="+rv.computeVerticalScrollOffset());
        });
        receipt(i,after.get());
    }
    private static void pointer(Instrumentation i,long down,int action,int x,int y) {
        MotionEvent e=MotionEvent.obtain(down,SystemClock.uptimeMillis(),action,x,y,0);
        e.setSource(InputDevice.SOURCE_TOUCHSCREEN);
        try { i.sendPointerSync(e); } finally { e.recycle(); }
    }
    private static void writeFixtureCover(File folder) throws Exception {
        Bitmap cover=Bitmap.createBitmap(8,8,Bitmap.Config.ARGB_8888);
        cover.eraseColor(0xff228844);
        try (FileOutputStream out=new FileOutputStream(new File(folder,"cover.png"))) {
            assertTrue(cover.compress(Bitmap.CompressFormat.PNG,100,out));
        } finally { cover.recycle(); }
    }
    private static File folder(File root,String name) { File f=new File(root,name); assertTrue(f.mkdirs()); return f; }
    private static void write(File target,byte[] bytes) throws Exception {
        try(FileOutputStream out=new FileOutputStream(target)) { out.write(bytes); }
    }
}
