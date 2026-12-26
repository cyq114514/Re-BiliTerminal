package com.RobinNotBad.BiliClient.activity.music;

import android.app.Instrumentation;
import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;
import android.net.Uri;
import android.os.Build;
import android.os.Bundle;
import android.os.SystemClock;
import android.view.View;
import com.RobinNotBad.BiliClient.R;
import com.RobinNotBad.BiliClient.activity.GetIntentActivity;
import com.RobinNotBad.BiliClient.service.DashPlaybackProxy;
import com.RobinNotBad.BiliClient.util.NetWorkUtil;
import com.RobinNotBad.BiliClient.util.ScreenProfile;
import com.RobinNotBad.BiliClient.util.SharedPreferencesUtil;
import com.RobinNotBad.BiliClient.util.CrashReportUtil;
import java.io.File;
import java.io.FileInputStream;
import java.io.IOException;
import java.lang.reflect.Field;
import java.net.InetAddress;
import java.util.Locale;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;
import okhttp3.*;
import okhttp3.mockwebserver.*;
import okio.Buffer;
import tv.danmaku.ijk.media.player.IjkMediaPlayer;

/** Test APK only: genuine deep link, API parser, Activity UI, candidate recovery, loopback proxy and IJK. */
public final class MusicDeviceAcceptance {
    private static final String ISSUED="https://au-fixture.bilivideo.com/";
    static String originBase;
    static volatile FixturePage opened;
    static final AtomicInteger remaps=new AtomicInteger();
    public static final class FixturePage extends MusicPlayerActivity {
        volatile IjkMediaPlayer gainTarget;
        volatile int appliedPercent = -1;
        volatile boolean fixtureResumed;
        @Override protected void onResume(){super.onResume();fixtureResumed=true;}
        @Override protected void onPause(){fixtureResumed=false;super.onPause();}
        @Override protected void applyPlaybackGain(IjkMediaPlayer target, float gain) {
            super.applyPlaybackGain(target, gain); // real JNI setVolume, not a fake backend
            gainTarget = target;
            appliedPercent = Math.round(gain * 100f);
        }
        @Override protected void onCreate(Bundle b) {
            super.onCreate(b);
            opened=this;
            android.util.Log.i("AU-QA", "AU player started, finishing=" + isFinishing());
        }
        @Override protected DashPlaybackProxy openMediaProxy(String selected) throws IOException {
            if (!(ISSUED+"first").equals(selected) && !(ISSUED+"second").equals(selected))
                throw new AssertionError("unexpected resolved AU address");
            // MockWebServer.url() reverse-resolves the loopback host; never call it on the UI thread.
            // Only this destination is replaced, after production code has parsed it.
            try {
                DashPlaybackProxy proxy=super.openMediaProxy(originBase+selected.substring(ISSUED.length()));
                remaps.incrementAndGet();
                return proxy;
            } catch (IOException | RuntimeException e) {
                android.util.Log.e("AU-QA", "failed to create fixture proxy: "+e.getClass().getSimpleName());
                throw e;
            }
        }
    }
    private static Field field(Class<?> c,String n) throws Exception {
        Field f=c.getDeclaredField(n); f.setAccessible(true); return f;
    }
    private static void check(boolean ok,String message) { if(!ok) throw new AssertionError(message); }

    // Keep API28-only type references out of the Dalvik/Android 5 shared entry point.
    @androidx.annotation.RequiresApi(28)
    private static final class WarningProbe28 {
        static Object run(Instrumentation inst){return Api28MusicWarningProbe.run(inst);}
        static void verify(Instrumentation inst,Object receipt,FixturePage target,boolean prefsPreserved){
            ((Api28MusicWarningProbe.Receipt)receipt).verifySubject(inst,target,prefsPreserved);
        }
    }

