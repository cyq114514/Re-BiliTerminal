package com.RobinNotBad.BiliClient.ui;

import android.app.Activity;
import android.app.UiAutomation;
import android.graphics.Rect;
import android.graphics.Region;
import android.os.Build;
import android.os.Handler;
import android.os.IBinder;
import android.os.Looper;
import android.os.ParcelFileDescriptor;
import android.os.SystemClock;
import android.view.View;
import android.view.accessibility.AccessibilityNodeInfo;
import android.view.accessibility.AccessibilityWindowInfo;
import androidx.lifecycle.Lifecycle;
import androidx.lifecycle.LifecycleOwner;
import com.RobinNotBad.BiliClient.BuildConfig;
import com.RobinNotBad.BiliClient.activity.announcement.HiwearAnnouncementActivity;
import com.RobinNotBad.BiliClient.activity.settings.AudioPlayerMoreSortActivity;
import com.RobinNotBad.BiliClient.activity.settings.MusicPlayerMoreSortActivity;
import com.RobinNotBad.BiliClient.hiwear.HiwearAccountActivity;
import com.RobinNotBad.BiliClient.util.ScreenProfile;
import java.io.ByteArrayOutputStream;
import java.io.InputStream;
import java.nio.ByteBuffer;
import java.nio.charset.CodingErrorAction;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.concurrent.FutureTask;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicReference;

/** Red-only fixture observations; registry regions are never pixel evidence. */
@androidx.annotation.RequiresApi(30)
final class HiwearReturnProbe {
    private static final String PKG="com.RobinNotBad.BiliClient.re.test";
    private static final long BUDGET=500,CONTRAST_BUDGET=2400;
    static final String FULL_OVERLAP="local=true refreshed=false registryOverlap=true registryRemainder=false "+
            "retiredLifecycle=true retiredDetached=true retiredTokenNull=true";
    private static final String RETIRED="retiredLifecycle=true retiredDetached=true retiredTokenNull=true";
    private final long end;
    private final String tag;
    private int width,height;
    private final Activity host,retired;
    private View decor;
    private IBinder token;
    private final int current,old;
    private final View sortRetiredDecor;
    private final AtomicReference<Activity> sortResumed;

    private HiwearReturnProbe(Activity a,View d,IBinder t,int id,int outgoing,Activity retired,View oldDecor,
                              AtomicReference<Activity> resumed,String tag,long budget){
        host=a;decor=d;token=t;current=id;old=outgoing;this.retired=retired;
        sortRetiredDecor=oldDecor;sortResumed=resumed;this.tag=tag;end=SystemClock.uptimeMillis()+budget;
    }
    private boolean sort(){return sortResumed!=null;}

    private static boolean fixture(UiAutomation ui,Activity a,Activity retired,int id,int outgoing){
        return BuildConfig.DEBUG&&Build.VERSION.SDK_INT==30&&a!=null&&retired!=null&&a!=retired&&ui!=null
                &&PKG.equals(a.getPackageName())&&PKG.equals(retired.getPackageName())
                &&("goldfish".equals(Build.HARDWARE)||"ranchu".equals(Build.HARDWARE))
                &&id>=0&&id<Integer.MAX_VALUE&&outgoing>=0&&outgoing<Integer.MAX_VALUE&&id!=outgoing;
    }
    static boolean noticeProfile(String tag){return "square-100".equals(tag)||"round-180".equals(tag);}
    private static boolean noticeFixture(UiAutomation ui,Activity a,View d,IBinder t,int id,int outgoing,Activity retired,String tag){
        return fixture(ui,a,retired,id,outgoing)&&noticeProfile(tag)&&a.getClass()==HiwearAnnouncementActivity.class
                &&retired.getClass()==HiwearAccountActivity.class&&d!=null&&t!=null
                &&a.getPackageManager().hasSystemFeature("android.hardware.type.watch");
    }
    static String read(UiAutomation ui,Activity a,View d,IBinder t,int id,int outgoing,String first,String second,Activity retired,String tag){
        if(!noticeFixture(ui,a,d,t,id,outgoing,retired,tag))return null;
        return new HiwearReturnProbe(a,d,t,id,outgoing,retired,null,null,tag,BUDGET).observe(ui,first,second);
    }
    // Called only after the original proof and original red. It samples the
    // client registry without root refresh and never changes the observer.
    static String contrast(UiAutomation ui,Activity a,View d,IBinder t,int id,int outgoing,String first,String second,Activity retired,String tag){
        if(!noticeFixture(ui,a,d,t,id,outgoing,retired,tag))return null;
        return new HiwearReturnProbe(a,d,t,id,outgoing,retired,null,null,tag,CONTRAST_BUDGET).observeContrast(ui,first,second);
    }

