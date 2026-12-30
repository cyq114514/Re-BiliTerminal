package com.RobinNotBad.BiliClient.ui;

import android.app.Activity;
import android.app.UiAutomation;
import android.graphics.Rect;
import android.graphics.Region;
import android.os.Build;
import android.os.Handler;
import android.os.IBinder;
import android.os.Looper;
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
import java.util.List;
import java.util.concurrent.FutureTask;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicReference;

/** Red-only fixture observations; registry regions are never pixel evidence. */
@androidx.annotation.RequiresApi(30)
final class HiwearReturnProbe {
    private static final String PKG="com.RobinNotBad.BiliClient.re.test";
    // Caller-side budget only: FutureTask.get uses the remaining bounded deadline.
    // An in-flight system Binder call need not be interruptible. Its daemon worker
    // must not start another read or publish a late receipt; the original red stays red.
    private static final long BUDGET=500;
    private final long end=SystemClock.uptimeMillis()+BUDGET;
    private volatile boolean closed;
    private final Activity host,retired;
    private View decor;
    private IBinder token;
    private final int current,old;
    private final float fixtureScale;
    private final View sortRetiredDecor;
    private final AtomicReference<Activity> sortResumed;

    private HiwearReturnProbe(Activity a,View d,IBinder t,int id,int outgoing,Activity retired,View oldDecor,
                              AtomicReference<Activity> resumed,float scale){
        fixtureScale=scale;host=a;decor=d;token=t;current=id;old=outgoing;this.retired=retired;
        sortRetiredDecor=oldDecor;sortResumed=resumed;
    }
    private boolean sort(){return sortResumed!=null;}

    private static boolean fixture(UiAutomation ui,Activity a,Activity retired,int id,int outgoing){
        return BuildConfig.DEBUG&&Build.VERSION.SDK_INT==30&&a!=null&&retired!=null&&a!=retired&&ui!=null
                &&PKG.equals(a.getPackageName())&&PKG.equals(retired.getPackageName())
                &&("goldfish".equals(Build.HARDWARE)||"ranchu".equals(Build.HARDWARE))
                &&id>=0&&id<Integer.MAX_VALUE&&outgoing>=0&&outgoing<Integer.MAX_VALUE&&id!=outgoing;
    }
    static String read(UiAutomation ui,Activity a,View d,IBinder t,int id,int outgoing,String first,String second,Activity retired,float scale){
        if(!fixture(ui,a,retired,id,outgoing)||a.getClass()!=HiwearAnnouncementActivity.class
                ||retired.getClass()!=HiwearAccountActivity.class||d==null||t==null||(scale!=1f&&scale!=1.8f))return null;
        return new HiwearReturnProbe(a,d,t,id,outgoing,retired,null,null,scale).observe(ui,first,second);
    }

