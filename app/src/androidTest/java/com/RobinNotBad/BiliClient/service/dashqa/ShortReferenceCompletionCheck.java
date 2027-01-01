package com.RobinNotBad.BiliClient.service.dashqa;

import android.app.Instrumentation;
import android.os.SystemClock;
import java.io.Closeable;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicIntegerArray;
import java.util.concurrent.atomic.AtomicLong;
import tv.danmaku.ijk.media.player.IjkMediaPlayer;

/** Real bundled IJK on an offline guest; no injected completion/seek callbacks. */
final class ShortReferenceCompletionCheck {
    static final long START=110000L, END_SEEK=397000L;
    private static void require(boolean ok,String message) {
        if(!ok)throw new AssertionError(message);
    }
    private static void healthy(AtomicInteger error,AtomicInteger completions,AtomicLong position) {
        require(error.get()==0,"shortReferenceNativeError:"+error.get());
        require(completions.get()==0,"prematureNativeCompletion:"+position.get());
    }
    static String run(Instrumentation inst,String lane,int api,Closeable proxy,IjkMediaPlayer p,
                      PixelProbe px,AtomicBoolean manifest,AtomicBoolean audio,AtomicInteger nativeError,
                      AtomicIntegerArray origins,AtomicIntegerArray hits,AtomicInteger fallbacks,
                      AtomicInteger retires,boolean parallel)throws Exception {
        require(manifest.get(),"shortReferenceManifest84x81Required");
        final long duration=p.getDuration();
        require(duration>=403000 && duration<=406000,"wrongShortReferenceDuration:"+duration);
        AtomicInteger completions=new AtomicInteger(),seeks=new AtomicInteger();
        AtomicLong completedPosition=new AtomicLong(-1);
        CountDownLatch end=new CountDownLatch(1), firstSeek=new CountDownLatch(1), nextSeek=new CountDownLatch(1);
        p.setOnCompletionListener(m->{
            completedPosition.compareAndSet(-1,m.getCurrentPosition());
            completions.incrementAndGet();end.countDown();
        });
        p.setOnSeekCompleteListener(m->{
            int n=seeks.incrementAndGet();
            if(n==1)firstSeek.countDown();
            else if(n==2)nextSeek.countDown();
        });
        // As PlayerActivity history-start: plan the known target without retiring
        // optional prefetch, then perform the real first native seek.
        proxy.getClass().getMethod("startupSeekTarget",long.class).invoke(proxy,START);
        inst.runOnMainSync(()->{p.seekTo(START);p.start();});
        final long firstDeadline=SystemClock.elapsedRealtime()+15000;
        long startup=-1;
        do {
            healthy(nativeError,completions,completedPosition);
            px.check();
            long pos=p.getCurrentPosition();
            if(firstSeek.getCount()==0 && px.red.getCount()==0 && pos>=109000 && pos<=113000) {
                startup=pos;break;
            }
            SystemClock.sleep(40);
        } while(SystemClock.elapsedRealtime()<firstDeadline);
        require(startup>=109000 && seeks.get()==1,"startupSeekOrRedFrameMissing");
        int before=px.frames.get();
        px.sustained=true;
        px.afterSeek=true;
        // Natural playback must deliver the post-boundary green frame, with a
        // running audio clock. Do not seek across v24 or restart at a later part.
        final long throughDeadline=SystemClock.elapsedRealtime()+25000;
        long crossed=-1;
        do {
            healthy(nativeError,completions,completedPosition);
            px.check();
            long pos=p.getCurrentPosition();
            if(px.green.getCount()==0 && px.marker==3 && audio.get() && pos>=122000 && pos<130000
                    && px.frames.get()>before) {
                crossed=pos;break;
            }
            SystemClock.sleep(50);
        }while(SystemClock.elapsedRealtime()<throughDeadline);
        int boundaryFrames=px.frames.get()-before;
        require(crossed>=122000 && crossed<130000 && seeks.get()==1 && boundaryFrames>0,
                "shortReferenceDidNotNaturallyCross");
        boolean bothPrefetched=origins.get(0)>0 && origins.get(1)>0 && hits.get(0)>0 && hits.get(1)>0;
        require(fallbacks.get()==0 && retires.get()==0 && (parallel?bothPrefetched:
                origins.get(0)==0&&origins.get(1)==0&&hits.get(0)==0&&hits.get(1)==0),
                "shortReferenceParallelScopeMismatch");
        int videoHits=hits.get(0),audioHits=hits.get(1);
        // Separate explicit interactive seek near the true end, exactly as the
        // product retires speculation for a user scrub. Completion is still native.
        proxy.getClass().getMethod("seekTarget",long.class).invoke(proxy,END_SEEK);
        inst.runOnMainSync(()->p.seekTo(END_SEEK));
        final long seekDeadline=SystemClock.elapsedRealtime()+15000;
        long endSeek=-1;
        do {
            healthy(nativeError,completions,completedPosition);
            px.check();
            long pos=p.getCurrentPosition();
            if(nextSeek.getCount()==0 && pos>=396000 && pos<=400000) {endSeek=pos;break;}
            SystemClock.sleep(40);
        }while(SystemClock.elapsedRealtime()<seekDeadline);
        require(endSeek>=396000 && seeks.get()==2,"missingSecondNativeSeek");
        boolean blue=false;
        final long terminalDeadline=SystemClock.elapsedRealtime()+18000;
        do {
            require(nativeError.get()==0,"shortReferenceEndNativeError");
            px.check();
            blue|=px.marker==1;
            if(end.getCount()==0)break;
            SystemClock.sleep(40);
        }while(SystemClock.elapsedRealtime()<terminalDeadline);
        require(end.await(0,TimeUnit.MILLISECONDS) && blue && completions.get()==1 && seeks.get()==2,
                "missingTrueEndOrBlueFrame");
        long completed=completedPosition.get();
        require(completed>=403000 && completed<=406000 && Math.abs(duration-completed)<=1500,
                "unexpectedFinalNativeCompletion:"+completed);
        require(nativeError.get()==0 && retires.get()==(parallel?1:0),"nativeEndOrSeekScope");
        return "PASS DASH-SHORT-REFERENCE api="+api+" lane="+lane+" analyzeduration=100 indexed=true"
                +" startupMs="+startup+" crossedMs="+crossed+" endSeekMs="+endSeek
                +" completedMs="+completed+" durationMs="+duration+" framesAfterBoundary="+boundaryFrames
                +" completionCount=1 seeks=2 redGreenBlue=true audio=true p2BeforeSeek="+parallel
                +" videoHits="+videoHits+" audioHits="+audioHits+" nativeError=0";
    }
    private ShortReferenceCompletionCheck(){}
}