    // Only the retained unique invisible-root recreation failure supplies this
    // route. It cannot accept a window, rebind an observer or deliver input.
    static String readSort(UiAutomation ui,Activity a,Activity retired,View oldDecor,int id,int outgoing,
                           AtomicReference<Activity> resumed){
        if(!fixture(ui,a,retired,id,outgoing)||a.getClass()!=retired.getClass()
                ||(a.getClass()!=AudioPlayerMoreSortActivity.class&&a.getClass()!=MusicPlayerMoreSortActivity.class)
                ||oldDecor==null||resumed==null||resumed.get()!=a
                ||!a.getPackageManager().hasSystemFeature("android.hardware.type.watch")
                ||a.getSharedPreferences("default",0).getFloat("dpi",0f)!=1.8f)return null;
        return new HiwearReturnProbe(a,null,null,id,outgoing,retired,oldDecor,resumed,null,BUDGET).observe(ui,null,null);
    }
    private String observe(UiAutomation ui,String first,String second){
        FutureTask<String> job=new FutureTask<>(()->{
            if(!prepare(first,second))return null;
            check();
            Sample one=sample(ui,true),two=sample(ui,true);
            check();
            return one.compare(two,sort());
        });
        Thread thread=new Thread(job,"ReturnVisibility");
        thread.setDaemon(true);
        try{
            thread.start();
            String result=job.get(remaining(),TimeUnit.MILLISECONDS);
            check();
            return result;
        }catch(InterruptedException interrupted){
            Thread.currentThread().interrupt();
            return "unknown";
        }catch(Exception unavailable){return "unknown";}
        finally{job.cancel(true);}
    }
    private boolean prepare(String first,String second){
        android.util.DisplayMetrics dm=new android.util.DisplayMetrics();
        host.getWindowManager().getDefaultDisplay().getRealMetrics(dm);
        width=dm.widthPixels;height=dm.heightPixels;
        if(sort())return width==384&&height==384;
        return width>0&&width<=2048&&height>0&&height<=2048&&
                "account-above".equals(HiwearAccountVisualEvidence.returnIdentity(old,current,width,height,first,second));
    }
    private Rect displayBounds(){return new Rect(0,0,width,height);}

