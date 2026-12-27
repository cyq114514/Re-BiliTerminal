package com.RobinNotBad.BiliClient.service.dashqa;

import android.os.SystemClock;
import java.util.concurrent.atomic.AtomicInteger;
import tv.danmaku.ijk.media.player.IjkMediaPlayer;
import tv.danmaku.ijk.media.player.IMediaPlayer;

/** Test APK only. Count IJK notifications independently of the measured playback clock. */
final class SupplyObservation {
    private boolean measuring;
    private long since=-1,stalledMs;
    private int stops;
    private final StringBuilder samples=new StringBuilder();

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
            if(SystemClock.elapsedRealtime()>=deadline||error.get()!=0)throw new AssertionError("resume failed");
            SystemClock.sleep(100);
        }
        long start=SystemClock.elapsedRealtime(),next=start,initial=player.getCurrentPosition();
        int first=pixels.frames.get();
        if(initial>9500)throw new AssertionError("late midstream observation");
        synchronized(this){measuring=true;}
        for(;;){
            long now=SystemClock.elapsedRealtime(),pos=player.getCurrentPosition();
            pixels.check();
            if(now>=deadline||error.get()!=0)throw new AssertionError("supply failed at ms="+pos);
            if(now>=next){
                long video=player.getVideoCachedDuration(),audio=player.getAudioCachedDuration();
                synchronized(this){
                    if(samples.length()<16000)samples.append("\nQUEUE ").append(now).append(' ').append(pos)
                            .append(' ').append(video).append(' ').append(audio).append(' ').append(pixels.frames.get());
                }
                next=now+1000;
            }
            if(pos>=38000){
                int frames=pixels.frames.get()-first;
                if(frames<30||now-start<26000||pos>39500)throw new AssertionError("missing sustained video or clock");
                synchronized(this){
                    measuring=false;
                    return " supplyStart="+initial+" supplyEnd="+pos+" wallMs="+(now-start)+" surfaceFrames="+frames+
                            " bufferStarts="+stops+" bufferMs="+(stalledMs+(since<0?0:now-since))+
                            " openBuffer="+(since>=0)+" pauseResume=true"+samples;
                }
            }
            SystemClock.sleep(100);
        }
    }
}
