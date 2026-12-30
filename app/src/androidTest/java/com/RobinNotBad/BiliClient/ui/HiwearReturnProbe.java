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
    private static final long BUDGET=500;
    private final long end;
    private final Activity host,retired;
    private View decor;
    private IBinder token;
    private final int current,old;
    private final View sortRetiredDecor;
    private final AtomicReference<Activity> sortResumed;

    private HiwearReturnProbe(Activity a,View d,IBinder t,int id,int outgoing,Activity retired,View oldDecor,
                              AtomicReference<Activity> resumed){
        this(a,d,t,id,outgoing,retired,oldDecor,resumed,BUDGET);
    }
    private HiwearReturnProbe(Activity a,View d,IBinder t,int id,int outgoing,Activity retired,View oldDecor,
                              AtomicReference<Activity> resumed,long budget){
        end=SystemClock.uptimeMillis()+budget;
        host=a;decor=d;token=t;current=id;old=outgoing;this.retired=retired;
        sortRetiredDecor=oldDecor;sortResumed=resumed;
    }
    private boolean sort(){return sortResumed!=null;}

    private static boolean fixture(UiAutomation ui,Activity a,Activity retired,int id,int outgoing){
        return BuildConfig.DEBUG&&Build.VERSION.SDK_INT==30&&a!=null&&retired!=null&&a!=retired&&ui!=null
                &&PKG.equals(a.getPackageName())&&PKG.equals(retired.getPackageName())
                &&("goldfish".equals(Build.HARDWARE)||"ranchu".equals(Build.HARDWARE))
                &&id>=0&&id<Integer.MAX_VALUE&&outgoing>=0&&outgoing<Integer.MAX_VALUE&&id!=outgoing;
    }
    static String read(UiAutomation ui,Activity a,View d,IBinder t,int id,int outgoing,String first,String second,Activity retired){
        if(!fixture(ui,a,retired,id,outgoing)||a.getClass()!=HiwearAnnouncementActivity.class
                ||retired.getClass()!=HiwearAccountActivity.class||d==null||t==null)return null;
        return new HiwearReturnProbe(a,d,t,id,outgoing,retired,null,null).observe(ui,first,second);
    }

    // One additional, separate post-assertion observation. The original
    // 500ms probe, owner wait, input and screenshot acceptance are unchanged.
    interface HostExchange { String observe(long deadline) throws Exception; }
    static String readHost(UiAutomation ui,Activity a,View d,IBinder t,int id,int outgoing,
                           Activity retired,HostExchange exchange){
        if(!fixture(ui,a,retired,id,outgoing)||a.getClass()!=HiwearAnnouncementActivity.class
                ||retired.getClass()!=HiwearAccountActivity.class||d==null||t==null||exchange==null)return "UNKNOWN";
        return new HiwearReturnProbe(a,d,t,id,outgoing,retired,null,null,4000).observeHost(ui,exchange);
    }
    static final String EXACT_RED="local=true refreshed=false registryOverlap=true registryRemainder=false"
            +" retiredLifecycle=true retiredDetached=true retiredTokenNull=true";
    private String observeHost(UiAutomation ui,HostExchange exchange){
        FutureTask<String> job=new FutureTask<>(()->{
            android.util.DisplayMetrics dm=new android.util.DisplayMetrics();
            host.getWindowManager().getDefaultDisplay().getRealMetrics(dm);
            if(dm.widthPixels!=384||dm.heightPixels!=384)return "UNKNOWN";
            Sample pre=sample(ui),preAgain=sample(ui);
            if(!EXACT_RED.equals(pre.compare(preAgain,false)))return "UNKNOWN";
            check();
            // Reserve time for both post-samples. Only the ack from the host's
            // one bounded observation can bridge these two remote snapshots.
            String result=exchange.observe(end-500);
            if(result==null||"UNKNOWN".equals(result))return "UNKNOWN";
            check();
            Sample post=sample(ui),postAgain=sample(ui);
            check();
            return EXACT_RED.equals(pre.compare(post,false))&&EXACT_RED.equals(pre.compare(postAgain,false))
                    ?result:"UNKNOWN";
        });
        Thread thread=new Thread(job,"ReturnWmsVisibility");
        thread.setDaemon(true);
        try{
            thread.start();
            String result=job.get(remaining(),TimeUnit.MILLISECONDS);
            check();
            return result;
        }catch(InterruptedException interrupted){
            Thread.currentThread().interrupt();
            return "UNKNOWN";
        }catch(Exception unavailable){return "UNKNOWN";}
        finally{job.cancel(true);}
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
        return new HiwearReturnProbe(a,null,null,id,outgoing,retired,oldDecor,resumed).observe(ui,null,null);
    }
    private String observe(UiAutomation ui,String first,String second){
        FutureTask<String> job=new FutureTask<>(()->{
            android.util.DisplayMetrics dm=new android.util.DisplayMetrics();
            host.getWindowManager().getDefaultDisplay().getRealMetrics(dm);
            if(dm.widthPixels!=384||dm.heightPixels!=384||
                    (!sort()&&!"account-above".equals(HiwearAccountVisualEvidence.returnIdentity(old,current,384,384,first,second))))
                return null;
            check();
            Sample one=sample(ui),two=sample(ui);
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
            need(screen.deviceRound&&(!sort()?!screen.roundUi:
                    sortResumed.get()==host&&host.getSharedPreferences("default",0).getFloat("dpi",0f)==1.8f));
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