    private String observeContrast(UiAutomation ui,String first,String second){
        AtomicReference<ParcelFileDescriptor> opened=new AtomicReference<>();
        FutureTask<String> job=new FutureTask<>(()->{
            if(!prepare(first,second))return "unknown";
            Sample before=sample(ui,false);
            check();
            String server=HiwearServerWindowEvidence.accessibility(
                    capture(ui,"dumpsys -t 1 accessibility",opened),current,old,width,height);
            check();
            String wm=HiwearServerWindowEvidence.windows(capture(ui,"dumpsys -t 1 window windows",opened));
            check();
            Sample after=sample(ui,false);
            check();
            if(!before.sameRegistry(after)||!before.covered()||!after.covered()||
                    !RETIRED.equals(before.retirement)||!RETIRED.equals(after.retirement))
                return "unknown";
            return "server="+server+" wms="+wm;
        });
        Thread thread=new Thread(job,"ReturnRegistryContrast");
        thread.setDaemon(true);
        try{
            thread.start();
            String result=job.get(remaining(),TimeUnit.MILLISECONDS);
            check();
            return result;
        }catch(InterruptedException interrupted){
            Thread.currentThread().interrupt();
            return "unknown";
        }catch(Exception unavailable){return "unknown";}
        finally{
            job.cancel(true);
            close(opened.getAndSet(null));
        }
    }
    // Fixed read-only commands; the untrusted dump is never recorded, printed
    // or retained. EOF and the pinned parser's structural boundary are required.
    private String capture(UiAutomation ui,String command,AtomicReference<ParcelFileDescriptor> opened){
        ParcelFileDescriptor fd=null;
        try{
            check();
            fd=ui.executeShellCommand(command);
            if(fd==null)return null;
            opened.set(fd);
            check();
            try(InputStream in=new ParcelFileDescriptor.AutoCloseInputStream(fd);
                ByteArrayOutputStream bytes=new ByteArrayOutputStream()){
                byte[] block=new byte[4096];
                int n;
                while((n=in.read(block))!=-1){
                    check();
                    if(n==0||bytes.size()+n>HiwearServerWindowEvidence.MAX_BYTES)return null;
                    bytes.write(block,0,n);
                }
                check();
                return StandardCharsets.UTF_8.newDecoder().onMalformedInput(CodingErrorAction.REPORT)
                        .onUnmappableCharacter(CodingErrorAction.REPORT).decode(ByteBuffer.wrap(bytes.toByteArray())).toString();
            }
        }catch(Exception unavailable){return null;}
        finally{
            if(fd!=null&&opened.compareAndSet(fd,null))close(fd);
        }
    }
    private static void close(ParcelFileDescriptor fd){
        if(fd!=null)try{fd.close();}catch(Exception ignored){}
    }
    private long remaining(){
        long left=end-SystemClock.uptimeMillis();
        if(left<=0||Thread.currentThread().isInterrupted())throw new IllegalStateException();
        return left;
    }
    private void check(){remaining();}
    private static void need(boolean ok){if(!ok)throw new IllegalStateException();}

    private static final class Sample {
        final Region notice=new Region(),retired=new Region();
        final Rect bounds=new Rect();
        boolean local;
        String retirement;
        boolean sameRegistry(Sample b){return notice.equals(b.notice)&&retired.equals(b.retired)&&local&&b.local;}
        boolean covered(){return !notice.isEmpty()&&!new Region(notice).op(retired,Region.Op.DIFFERENCE);}
        String compare(Sample b,boolean sort){
            if(local!=b.local||!bounds.equals(b.bounds)||!notice.equals(b.notice)||!retired.equals(b.retired)
                    ||retirement==null||!retirement.equals(b.retirement))return "unknown";
            if(sort)return "local="+local+" refreshed=false oldAbsent=true "+retirement;
            Region own=new Region(notice),upper=new Region(retired);
            own.op(bounds,Region.Op.INTERSECT);
            upper.op(bounds,Region.Op.INTERSECT);
            if(own.isEmpty())return "unknown";
            boolean overlap=new Region(own).op(upper,Region.Op.INTERSECT);
            boolean remainder=own.op(upper,Region.Op.DIFFERENCE);
            return "local="+local+" refreshed=false registryOverlap="+overlap+" registryRemainder="+remainder+" "+retirement;
        }
    }