    // Only the retained unique invisible-root recreation failure supplies this
    // route. It cannot accept a window, rebind an observer or deliver input.
    static String readSort(UiAutomation ui,Activity a,Activity retired,View oldDecor,int id,int outgoing,
                           AtomicReference<Activity> resumed){
        if(!fixture(ui,a,retired,id,outgoing)||a.getClass()!=retired.getClass()
                ||(a.getClass()!=AudioPlayerMoreSortActivity.class&&a.getClass()!=MusicPlayerMoreSortActivity.class)
                ||oldDecor==null||resumed==null||resumed.get()!=a
                ||!a.getPackageManager().hasSystemFeature("android.hardware.type.watch"))return null;
        float scale=a.getSharedPreferences("default",0).getFloat("dpi",0f);
        if(scale!=1f&&scale!=1.8f)return null;
        return new HiwearReturnProbe(a,null,null,id,outgoing,retired,oldDecor,resumed,scale).observe(ui,null,null);
    }
    private String observe(UiAutomation ui,String first,String second){
        FutureTask<String> job=new FutureTask<>(()->{
            android.util.DisplayMetrics dm=new android.util.DisplayMetrics();
            host.getWindowManager().getDefaultDisplay().getRealMetrics(dm);
            if(dm.widthPixels!=384||dm.heightPixels!=384||
                    (!sort()&&!"account-above".equals(HiwearAccountVisualEvidence.returnIdentity(old,current,384,384,first,second))))
                return null;
            check();
            Sample one=sample(ui);
            // API30 accessibility id -> WMS token -> that window's SurfaceController only.
            // Historical presentation is not proof of present Z order, visibility, or input ownership.
            // No clearing stats, shell/dumps, bitmaps, labels, timestamps or IDs in output.
            String pair="";
            if((sort()&&fixtureScale==1f)||(!sort()&&fixtureScale==1.8f)){
                FrameRecord n=record(ui,current),o=record(ui,old);
                FrameRecord o2=record(ui,old),n2=record(ui,current);
                pair=" surfacePair="+n.agree(n2)+","+o.agree(o2);
            }
            Sample two=sample(ui);
            check();
            String result=one.compare(two,sort());
            return "unknown".equals(result)?result:result+pair;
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
        finally{closed=true;job.cancel(true);}
    }
    private long remaining(){
        long left=end-SystemClock.uptimeMillis();
        if(closed||left<=0||Thread.currentThread().isInterrupted())throw new IllegalStateException();
        return left;
    }
    private void check(){remaining();}
    private static void need(boolean ok){if(!ok)throw new IllegalStateException();}

    // Deliberately categorical: null, permission denial and unsupported paths are indistinguishable.
    // Census is not pixel evidence. Never map these categories to an acceptance/recovery decision.
    private static final class FrameRecord {
        final String state;final int count;final long last;
        FrameRecord(String s,int n,long at){state=s;count=n;last=at;}
        String agree(FrameRecord b){
            return count==b.count&&last==b.last&&state.equals(b.state)?state:"CHANGED";
        }
    }
    private FrameRecord record(UiAutomation ui,int ownedId){
        check();
        android.view.WindowContentFrameStats f;
        try{f=ui.getWindowContentFrameStats(ownedId);}
        catch(RuntimeException unavailable){f=null;/* no privileges, dismissal or retries */}
        // The Binder may have ignored cancellation while blocked. Check the elapsed
        // budget again before touching its returned data or starting any further read.
        check();
        try{
            if(f!=null){
                int n=f.getFrameCount();
                if(n==0)return new FrameRecord("EMPTY",0,-1);
                if(n>0&&n<=512){
                    long last=f.getFramePresentedTimeNano(n-1);
                    if(last>0)return new FrameRecord("PRESENTED_HISTORY",n,last);
                    if(last==-1)return new FrameRecord("LAST_UNDEFINED",n,-1);
                }
            }
        }catch(RuntimeException invalidStats){/* do not guess from malformed statistics */}
        return new FrameRecord("NOT_AVAILABLE",-1,-1);
    }

    private static final class Sample {
        final Region notice=new Region(),retired=new Region();
        final Rect bounds=new Rect();
        boolean local;
        String retirement;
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

    private Sample sample(UiAutomation ui)throws Exception{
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
                need(r.getBounds().equals(new Rect(0,0,384,384)));
                android.graphics.RegionIterator parts=new android.graphics.RegionIterator(r);
                Rect part=new Rect();
                for(int n=0;parts.next(part);n++)need(n<512);
                if(lower)own=w;
            }
            need(own!=null&&(sort()?s.retired.isEmpty():!s.retired.isEmpty()));
            check();
            AccessibilityNodeInfo root=own.getRoot();
            need(root!=null);
            try{
                check();
                need(root.refresh()&&root.getWindowId()==current&&PKG.equals(root.getPackageName())
                        &&!root.isVisibleToUser());
                root.getBoundsInScreen(s.bounds);
                need(!s.bounds.isEmpty()&&new Rect(0,0,384,384).contains(s.bounds));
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
            need(screen.deviceRound&&host.getSharedPreferences("default",0).getFloat("dpi",0f)==fixtureScale
                    &&(sort()?sortResumed.get()==host:screen.roundUi==(fixtureScale==1.8f)));
            View oldView=sort()?sortRetiredDecor:retired.getWindow().peekDecorView();
            need(oldView!=decor);
            // BaseActivity.isDestroyed() includes isFinishing(); report the
            // actual lifecycle state and separate decor/token observations.
            need(retired instanceof LifecycleOwner);
            sample.retirement="retiredLifecycle="+(((LifecycleOwner)retired).getLifecycle().getCurrentState()==Lifecycle.State.DESTROYED)
                    +" retiredDetached="+(oldView==null?"unknown":Boolean.toString(!oldView.isAttachedToWindow()))
                    +" retiredTokenNull="+(oldView==null?"unknown":Boolean.toString(oldView.getWindowToken()==null));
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
