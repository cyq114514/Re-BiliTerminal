package com.RobinNotBad.BiliClient.service;

import android.app.Activity;
import android.app.Instrumentation;
import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;
import android.graphics.Rect;
import android.net.Uri;
import android.os.Build;
import android.os.Bundle;
import android.os.SystemClock;
import android.view.InputDevice;
import android.view.MotionEvent;
import android.view.View;
import android.widget.TextView;

import com.RobinNotBad.BiliClient.R;
import com.RobinNotBad.BiliClient.activity.GetIntentActivity;
import com.RobinNotBad.BiliClient.activity.player.AudioPlayerActivity;
import com.RobinNotBad.BiliClient.model.AudioQueue;
import com.RobinNotBad.BiliClient.model.VideoCard;
import com.RobinNotBad.BiliClient.ui.Api28DebugWarning;
import com.RobinNotBad.BiliClient.util.CrashReportUtil;
import com.RobinNotBad.BiliClient.util.NetWorkUtil;
import com.RobinNotBad.BiliClient.util.ScreenProfile;
import com.RobinNotBad.BiliClient.util.SharedPreferencesUtil;
import com.RobinNotBad.BiliClient.util.TerminalContext;
import java.io.File;
import java.io.FileInputStream;
import java.lang.reflect.Field;
import java.net.InetAddress;
import java.util.Collections;
import java.util.Map;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;
import okhttp3.*;
import okhttp3.mockwebserver.*;
import okio.Buffer;

/** Real public AU route -> foreground service -> existing CDN proxy/IJK. All upstream bytes are local fixtures. */
public final class StandaloneQueueDeviceAcceptance {
    private static final String ISSUED="https://au-fixture.bilivideo.com/";
    private static void check(boolean ok,String reason){if(!ok)throw new AssertionError(reason);}
    interface Condition { boolean get(); }
    private static void await(Condition condition,long ms,String reason){
        long end=SystemClock.elapsedRealtime()+ms;
        do {if(condition.get())return;SystemClock.sleep(60);}while(SystemClock.elapsedRealtime()<end);
        throw new AssertionError(reason);
    }
    private static void tap(Instrumentation inst, Activity activity, int id) throws Exception {
        View target=activity.findViewById(id);check(target!=null,"missing control");
        long end=SystemClock.elapsedRealtime()+5000;
        int[] point={-1,-1};
        do {
            inst.runOnMainSync(()->{
                if(!target.hasWindowFocus())return;
                Rect rect=new Rect();
                target.requestRectangleOnScreen(new Rect(0,0,target.getWidth(),target.getHeight()),true);
                if(target.getGlobalVisibleRect(rect) && rect.width()>=12 && rect.height()>=12){
                    point[0]=rect.centerX();point[1]=rect.centerY();
                }
            });
            if(point[0]>=0)break;
            Api28DebugWarning.acknowledge(inst);SystemClock.sleep(100);
        }while(SystemClock.elapsedRealtime()<end);
        check(point[0]>=0,"touch control not reachable id="+id);
        long down=SystemClock.uptimeMillis();
        for(int action:new int[]{MotionEvent.ACTION_DOWN,MotionEvent.ACTION_UP}){
            MotionEvent e=MotionEvent.obtain(down,SystemClock.uptimeMillis(),action,point[0],point[1],0);
            e.setSource(InputDevice.SOURCE_TOUCHSCREEN);
            try{inst.sendPointerSync(e);}finally{e.recycle();}
        }
        inst.waitForIdleSync();
    }
    private static Activity opened(Instrumentation inst, Instrumentation.ActivityMonitor monitor) {
        Activity page=monitor.waitForActivityWithTimeout(7000);
        check(page instanceof AudioPlayerActivity,"expected AudioPlayerActivity, not old AU Activity");
        inst.waitForIdleSync();return page;
    }
    // Real IJK object and clock rather than the two-second service notification snapshot.
    private static tv.danmaku.ijk.media.player.IjkMediaPlayer nativePlayer() {
        try {
            Field instance=AudioPlayerService.class.getDeclaredField("sInstance");instance.setAccessible(true);
            AudioPlayerService service=(AudioPlayerService)instance.get(null);
            if(service==null)return null;
            Field active=AudioPlayerService.class.getDeclaredField("currentPlayer");active.setAccessible(true);
            return (tv.danmaku.ijk.media.player.IjkMediaPlayer)active.get(service);
        } catch(Exception e){return null;}
    }
    private static int nativeClock() {
        tv.danmaku.ijk.media.player.IjkMediaPlayer p=nativePlayer();
        try{return p==null?-1:(int)p.getCurrentPosition();}catch(RuntimeException e){return -1;}
    }
    private static void viewport(Instrumentation inst,Activity page,boolean round) {
        inst.runOnMainSync(()->{
            android.util.DisplayMetrics metrics=new android.util.DisplayMetrics();
            page.getWindowManager().getDefaultDisplay().getRealMetrics(metrics);
            check(metrics.widthPixels==240&&metrics.heightPixels==240,"not native240 watch viewport");
            check(page.getResources().getDisplayMetrics().densityDpi==288,"actual UI density not 1.8x");
            check((page.findViewById(R.id.roundRoot)!=null)==round,"wrong actual AU layout shape");
        });
    }
    private static final class GainWitness {
        final tv.danmaku.ijk.media.player.IjkMediaPlayer player;
        final float gain;
        final boolean playing;
        GainWitness(tv.danmaku.ijk.media.player.IjkMediaPlayer p,float g) {
            player=p;gain=g;playing=p.isPlaying();
        }
    }
    private static void verifyGain(GainWitness w,float gain) {
        check(w!=null&&w.player==nativePlayer()&&!w.playing&&Math.abs(w.gain-gain)<0.0001f,
                "native setVolume was not observed on same instance before start at gain="+gain);
        check(nativeClock()>=300,"gain witness did not become the actual playing native instance");
        android.util.Log.i("AU-QA","QUEUE_NATIVE_GAIN beforeStart=true samePlayer=true percent="+Math.round(gain*100));
    }
    private static boolean owns(long sid){VideoCard item=AudioPlayerService.getCurrentItem();return item!=null && item.aid==sid;}