    private Sample sample(UiAutomation ui,boolean readRoot)throws Exception{
        check();
        Sample s=new Sample();
        List<AccessibilityWindowInfo> windows=ui.getWindows();
        need(windows!=null);
        try{
            need(windows.size()==(sort()?1:2));
            AccessibilityWindowInfo own=null;
            for(AccessibilityWindowInfo w:windows){
                boolean lower=w.getId()==current;
                need((lower||!sort()&&w.getId()==old)&&w.getDisplayId()==0&&w.getType()==AccessibilityWindowInfo.TYPE_APPLICATION
                        &&w.getLayer()==(lower?0:1)&&w.isActive()==lower&&w.isFocused()==lower);
                Region r=lower?s.notice:s.retired;
                need(r.isEmpty());
                w.getRegionInScreen(r);
                need(r.getBounds().equals(displayBounds()));
                android.graphics.RegionIterator parts=new android.graphics.RegionIterator(r);
                Rect part=new Rect();
                for(int n=0;parts.next(part);n++)need(n<512);
                if(lower)own=w;
            }
            need(own!=null&&(sort()?s.retired.isEmpty():!s.retired.isEmpty()));
            check();
            if(!readRoot){s.local=local(null,null,s);return s;}
            AccessibilityNodeInfo root=own.getRoot();
            need(root!=null);
            try{
                check();
                need(root.refresh()&&root.getWindowId()==current&&PKG.equals(root.getPackageName())
                        &&!root.isVisibleToUser());
                root.getBoundsInScreen(s.bounds);
                need(!s.bounds.isEmpty()&&displayBounds().contains(s.bounds));
                check();
                s.local=local(root,s.bounds,s);
            }finally{root.recycle();}
            return s;
        }finally{for(AccessibilityWindowInfo window:windows)if(window!=null)window.recycle();}
    }

    private boolean local(AccessibilityNodeInfo root,Rect bounds,Sample sample)throws Exception{
        // A timed-out main callback must never touch a recycled remote node.
        boolean[] live={true};
        FutureTask<Boolean> task=new FutureTask<>(()->{
            check();
            View actual=host.getWindow().peekDecorView();
            // Sort has no pre-failure pin; take the first exact post-failure
            // local decor/token and demand identity again on the second sample.
            if(sort()&&decor==null){
                need(actual!=null&&actual.getWindowToken()!=null);
                decor=actual;token=actual.getWindowToken();
            }
            need(actual==decor&&decor.getWindowToken()==token&&decor.isAttachedToWindow()
                    &&decor.getDisplay().getDisplayId()==0&&host.hasWindowFocus()&&!host.isFinishing()&&!host.isDestroyed()
                    &&decor.isShown()&&decor.getWindowVisibility()==View.VISIBLE);
            ScreenProfile.Profile screen=ScreenProfile.current(host);
            float scale=host.getSharedPreferences("default",0).getFloat("dpi",0f);
            if(sort())need(screen.deviceRound&&sortResumed.get()==host&&scale==1.8f);
            else need(("square-100".equals(tag)&&!screen.roundUi&&scale==1f)
                    ||("round-180".equals(tag)&&screen.roundUi&&scale==1.8f));
            View oldView=sort()?sortRetiredDecor:retired.getWindow().peekDecorView();
            need(oldView!=decor);
            // BaseActivity.isDestroyed() includes isFinishing(); report the
            // actual lifecycle state and separate decor/token observations.
            need(retired instanceof LifecycleOwner);
            sample.retirement="retiredLifecycle="+(((LifecycleOwner)retired).getLifecycle().getCurrentState()==Lifecycle.State.DESTROYED)
                    +" retiredDetached="+(oldView==null?"unknown":Boolean.toString(!oldView.isAttachedToWindow()))
                    +" retiredTokenNull="+(oldView==null?"unknown":Boolean.toString(oldView.getWindowToken()==null));
            if(root==null)return true; // bracket only: never refresh/query either root
            AccessibilityNodeInfo node=decor.createAccessibilityNodeInfo();
            need(node!=null);
            try{
                Rect box=new Rect();node.getBoundsInScreen(box);
                need(node.getWindowId()==current&&PKG.equals(node.getPackageName())&&box.equals(bounds)
                        &&decor.getWindowToken()==token);
                synchronized(live){need(live[0]&&root.equals(node));}
                return node.isVisibleToUser();
            }finally{node.recycle();}
        });
        Handler handler=new Handler(Looper.getMainLooper());
        need(handler.post(task));
        try{return task.get(remaining(),TimeUnit.MILLISECONDS);}
        finally{
            synchronized(live){live[0]=false;}
            task.cancel(false);handler.removeCallbacks(task);
        }
    }
}
