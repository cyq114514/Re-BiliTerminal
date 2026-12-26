package com.RobinNotBad.BiliClient.ui;

import android.app.Activity;
import android.app.Application;
import android.app.Instrumentation;
import android.graphics.Bitmap;
import android.os.Build;
import android.os.Bundle;
import android.os.Handler;
import android.os.IBinder;
import android.os.Looper;
import android.os.SystemClock;
import android.util.Base64;
import android.util.Base64OutputStream;
import android.view.View;
import android.view.accessibility.AccessibilityNodeInfo;

import java.io.File;
import java.io.FileOutputStream;
import java.util.concurrent.Callable;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.FutureTask;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicReference;

/** Failure-only, offline test fixture evidence. No touches, dialog dismissal, or focus fallback. */
public final class FailureWindowWitness {
    private FailureWindowWitness() {}
    public interface Current { boolean matches(); }
    public interface Frame { Bitmap read() throws Exception; }

    /** Passive real lifecycle observation; this observer never starts, closes, or changes activities. */
    public static final class Registry implements Application.ActivityLifecycleCallbacks, AutoCloseable {
        private final Application application;
        private final AtomicReference<Activity> resumed = new AtomicReference<>();
        private volatile boolean registered;
        public Registry(Instrumentation inst) {
            application = (Application) inst.getTargetContext().getApplicationContext();
            try { application.registerActivityLifecycleCallbacks(this); registered = true; }
            catch (RuntimeException ignored) { }
        }
        public boolean resumed(Activity a) { return registered && resumed.get() == a; }
        @Override public void onActivityCreated(Activity a, Bundle saved) {}
        @Override public void onActivityStarted(Activity a) {}
        @Override public void onActivityResumed(Activity a) { resumed.set(a); }
        @Override public void onActivityPaused(Activity a) { resumed.compareAndSet(a, null); }
        @Override public void onActivityStopped(Activity a) {}
        @Override public void onActivitySaveInstanceState(Activity a, Bundle state) {}
        @Override public void onActivityDestroyed(Activity a) { resumed.compareAndSet(a, null); }
        @Override public void close() {
            if(registered)try{application.unregisterActivityLifecycleCallbacks(this);}
            catch(RuntimeException ignored){}
            registered=false;resumed.set(null);
        }
    }

    private static final class Local {
        Activity activity;
        View decor, target;
        IBinder token, childToken;
        int decorId=-1, targetId=-1, targetResourceId=-1;
        boolean current, activityFocus, decorFocus, targetFocus, attached, targetAttached,
                shown, targetShown, finishing, destroyed, sameRoot, sameTarget;
        boolean owns() {
            return current&&activityFocus&&decorFocus&&targetFocus&&attached&&targetAttached&&shown&&targetShown
                    &&!finishing&&!destroyed&&sameRoot&&sameTarget&&token!=null&&token==childToken
                    &&decorId>=0&&decorId==targetId;
        }
        boolean same(Local other) {
            return other!=null&&activity==other.activity&&decor==other.decor&&target==other.target
                    &&token==other.token&&decorId==other.decorId;
        }
        String receipt() {
            return "activityIdentity="+System.identityHashCode(activity)+" decorIdentity="+System.identityHashCode(decor)
                    +" targetIdentity="+System.identityHashCode(target)+" tokenIdentity="+System.identityHashCode(token)
                    +" childTokenIdentity="+System.identityHashCode(childToken)+" targetId="+targetResourceId
                    +" localWindowId="+decorId+" targetWindowId="+targetId+" currentInstanceResumed="+current
                    +" activityFocus="+activityFocus+" decorFocus="+decorFocus+" targetFocus="+targetFocus
                    +" attached="+attached+" targetAttached="+targetAttached+" shown="+shown+" targetShown="+targetShown
                    +" finishing="+finishing+" destroyed="+destroyed+" sameRoot="+sameRoot+" sameTarget="+sameTarget;
        }
    }

    private static Local local(Activity a, View target, Current current) {
        FutureTask<Local> task=new FutureTask<>(()->{
            Local s=new Local();
            s.activity=a;s.target=target;s.decor=a.getWindow().getDecorView();
            s.current=current.matches();s.finishing=a.isFinishing();s.destroyed=a.isDestroyed();
            s.activityFocus=a.hasWindowFocus();s.decorFocus=s.decor.hasWindowFocus();s.attached=s.decor.isAttachedToWindow();
            s.shown=s.decor.isShown();s.token=s.decor.getWindowToken();s.decorId=windowId(s.decor);
            if(target!=null){
                s.targetResourceId=target.getId();
                s.targetAttached=target.isAttachedToWindow();s.targetShown=target.isShown();
                s.targetFocus=target.hasWindowFocus();s.childToken=target.getWindowToken();s.targetId=windowId(target);
                s.sameRoot=target.getRootView()==s.decor;
                s.sameTarget=target.getId()!=View.NO_ID&&a.findViewById(target.getId())==target;
            }
            return s;
        });
        if(!new Handler(Looper.getMainLooper()).post(task))return null;
        try{return task.get(750,TimeUnit.MILLISECONDS);}
        catch(Exception ignored){task.cancel(false);return null;}
    }

    private static int windowId(View view) {
        AccessibilityNodeInfo n=view.createAccessibilityNodeInfo();
        if(n==null)return -1;
        try{return n.getWindowId();}finally{n.recycle();}
    }