    public static String run(Instrumentation inst,Bundle args) throws Exception {
        int api=Build.VERSION.SDK_INT;String shape=args.getString("musicFixture");
        check(api==Integer.parseInt(args.getString("expectedSdk")),"wrong API");
        final boolean round="round".equals(shape);
        final boolean animationFixture = "1".equals(args.getString("musicAnimations"));
        Context ctx=inst.getTargetContext();
        Buffer track=new Buffer();
        try(FileInputStream stream=new FileInputStream(new File(ctx.getFilesDir(),"au-qa.m4a"))) {
            track.readFrom(stream);
        }
        check(track.size()>0 && track.size()<4*1024*1024
                && track.size()==Long.parseLong(args.getString("fixtureBytes")),
                "invalid or truncated fixture, bytes="+track.size());
        Object probe=null;boolean probePrefsPreserved=true;
        if(api==28&&round){
            SharedPreferences probePrefs=ctx.getSharedPreferences("default",Context.MODE_PRIVATE);
            java.util.Map<String,?> probePrior=probePrefs.getAll();
            check(probePrefs.getBoolean("crash_report_notice_v2",false)&&!CrashReportUtil.isEnabled()
                    &&!probePrefs.getBoolean(SharedPreferencesUtil.USAGE_STATS_ENABLE,true)
                    &&SharedPreferencesUtil.getLong(SharedPreferencesUtil.mid,0L)==0
                    &&SharedPreferencesUtil.getString(SharedPreferencesUtil.cookies,"").isEmpty(),
                    "API28 probe requires pre-launch anonymous/offline fixture");
            check(opened==null||opened.isDestroyed(),"previous AU fixture still active");
            opened=null;
            // No product page, network mock, media or preference mutation is used by this probe.
            probe=WarningProbe28.run(inst);
            probePrefsPreserved=opened==null&&probePrior.equals(probePrefs.getAll());
            check(probe!=null&&probePrefsPreserved,"API28 probe affected original fixture state");
        }
        MockWebServer origin=new MockWebServer();opened=null;remaps.set(0);
        AtomicInteger first=new AtomicInteger(),second=new AtomicInteger(),leaks=new AtomicInteger();
        AtomicInteger songApi=new AtomicInteger(),streamApi=new AtomicInteger(),lyricApi=new AtomicInteger();
        origin.setDispatcher(new okhttp3.mockwebserver.Dispatcher(){
            @Override public MockResponse dispatch(RecordedRequest request){
                if (request.getHeader("Cookie")!=null || request.getHeader("Authorization")!=null) leaks.incrementAndGet();
                if ("/first".equals(request.getPath())) {
                    first.incrementAndGet();
                    android.util.Log.i("AU-QA", "primary requested -> 403");
                    return new MockResponse().setResponseCode(403);
                }
                if (!"/second".equals(request.getPath())) return new MockResponse().setResponseCode(404);
                second.incrementAndGet();
                android.util.Log.i("AU-QA", "backup requested; range=" + (request.getHeader("Range") != null));
                Buffer body=track.clone();long size=body.size(),start=0;
                String range=request.getHeader("Range");
                MockResponse r=new MockResponse().setHeader("Accept-Ranges","bytes");
                if(range!=null && range.matches("bytes=[0-9]+-[0-9]*")) {
                    start=Long.parseLong(range.substring(6,range.indexOf('-')));
                    if(start>=size) return new MockResponse().setResponseCode(416);
                    try {body.skip(start);} catch(java.io.EOFException e){throw new AssertionError(e);}
                    r.setResponseCode(206).setHeader("Content-Range","bytes "+start+"-"+(size-1)+"/"+size);
                }
                return r.setHeader("Content-Type","audio/mp4").setBody(body);
            }
        });
        origin.start(InetAddress.getByName("127.0.0.1"),0);
        originBase="http://127.0.0.1:"+origin.getPort()+"/";
        @SuppressWarnings("unchecked")
        AtomicReference<OkHttpClient> slot=(AtomicReference<OkHttpClient>)field(NetWorkUtil.class,"INSTANCE").get(null);
        OkHttpClient old=slot.getAndSet(new OkHttpClient.Builder().addInterceptor(chain->{
            String path=chain.request().url().encodedPath();
            if (path.endsWith("/web/song/info")) songApi.incrementAndGet();
            if (path.endsWith("/web/url")) streamApi.incrementAndGet();
            if (path.endsWith("/web/song/lyric")) lyricApi.incrementAndGet();
            String data=path.endsWith("/web/song/info")?"{\"id\":123456,\"title\":\"Fixture song\",\"duration\":8}":
                    path.endsWith("/web/url")?"{\"cdns\":[\""+ISSUED+"first\",\""+ISSUED+"second\"]}":
                    path.endsWith("/web/song/lyric")?(animationFixture?"\"[00:00.00]fixture line\\n[00:03.00]second line\\n[00:06.00]third line\\n[00:09.00]fourth line\"":"\"[00:00.00]fixture line\\n[00:10.00]second line\\n[00:20.00]third line\\n[00:30.00]fourth line\""):"null";
            return new Response.Builder().request(chain.request()).protocol(Protocol.HTTP_1_1).code(200)
                    .message("offline").body(ResponseBody.create(MediaType.parse("application/json"),"{\"code\":0,\"data\":"+data+"}")).build();
        }).build());
        SharedPreferences prefs=ctx.getSharedPreferences("default",Context.MODE_PRIVATE);
        java.util.Map<String,?> prior=prefs.getAll();
        try {
            final boolean animations = animationFixture;
            if (animations) check(prefs.edit()
                    .putBoolean(SharedPreferencesUtil.DISABLE_ANIMATION,false)
                    .putInt(SharedPreferencesUtil.UI_ANIM_SCALE,300).commit(), "enable app animation fixture");
            check(prefs.getBoolean("crash_report_notice_v2", false)
                    && !CrashReportUtil.isEnabled()
                    && !prefs.getBoolean(SharedPreferencesUtil.USAGE_STATS_ENABLE, true),
                    "expected pre-launch offline fixture opt-out, not a first-run permission dialog");
            check(prefs.edit().putFloat("player_volume_gain", 41f)
                    .putInt("ui_rotatory_sensitivity", 100).putBoolean("ui_rotatory_enable", true)
                    .putFloat("dpi", 1.8f)
                    .putBoolean(SharedPreferencesUtil.AUDIO_FAST_LOAD_ASKED,true)
                    .putBoolean(ScreenProfile.KEY_ROUND_ENABLED,round)
                    .putString(ScreenProfile.KEY_MODE,round?"round":"square").commit(),"save shape");
            // Preserve the legacy Activity native-gain/backup tests even after the public AU
            // link moves to the service. StandaloneQueueDeviceAcceptance tests that public route.
            ctx.startActivity(new Intent(ctx,MusicPlayerActivity.class)
                    .putExtra(MusicPlayerActivity.EXTRA_SID,123456L).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK));
            Field owned=field(MusicPlayerActivity.class,"player");
            Field candidate=field(MusicPlayerActivity.class,"candidateIndex");
            Field prepared=field(MusicPlayerActivity.class,"prepared");
            Field loading=field(MusicPlayerActivity.class,"loading");
            Field rounded=field(MusicPlayerActivity.class,"roundMode");
            String[] pageState={"no activity"};
            long clock=0;
            long until=SystemClock.elapsedRealtime()+24000;
            while (SystemClock.elapsedRealtime()<until && clock<300L) {
                long[] tick={0};
                inst.runOnMainSync(()->{
                    try {
                        if(opened==null)return;
                        IjkMediaPlayer mp=(IjkMediaPlayer)owned.get(opened);
                        boolean playing=mp!=null && mp.isPlaying();
                        if(playing)tick[0]=mp.getCurrentPosition();
                        pageState[0]="round="+rounded.getBoolean(opened)
                                +" loading="+loading.getBoolean(opened)+" ready="+prepared.getBoolean(opened)
                                +" candidate="+candidate.getInt(opened)+" native="+(mp!=null)
                                +" playing="+playing+" closing="+opened.isFinishing();
                    } catch(Exception e){throw new AssertionError(e);}
                });
                clock=tick[0]; if(clock<300L)SystemClock.sleep(80);
            }
            String observations=" api="+api+" shape="+shape+" page="+pageState[0]
                    +" song="+songApi.get()+" stream="+streamApi.get()+" lyric="+lyricApi.get()
                    +" remap="+remaps.get()+" first="+first.get()+" backup="+second.get()
                    +" leak="+leaks.get()+" clockMs="+clock;
            android.util.Log.i("AU-QA", observations);
            check(clock>=300,"real audio clock did not advance:"+observations);
            check(songApi.get()>0 && streamApi.get()>0 && lyricApi.get()>0,"did not exercise AU API");
            check(first.get()>0 && second.get()>0 && remaps.get()==2 && leaks.get()==0,"AU recovery/anonymous media headers");
            if(api==28&&round)WarningProbe28.verify(inst,probe,opened,probePrefsPreserved);
            inst.runOnMainSync(()->{
                FixturePage a=opened; check(a!=null && !a.isFinishing(),"music page not reached");
                if(round){
                    View lyrics=a.findViewById(R.id.tabLyric), more=a.findViewById(R.id.btnMore);
                    check(lyrics!=null && lyrics.performClick() && a.findViewById(R.id.pageLyric).isShown(),"round lyrics");
                    check(a.findViewById(R.id.tabPlay).performClick(),"go back to play");
                    check(more.performClick() && a.findViewById(R.id.pageMore).isShown(),"round more");
                    a.onBackPressed(); check(a.findViewById(R.id.pagePlay).isShown() && !a.isFinishing(),"more -> play");
                }else check(a.findViewById(R.id.btnPlay) instanceof android.widget.TextView,"square controls");
            });
            if (animations) {
                check(round, "animation fixture must use the round watch viewport");
                AudioGainDeviceChecks.runAnimated(inst,prefs,ctx);
                return "PASS AU-ANIMATION api="+api+" shape=round viewport=240x240 density=288 horizontal+vertical-lock=true transition=true fastSwipe=true staleTapRejected=true gain=41:42";
            }
            try {
                AudioGainDeviceChecks.run(inst, round, prefs, ctx);
            } catch (Exception | AssertionError e) {
                // Only the offline fixture window of a disposable debug emulator.
                android.graphics.Bitmap screenshot = inst.getUiAutomation().takeScreenshot();
                if (screenshot != null) {
                    try (java.io.FileOutputStream out = new java.io.FileOutputStream(
                            new File(ctx.getFilesDir(), "gain-failure-" + shape + ".png"))) {
                        screenshot.compress(android.graphics.Bitmap.CompressFormat.PNG, 100, out);
                    } finally { screenshot.recycle(); }
                }
                throw e;
            }
            check(first.get() >= 2 && second.get() >= 2 && leaks.get() == 0, "second song fallback/privacy");
            return String.format(Locale.ROOT,"PASS AU api=%d shape=%s first=403 fallback=true clockMs=%d credentials=0 gain=41:42 cache=true next=true",api,shape,clock);
        } finally {
            if(opened!=null)inst.runOnMainSync(()->opened.finish());
            inst.waitForIdleSync();slot.set(old);origin.shutdown();
            SharedPreferences.Editor e=prefs.edit();
            for(String key:new String[]{ScreenProfile.KEY_ROUND_ENABLED,ScreenProfile.KEY_MODE,
                    "player_volume_gain", "ui_rotatory_enable", "ui_rotatory_sensitivity", "dpi",
                    SharedPreferencesUtil.AUDIO_FAST_LOAD_ASKED,SharedPreferencesUtil.DISABLE_ANIMATION,SharedPreferencesUtil.UI_ANIM_SCALE}){
                Object v=prior.get(key);if(v instanceof Boolean)e.putBoolean(key,(Boolean)v);
                else if(v instanceof Integer)e.putInt(key,(Integer)v);
                else if(v instanceof Float)e.putFloat(key,(Float)v);
                else if(v instanceof String)e.putString(key,(String)v);else e.remove(key);
            } e.commit();
        }
    }
}