    /** Deliver the real service intent later, just as a busy ActivityManager may do.
     *  The production startSingleAudio call still synchronously performs its own queue
     *  replacement; neither the native service handler nor resolver is mocked. */
    private static final class HeldStart extends android.content.ContextWrapper {
        private Intent pending;
        HeldStart(Context base){super(base);}
        private android.content.ComponentName hold(Intent i){
            check(pending==null&&AudioPlayerService.ACTION_START.equals(i.getAction())
                    && i.getComponent()!=null
                    && AudioPlayerService.class.getName().equals(i.getComponent().getClassName()),"unexpected start command");
            pending=new Intent(i);return i.getComponent();
        }
        @Override public android.content.ComponentName startService(Intent i){return hold(i);}
        @Override public android.content.ComponentName startForegroundService(Intent i){return hold(i);}
        @Override public void startActivity(Intent i){
            getBaseContext().startActivity(new Intent(i).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK));
        }
        void deliver(){
            check(pending!=null,"missing held start command");
            if(Build.VERSION.SDK_INT>=26)getBaseContext().startForegroundService(pending);
            else getBaseContext().startService(pending);
            pending=null;
        }
    }
    private static final class ResolutionRace {
        final long oldAid,newAid;
        final String expected;
        final boolean success;
        final CountDownLatch requested=new CountDownLatch(1),release=new CountDownLatch(1),rejected=new CountDownLatch(1);
        volatile String actual;
        ResolutionRace(boolean success){
            this.success=success;oldAid=success?88001:88002;newAid=success?88011:88012;
            expected=success?"video-success":"video-failure";
        }
    }
    private static void verifyOldResolutionHandoff(Instrumentation inst,Context ctx,boolean success,
                                                    AtomicReference<ResolutionRace> current,
                                                    AtomicReference<GainWitness> gainWitness,
                                                    AtomicInteger streams) throws Exception {
        ResolutionRace test=new ResolutionRace(success);
        current.set(test);
        try{
            VideoCard old=new VideoCard();old.aid=test.oldAid;old.cid=test.oldAid+100;old.type="video";
            old.title="delayed previous video";
            VideoCard replacement=new VideoCard();replacement.aid=test.newAid;replacement.type="audio";
            replacement.title="new audio during delayed resolution";
            AudioPlayerService.startQueue(ctx,Collections.singletonList(old),-1,"","old resolver");
            check(test.requested.await(12,TimeUnit.SECONDS),"old regular resolver did not really request playurl");
            HeldStart held=new HeldStart(ctx);
            inst.runOnMainSync(()->AudioPlayerService.startSingleAudio(held,replacement));
            check(AudioQueue.get().isStandaloneAudio()&&owns(test.newAid)&&AudioQueue.get().size()==1
                    && held.pending!=null,"AU was not actually queued before delivery");
            VideoCard owner=AudioQueue.get().current();
            long generation=AudioQueue.get().generation();
            int before=streams.get();
            test.release.countDown();
            check(test.rejected.await(10,TimeUnit.SECONDS)&&test.expected.equals(test.actual),
                    "old real "+test.expected+" callback did not reach the uncancelled ownership rejection");
            check(AudioPlayerService.isRunning()&&AudioQueue.get().generation()==generation
                    && AudioQueue.get().current()==owner&&nativePlayer()==null&&streams.get()==before,
                    "obsolete resolver altered the new AU before ACTION_START delivery");
            inst.runOnMainSync(held::deliver);
            await(()->AudioPlayerService.isPlaying()&&owns(test.newAid)&&nativeClock()>=300,
                    16000,"new AU did not play after "+test.expected+" rejected");
            verifyGain(gainWitness.get(),0f);
            check(AudioQueue.get().current()==owner&&AudioQueue.get().generation()==generation
                    && streams.get()==before+1,"handoff restarted or replaced the AU");
            android.util.Log.i("AU-QA","QUEUE_STALE_RESOLUTION "+test.expected+
                    " uncancelled=true queueBeforeStart=true sameOwner=true nativeClock="+nativeClock());
        } finally {
            test.release.countDown();current.set(null);
            AudioPlayerService.stopService(ctx);
            await(()->!AudioPlayerService.isRunning(),5000,"old-resolution test service cleanup");
        }
    }

    public static String run(Instrumentation inst, Bundle args) throws Exception {
        Context ctx=inst.getTargetContext();int api=Build.VERSION.SDK_INT;
        String shape=args.getString("auQueueFixture");boolean round="round".equals(shape);
        check(api==Integer.parseInt(args.getString("expectedSdk")),"wrong Android API");
        Buffer media=new Buffer();File mediaFile=new File(ctx.getFilesDir(),"au-qa.m4a");
        try(FileInputStream in=new FileInputStream(mediaFile)){media.readFrom(in);}
        check(media.size()==Long.parseLong(args.getString("fixtureBytes")) && media.size()>0,"fixture bytes");
        MockWebServer origin=new MockWebServer();
        AtomicInteger first=new AtomicInteger(),backup=new AtomicInteger(),leaks=new AtomicInteger(),streams=new AtomicInteger(),songs=new AtomicInteger();
        origin.setDispatcher(new okhttp3.mockwebserver.Dispatcher(){
            @Override public MockResponse dispatch(RecordedRequest request){
                if(request.getHeader("Cookie")!=null || request.getHeader("Authorization")!=null)leaks.incrementAndGet();
                if("/first".equals(request.getPath())){first.incrementAndGet();return new MockResponse().setResponseCode(403);}
                if(!"/second".equals(request.getPath()))return new MockResponse().setResponseCode(404);
                backup.incrementAndGet();Buffer body=media.clone();long size=body.size();
                MockResponse response=new MockResponse().setHeader("Accept-Ranges","bytes");String range=request.getHeader("Range");
                if(range!=null && range.matches("bytes=[0-9]+-[0-9]*")){
                    long offset=Long.parseLong(range.substring(6,range.indexOf('-')));
                    if(offset>=size)return new MockResponse().setResponseCode(416);
                    try{body.skip(offset);}catch(java.io.EOFException e){throw new AssertionError(e);}
                    response.setResponseCode(206).setHeader("Content-Range","bytes "+offset+"-"+(size-1)+"/"+size);
                }
                return response.setHeader("Content-Type","audio/mp4").setBody(body);
            }
        });
        origin.start(InetAddress.getByName("127.0.0.1"),0);
        String local="http://127.0.0.1:"+origin.getPort()+"/";
        CountDownLatch oldPageStarted=new CountDownLatch(1),releaseOldPage=new CountDownLatch(1);
        CountDownLatch oldPartsStarted=new CountDownLatch(1),releaseOldParts=new CountDownLatch(1);
        AtomicReference<Thread> pagingThread=new AtomicReference<>(),partsThread=new AtomicReference<>();
        AtomicReference<ResolutionRace> resolverRace=new AtomicReference<>();
        Field slotField=NetWorkUtil.class.getDeclaredField("INSTANCE");slotField.setAccessible(true);
        @SuppressWarnings("unchecked") AtomicReference<OkHttpClient> slot=(AtomicReference<OkHttpClient>)slotField.get(null);
        OkHttpClient saved=slot.getAndSet(new OkHttpClient.Builder().addInterceptor(chain->{
            String path=chain.request().url().encodedPath(),data="null";
            ResolutionRace race=resolverRace.get();
            int apiCode=0;
            if(path.endsWith("/web-interface/nav")) {
                String image="https://fixture.invalid/00000000000000000000000000000000.png";
                data="{\"wbi_img\":{\"img_url\":\""+image+"\",\"sub_url\":\""+image+"\"}}";
            } else if(race!=null&&path.endsWith("/playurl")
                    && Long.toString(race.oldAid).equals(chain.request().url().queryParameter("avid"))) {
                race.requested.countDown();
                try{if(!race.release.await(12,TimeUnit.SECONDS))throw new java.io.IOException("held resolution timeout");}
                catch(InterruptedException e){Thread.currentThread().interrupt();throw new java.io.IOException(e);}
                if(race.success){
                    // One validated HTTPS candidate; the stale success must never reach native playback.
                    data="{\"timelength\":12000,\"quality\":16,\"dash\":{\"duration\":12,\"video\":[],\"audio\":[{\"id\":30280,\"baseUrl\":\""+ISSUED+"old-video\",\"mimeType\":\"audio/mp4\",\"bandwidth\":32000}]}}";
                }else apiCode=-404;
            } else if(path.endsWith("/pagelist")&&"99".equals(chain.request().url().queryParameter("aid"))){
                partsThread.set(Thread.currentThread());oldPartsStarted.countDown();
                try{if(!releaseOldParts.await(12,TimeUnit.SECONDS))throw new java.io.IOException("held multipart timeout");}
                catch(InterruptedException e){Thread.currentThread().interrupt();throw new java.io.IOException(e);}
                data="[{\"cid\":991,\"page\":1,\"part\":\"P1\"},{\"cid\":992,\"page\":2,\"part\":\"stale P2\"}]";
            } else if(path.endsWith("/fav/resource/list")){
                pagingThread.set(Thread.currentThread());oldPageStarted.countDown();
                try{if(!releaseOldPage.await(12,TimeUnit.SECONDS))throw new java.io.IOException("delayed page timeout");}
                catch(InterruptedException e){Thread.currentThread().interrupt();throw new java.io.IOException(e);}
                data="{\"has_more\":false,\"medias\":[{\"id\":77777,\"type\":12,\"title\":\"stale folder row\",\"attr\":0}]}";
            }else if(path.endsWith("/web/url")){streams.incrementAndGet();data="{\"cdns\":[\""+ISSUED+"first\",\""+ISSUED+"second\"]}";}
            else if(path.endsWith("/web/song/info")){songs.incrementAndGet();data="{\"id\":123456,\"title\":\"Fixture AU\",\"duration\":12}";}
            else if(path.endsWith("/web/song/lyric"))data="\"[00:00.00]fixture words\"";
            return new Response.Builder().request(chain.request()).protocol(Protocol.HTTP_1_1).code(200).message("local fixture")
                    .body(ResponseBody.create(MediaType.parse("application/json"),"{\"code\":"+apiCode+",\"data\":"+data+"}")).build();
        }).build());
        SharedPreferences prefs=ctx.getSharedPreferences("default",Context.MODE_PRIVATE);
        String[] keys={ScreenProfile.KEY_ROUND_ENABLED,ScreenProfile.KEY_MODE,"dpi","player_volume_gain",AudioQueue.KEY_SINGLE_AUDIO_PLAY_MODE,AudioQueue.KEY_AUDIO_PLAY_MODE,SharedPreferencesUtil.AUDIO_FAST_LOAD_ASKED};
        Map<String,?> previous=prefs.getAll();
        Activity page=null,cardPage=null;
        AtomicReference<GainWitness> gainWitness=new AtomicReference<>();
        AtomicInteger gainCalls=new AtomicInteger();
        android.media.AudioManager audio=(android.media.AudioManager)ctx.getSystemService(Context.AUDIO_SERVICE);
        int originalSystemVolume=audio.getStreamVolume(android.media.AudioManager.STREAM_MUSIC);
        Instrumentation.ActivityMonitor monitor=inst.addMonitor(AudioPlayerActivity.class.getName(),null,false);
        try {
            check(prefs.getBoolean("crash_report_notice_v2",false) && !CrashReportUtil.isEnabled()
                    && !prefs.getBoolean(SharedPreferencesUtil.USAGE_STATS_ENABLE,true),"privacy fence preferences missing");
            check(prefs.edit().putBoolean(ScreenProfile.KEY_ROUND_ENABLED,round).putString(ScreenProfile.KEY_MODE,shape)
                    .putFloat("dpi",1.8f).putFloat("player_volume_gain",0f)
                    .putInt(AudioQueue.KEY_SINGLE_AUDIO_PLAY_MODE,0).putInt(AudioQueue.KEY_AUDIO_PLAY_MODE,1)
                    .putBoolean(SharedPreferencesUtil.AUDIO_FAST_LOAD_ASKED,true).commit(),"seed dedicated fixture preferences");
            AudioPlayerService.setAuFixtureProxy(new AudioPlayerService.AuProxyFactory(){
                @Override public DashPlaybackProxy open(String url) throws java.io.IOException {
                    if(!url.equals(ISSUED+"first")&&!url.equals(ISSUED+"second"))throw new AssertionError("unexpected issued AU URL");
                    return DashPlaybackProxy.singleFileStartupRetry(local+url.substring(ISSUED.length()));
                }
                @Override public void gainAppliedBeforeStart(tv.danmaku.ijk.media.player.IjkMediaPlayer actual,float gain) {
                    check(actual==nativePlayer(),"gain callback for obsolete IJK");
                    gainWitness.set(new GainWitness(actual,gain));
                    gainCalls.incrementAndGet();
                }
                @Override public void staleTrackIgnored(String stage,long fixtureAid){
                    ResolutionRace r=resolverRace.get();
                    if(r!=null&&r.oldAid==fixtureAid){r.actual=stage;r.rejected.countDown();}
                }
            });
            verifyOldResolutionHandoff(inst,ctx,true,resolverRace,gainWitness,streams);
            verifyOldResolutionHandoff(inst,ctx,false,resolverRace,gainWitness,streams);
            // Reset only the fixture observations: subsequent real public entry checks must
            // independently prove fallback/gain rather than inherit the two race witnesses.
            gainCalls.set(0);gainWitness.set(null);streams.set(0);songs.set(0);first.set(0);backup.set(0);
            VideoCard previousTrack=new VideoCard();previousTrack.aid=99;previousTrack.cid=991;
            previousTrack.title="previous folder";previousTrack.localPath=mediaFile.getAbsolutePath();
            AudioPlayerService.startQueue(ctx,Collections.singletonList(previousTrack),997,"mtime","old folder");
            check(oldPageStarted.await(12,TimeUnit.SECONDS),"folder page never requested");
            check(oldPartsStarted.await(12,TimeUnit.SECONDS),"folder multipart was not actually requested");
            ctx.startActivity(new Intent(Intent.ACTION_VIEW, Uri.parse("bilibili://music/detail/123456"))
                    .setClass(ctx,GetIntentActivity.class).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK));
            page=opened(inst,monitor);viewport(inst,page,round);
            await(()->owns(123456)&&AudioQueue.get().isStandaloneAudio(),7000,"AU deep link did not replace folder");
            releaseOldPage.countDown();releaseOldParts.countDown();
            pagingThread.get().join(5000);partsThread.get().join(5000);
            check(!pagingThread.get().isAlive()&&!partsThread.get().isAlive(),"old pagination/multipart worker did not finish");
            await(()->owns(123456)&&AudioPlayerService.isPlaying()&&nativeClock()>=300,20000,"real AU clock did not advance");
            GainWitness firstGain=gainWitness.get();verifyGain(firstGain,0f);
            check(gainCalls.get()==1,"unexpected native starts for initial AU");
            check(AudioQueue.get().size()==1&&!AudioQueue.get().hasMore()&&!AudioQueue.get().isLoadingMore(),"stale folder page contaminated single queue");
            check(AudioQueue.get().getPlayMode()==0&&"播放一次".equals(AudioQueue.get().currentPlayModeName()),"folder repeat leaked into standalone AU");
            check(first.get()>0&&backup.get()>0&&leaks.get()==0,"CDN first->backup/privacy not verified");
            await(()->songs.get()>0&&"Fixture AU".equals(AudioPlayerService.getCurrentItem().title),5000,"real title was not filled");
            VideoCard same=AudioPlayerService.getCurrentItem();int streamCount=streams.get();
            tap(inst,page,R.id.btnPlay);await(()->!AudioPlayerService.isPlaying(),3500,"pause ignored");
            int pause=nativeClock();SystemClock.sleep(500);
            check(pause>=0&&Math.abs(nativeClock()-pause)<=150&&AudioPlayerService.getCurrentItem()==same,"pause advanced or changed track");
            tap(inst,page,R.id.btnPlay);await(()->AudioPlayerService.isPlaying()&&nativeClock()>pause+150,5000,"resume same item failed");
            Activity firstPage=page;inst.runOnMainSync(firstPage::finish);page=null;
            int background=nativeClock();
            await(()->AudioPlayerService.isPlaying()&&nativeClock()>background+200,4000,"background AU stopped or lost clock");
            check(AudioPlayerService.getCurrentItem()==same&&streams.get()==streamCount,"background restarted/refetched");
            // Reopen existing queue without starting service again. Then take the original card overload.
            page=inst.startActivitySync(new Intent(ctx,AudioPlayerActivity.class).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK));
            inst.waitForIdleSync();
            inst.removeMonitor(monitor); monitor=inst.addMonitor(AudioPlayerActivity.class.getName(),null,false);
            check(prefs.edit().putFloat("player_volume_gain",1f).commit(),"seed next native instance 1% gain");
            VideoCard card=new VideoCard();card.aid=654321;card.type="audio";card.title="Existing card title";
            int oldInfo=songs.get();Activity entry=page;
            inst.runOnMainSync(()->TerminalContext.getInstance().enterAudioPage(entry,card));
            cardPage=opened(inst,monitor);viewport(inst,cardPage,round);
            await(()->owns(654321)&&AudioPlayerService.isPlaying()&&nativeClock()>=300,20000,"card AU did not play");
            GainWitness secondGain=gainWitness.get();verifyGain(secondGain,.01f);
            check(secondGain.player!=firstGain.player&&gainCalls.get()==2,"new AU did not apply gain to a distinct IJK");
            check(audio.getStreamVolume(android.media.AudioManager.STREAM_MUSIC)==originalSystemVolume,"software gain modified system volume");
            check(songs.get()==oldInfo&&"Existing card title".equals(AudioPlayerService.getCurrentItem().title),"card metadata not reused");
            check(streams.get()==streamCount+1&&AudioQueue.get().size()==1,"unexpected source resolution/queue length");
            int finalStreams=streams.get();
            // A real play-mode button enables explicit repeat only for this standalone AU.
            VideoCard cardOwner=AudioQueue.get().current();
            tap(inst,cardPage,R.id.btnPlayMode);
            await(()->AudioQueue.get().getPlayMode()==AudioQueue.MODE_SINGLE_LOOP
                    &&prefs.getInt(AudioQueue.KEY_SINGLE_AUDIO_PLAY_MODE,-1)==1,3000,"repeat button not applied");
            check(prefs.getInt(AudioQueue.KEY_AUDIO_PLAY_MODE,-1)==1,"standalone mode modified folder preference");
            int duration=(int)secondGain.player.getDuration();
            check(duration>4000,"real fixture too short to observe crossing completion");
            await(()->nativeClock()>=duration-900&&nativePlayer()==secondGain.player,18000,"repeat track never approached end");
            await(()->nativePlayer()==secondGain.player&&AudioPlayerService.isPlaying()&&nativeClock()>=150&&nativeClock()<2500,
                    6500,"explicit repeat did not restart the same IJK clock");
            check(AudioQueue.get().current()==cardOwner&&streams.get()==finalStreams&&gainCalls.get()==2,"repeat rebuilt native source");
            tap(inst,cardPage,R.id.btnPlayMode);
            await(()->AudioQueue.get().getPlayMode()==0&&prefs.getInt(AudioQueue.KEY_SINGLE_AUDIO_PLAY_MODE,-1)==0,
                    3000,"play-once button not applied");
            check(prefs.getInt(AudioQueue.KEY_AUDIO_PLAY_MODE,-1)==1,"returning to once modified folder preference");
            // Play-through naturally completes: default single never starts a second HTTP resolution.
            await(()->!AudioPlayerService.isRunning(),22000,"single AU did not stop at completion");
            check(streams.get()==finalStreams&&AudioQueue.get().size()==0&&leaks.get()==0,"implicit loop or incomplete release");
            // Cold public card entry: actual player Activity must remain open before
            // the queued service starts, then display the real new native playback.
            Activity oldPage=page,oldCard=cardPage;
            inst.runOnMainSync(()->{oldPage.finish();oldCard.finish();});page=null;cardPage=null;
            inst.removeMonitor(monitor);monitor=inst.addMonitor(AudioPlayerActivity.class.getName(),null,false);
            HeldStart cold=new HeldStart(ctx);
            VideoCard coldCard=new VideoCard();coldCard.aid=987654;coldCard.type="audio";coldCard.title="Cold fixture AU";
            inst.runOnMainSync(()->TerminalContext.getInstance().enterAudioPage(cold,coldCard));
            cardPage=opened(inst,monitor);viewport(inst,cardPage,round);
            Activity coldPage=cardPage;
            inst.runOnMainSync(()->check(!coldPage.isFinishing()&&!coldPage.isDestroyed()
                    && !AudioPlayerService.isRunning()&&owns(coldCard.aid)&&cold.pending!=null,"cold UI finished before service start"));
            inst.runOnMainSync(cold::deliver);
            await(()->AudioPlayerService.isPlaying()&&owns(coldCard.aid)&&nativeClock()>=300,16000,"cold entry did not start real audio");
            verifyGain(gainWitness.get(),.01f);
            check(gainCalls.get()==3&&streams.get()==finalStreams+1&&AudioQueue.get().getPlayMode()==0,
                    "cold start repeated or lost gain/once mode");
            inst.runOnMainSync(()->check(!coldPage.isFinishing()&&!coldPage.isDestroyed(),"cold page did not survive actual playback"));
            return "PASS AU-QUEUE api="+api+" shape="+shape+" deepLink=true card=true stalePageRejected=true pauseResume=true background=true completion=true credentials=0 gainBeforeStart=0:1 nativeSame=true oldSuccessRejected=true oldFailureRejected=true stalePartsRejected=true explicitRepeat=true independentModes=true coldStart=true";
        } finally {
            releaseOldPage.countDown();releaseOldParts.countDown();
            if(page!=null){Activity a=page;inst.runOnMainSync(a::finish);}if(cardPage!=null){Activity a=cardPage;inst.runOnMainSync(a::finish);}
            AudioPlayerService.stopService(ctx);
            await(()->!AudioPlayerService.isRunning(),5000,"service cleanup did not finish");
            inst.removeMonitor(monitor);AudioPlayerService.setAuFixtureProxy(null);slot.set(saved);origin.shutdown();
            SharedPreferences.Editor editor=prefs.edit();for(String key:keys){Object v=previous.get(key);if(v instanceof Boolean)editor.putBoolean(key,(Boolean)v);else if(v instanceof String)editor.putString(key,(String)v);else if(v instanceof Float)editor.putFloat(key,(Float)v);else if(v instanceof Integer)editor.putInt(key,(Integer)v);else editor.remove(key);}editor.commit();
        }
    }
}