    private static final class Root {
        int id=-1,type=-1;boolean present,fresh,app,visible,active,focused;
        boolean owns(Local s) {
            return present&&fresh&&app&&visible&&s!=null&&s.owns()&&id==s.decorId
                    &&(Build.VERSION.SDK_INT<21||type==1&&active&&focused);
        }
        String receipt() {
            return "registryPresent="+present+" registryWindowId="+id+" registryType="+type
                    +" registrySamePackage="+app+" registryFresh="+fresh+" registryVisible="+visible
                    +" registryActive="+active+" registryFocused="+focused;
        }
    }

    private static Root root(Instrumentation inst, Activity expected) {
        FutureTask<Root> task=new FutureTask<>(()->{
            Root r=new Root();
            AccessibilityNodeInfo n=inst.getUiAutomation().getRootInActiveWindow();
            if(n==null)return r;
            try {
                r.present=true;r.fresh=n.refresh();r.id=n.getWindowId();
                r.app=n.getPackageName()!=null&&expected.getPackageName().contentEquals(n.getPackageName());
                r.visible=n.isVisibleToUser();
                if(Build.VERSION.SDK_INT>=21)Window21.read(n,r);
                return r;
            }finally{n.recycle();}
        });
        Thread worker=new Thread(task,"fixture-focus-witness");worker.setDaemon(true);worker.start();
        try{return task.get(750,TimeUnit.MILLISECONDS);}
        catch(Exception ignored){task.cancel(true);return null;}
    }

    @androidx.annotation.RequiresApi(21)
    private static final class Window21 {
        static void read(AccessibilityNodeInfo n,Root r){
            android.view.accessibility.AccessibilityWindowInfo w=n.getWindow();
            if(w!=null)try{r.type=w.getType();r.active=w.isActive();r.focused=w.isFocused();}
            finally{w.recycle();}
        }
    }

    // The frame read is bounded, and a late completion only recycles its bitmap.
    private static Bitmap frame(Frame source) {
        final Object lock=new Object();final boolean[] closed={false};
        final Bitmap[] value=new Bitmap[1];CountDownLatch done=new CountDownLatch(1);
        Thread worker=new Thread(()->{
            Bitmap bitmap=null;
            try{bitmap=source.read();}
            catch(Throwable ignored){}
            finally{
                synchronized(lock){
                    if(closed[0]&&bitmap!=null)bitmap.recycle();
                    else value[0]=bitmap;
                }
                done.countDown();
            }
        },"fixture-owned-frame");
        worker.setDaemon(true);worker.start();
        boolean completed=false;
        try{completed=done.await(1200,TimeUnit.MILLISECONDS);}
        catch(InterruptedException ignored){Thread.currentThread().interrupt();}
        synchronized(lock){
            closed[0]=true;
            Bitmap bitmap=value[0];value[0]=null;
            if(completed)return bitmap;
            if(bitmap!=null)bitmap.recycle();
        }
        worker.interrupt();return null;
    }

    /** Read exact local and accessibility owner before/after frame; never accepts class name alone. */
    public static String capture(Instrumentation inst,Activity expected,View failedTarget,
                                 Current current,long failureAgeMs,String file,Frame source) {
        long started=SystemClock.elapsedRealtime();
        StringBuilder detail=new StringBuilder(" sdk=").append(Build.VERSION.SDK_INT).append(" failureAgeMs=").append(failureAgeMs);
        String capture="NOT_OWNED";
        Bitmap bitmap=null;
        try {
            if(!file.matches("(myspace-grid-(100|150|180)-failure[.]png[.]b64|au-animation-music-focus-timeout-failure[.]b64)"))
                return detail.append(" capture=INVALID_LABEL").toString();
            Local before=local(expected,failedTarget,current);Root observed=root(inst,expected);
            detail.append(before==null?" localUnavailable=true":" "+before.receipt());
            detail.append(observed==null?" registryUnavailable=true":" "+observed.receipt());
            if(before!=null&&observed!=null&&observed.owns(before)){
                capture="FRAME_UNAVAILABLE";
                bitmap=frame(source);
                if(bitmap!=null){
                    Local after=local(expected,failedTarget,current);Root next=root(inst,expected);
                    boolean owned=before.same(after)&&next!=null&&next.owns(after)&&next.id==observed.id;
                    detail.append(" afterExactOwner=").append(owned);
                    capture="OWNER_CHANGED";
                    if(owned&&bitmap.getWidth()==240&&bitmap.getHeight()==240){
                        File destination=new File(inst.getTargetContext().getFilesDir(),file);
                        File pending=new File(destination.getParentFile(),file+".tmp");
                        capture="STALE_FILE";
                        if(!destination.exists()&&!pending.exists()){
                            boolean saved;
                            try{
                                try(FileOutputStream raw=new FileOutputStream(pending);
                                    Base64OutputStream out=new Base64OutputStream(raw,Base64.NO_WRAP)){
                                    saved=bitmap.compress(Bitmap.CompressFormat.PNG,100,out);
                                }
                                capture="FRAME_SAVE_FAILED";
                                if(saved&&pending.renameTo(destination))capture="OWNED_FAILURE_DIAGNOSTIC";
                            }finally{if(pending.exists())pending.delete();}
                        }
                    }
                }
            }
        }catch(Throwable failure){capture="DIAGNOSTIC_UNAVAILABLE";}
        finally{if(bitmap!=null)bitmap.recycle();}
        return detail.append(" diagnosticMs=").append(SystemClock.elapsedRealtime()-started)
                .append(" capture=").append(capture).toString();
    }
}
