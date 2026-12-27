package com.RobinNotBad.BiliClient.service.dashqa;

import android.os.SystemClock;
import java.io.IOException;
import okhttp3.Interceptor;
import okhttp3.Request;
import okhttp3.Response;
import java.util.concurrent.atomic.AtomicInteger;
import tv.danmaku.ijk.media.player.IjkMediaPlayer;
import tv.danmaku.ijk.media.player.IMediaPlayer;

/** Test APK only. Count IJK notifications independently of the measured playback clock. */
final class SupplyObservation {
    private boolean measuring;
    private long since=-1,stalledMs;
    private int stops;
    private final StringBuilder samples=new StringBuilder();

    private long position;
    private int issued;

    // The tag is test-only. A new video response can carry at most one
    // interruption and only after playback has entered the observation.
    Response intercept(Interceptor.Chain chain)throws IOException {
        Request request=chain.request();
        if(request.url().encodedPath().equals("/supply/video.mp4")){
            synchronized(this){
                if(measuring && issued<2 && position>=(issued==0?11000:19000)){
                    issued++;
                    request=request.newBuilder().header("X-Fixture-Gap",Integer.toString(issued)).build();
                    samples.append("\nGAP_REQUEST ").append(issued).append(' ')
                            .append(SystemClock.elapsedRealtime()).append(' ').append(position);
                }
            }
        }
        return chain.proceed(request);
    }

    synchronized void info(int what){
        if(!measuring)return;
        long now=SystemClock.elapsedRealtime();
        if(what==IMediaPlayer.MEDIA_INFO_BUFFERING_START && since<0){
            since=now;stops++;
        }else if(what==IMediaPlayer.MEDIA_INFO_BUFFERING_END && since>=0){
            stalledMs+=now-since;since=-1;
        }else return;
        if(samples.length()<16000)samples.append("\nBUFFER ").append(now).append(' ').append(what);
    }

    String run(IjkMediaPlayer player,PixelProbe pixels,AtomicInteger error){
        player.pause();
        SystemClock.sleep(300);
        long paused=player.getCurrentPosition();
        SystemClock.sleep(500);
        if(player.isPlaying()||Math.abs(player.getCurrentPosition()-paused)>150)throw new AssertionError("pause drift");
        player.start();
        long deadline=SystemClock.elapsedRealtime()+150000;
        while(player.getCurrentPosition()<Math.max(8000,paused+500)){
            if(SystemClock.elapsedRealtime()>=deadline||error.get()!=0)throw new AssertionError("resume failed pos="+player.getCurrentPosition()+" paused="+paused+" frames="+pixels.frames.get()+" v="+player.getVideoCachedDuration()+" a="+player.getAudioCachedDuration()+" err="+error.get());
            SystemClock.sleep(100);
        }
        long start=SystemClock.elapsedRealtime(),next=start,initial=player.getCurrentPosition();
        int first=pixels.frames.get();
        if(initial>9500)throw new AssertionError("late midstream observation");
        int markers=0,audioPeriods=0;
        pixels.sustained=true;
        synchronized(this){measuring=true;}
        for(;;){
            long now=SystemClock.elapsedRealtime(),pos=player.getCurrentPosition();
            pixels.check();
            if(now>=deadline||error.get()!=0)throw new AssertionError("supply failed at ms="+pos);
            synchronized(this){position=pos;}
            int marker=pixels.marker;
            if(pos>=14000&&pos<18000&&marker==1)markers|=1;
            if(pos>=22000&&pos<26000&&marker==2)markers|=2;
            if(pos>=31000&&pos<35000&&marker==3)markers|=4;
            if(now>=next){
                long video=player.getVideoCachedDuration(),audio=player.getAudioCachedDuration();
                if(audio>0)audioPeriods|=pos<23000?1:2;
                synchronized(this){
                    if(samples.length()<16000)samples.append("\nQUEUE ").append(now).append(' ').append(pos)
                            .append(' ').append(video).append(' ').append(audio).append(' ').append(pixels.frames.get());
                }
                next=now+1000;
            }
            if(pos>=38000){
                pixels.sustained=false;
                int frames=pixels.frames.get()-first;
                if(markers!=7||audioPeriods!=3||issued!=2)
                    throw new AssertionError("sustained markers="+markers+" audioPeriods="+audioPeriods+" gaps="+issued);
                if(frames<30||now-start<26000||pos>39500)throw new AssertionError("missing sustained video or clock");
                synchronized(this){
                    measuring=false;
                    return " markers=7 audioPeriods=3 measureStartMs="+start+" measureEndMs="+now+" supplyStart="+initial+" supplyEnd="+pos+" wallMs="+(now-start)+" surfaceFrames="+frames+
                            " bufferStarts="+stops+" bufferMs="+(stalledMs+(since<0?0:now-since))+
                            " openBuffer="+(since>=0)+" pauseResume=true"+samples;
                }
            }
            SystemClock.sleep(100);
        }
    }
}
