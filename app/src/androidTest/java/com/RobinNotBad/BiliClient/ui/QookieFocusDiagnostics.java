package com.RobinNotBad.BiliClient.ui;

import android.app.Activity;
import android.app.Instrumentation;
import android.graphics.Bitmap;
import android.graphics.Rect;
import android.os.Handler;
import android.os.IBinder;
import android.os.Looper;
import android.os.SystemClock;
import android.view.View;
import android.view.accessibility.AccessibilityNodeInfo;
import java.util.concurrent.FutureTask;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;

/** API19 failed HUD diagnostics ONLY. No foreign node text or image, no UI action or retry. */
final class QookieFocusDiagnostics {
    private static final AtomicInteger SEQUENCE=new AtomicInteger();
    private static final String TAG="QookieFocus";
    private static boolean defined(int id){return id>=0&&id<Integer.MAX_VALUE;}
    static final class Marker {
        final int seq=SEQUENCE.incrementAndGet(),pid=android.os.Process.myPid(),owner;
        final String fixture,orbit;final long start=SystemClock.elapsedRealtime();long fail=-1;
        Marker(Activity activity,String fixture,float orbit){
            owner=System.identityHashCode(activity);this.fixture=fixture;this.orbit=Float.toString(orbit);
            android.util.Log.i(TAG,"START "+key()+" elapsed="+start);
        }
        private String key(){return "seq="+seq+" pid="+pid+" owner="+owner+" fixture="+fixture+" orbit="+orbit;}
        void failure(){fail=SystemClock.elapsedRealtime();android.util.Log.i(TAG,"FAIL "+key()+" elapsed="+fail);}
        String receipt(){return " qookieDiagSeq="+seq+" qookieDiagPid="+pid+" qookieDiagOwner="+owner
                +" qookieDiagStart="+start+" qookieDiagFail="+fail;}
    }

    private static int window(View v){
        if(v==null)return -1;
        AccessibilityNodeInfo n=v.createAccessibilityNodeInfo();
        if(n==null)return -1;
        try{int id=n.getWindowId();return defined(id)?id:-1;}finally{n.recycle();}
    }
    private static final class Local {
        Activity host;View decor,hud;IBinder token,childToken;
        int decorId=-1,hudId=-1;boolean owner,focus,sameToken;final Rect decorBounds=new Rect();
        boolean same(Local n){return n!=null&&host==n.host&&decor==n.decor&&hud==n.hud&&token==n.token
                &&childToken==n.childToken&&decorId==n.decorId&&hudId==n.hudId&&decorBounds.equals(n.decorBounds);}
    }
    private static Local local(Activity host,View hud){
        FutureTask<Local> task=new FutureTask<>(()->{
            Local l=new Local();l.host=host;l.decor=host.getWindow().getDecorView();l.hud=hud;
            l.token=l.decor.getWindowToken();l.childToken=hud.getWindowToken();
            l.decorId=window(l.decor);l.hudId=window(hud);
            int[] xy=new int[2];l.decor.getLocationOnScreen(xy);
            l.decorBounds.set(xy[0],xy[1],xy[0]+l.decor.getWidth(),xy[1]+l.decor.getHeight());
            l.sameToken=l.token!=null&&l.token==l.childToken;
            boolean resumed=host instanceof androidx.lifecycle.LifecycleOwner
                    &&((androidx.lifecycle.LifecycleOwner)host).getLifecycle().getCurrentState()==androidx.lifecycle.Lifecycle.State.RESUMED;
            l.owner=resumed&&!host.isFinishing()&&!host.isDestroyed()&&l.decor.isAttachedToWindow()
                    &&hud.isAttachedToWindow()&&l.decor.isShown()&&hud.isShown()&&l.sameToken
                    &&hud.getParent()!=null&&hud.getRootView()==l.decor.getRootView()
                    &&defined(l.decorId)&&l.decorId==l.hudId&&!l.decorBounds.isEmpty();
            l.focus=host.hasWindowFocus()&&l.decor.hasWindowFocus()&&hud.hasWindowFocus();
            return l;
        });
        if(!new Handler(Looper.getMainLooper()).post(task))return null;
        try{return task.get(750,TimeUnit.MILLISECONDS);}
        catch(Exception unavailable){task.cancel(false);return null;}
    }
    private static final class Active {
        String category="UNAVAILABLE";boolean own,fresh,visible,defined;int ownId=-1;final Rect bounds=new Rect();
        QookieSystemFocusWitness system=QookieSystemFocusWitness.unknown();
        Active withSystem(QookieSystemFocusWitness witness){
            Active out=new Active();out.category=category;out.own=own;out.fresh=fresh;out.visible=visible;
            out.defined=defined;out.ownId=ownId;out.bounds.set(bounds);out.system=witness;return out;
        }
    }
    // Short in-memory publication lock only; never held across UI/Binder work.
    // The original task.get(750ms) remains the caller's sole worker wait.
    private static final class ActivePublication {
        final long deadline=System.nanoTime()+TimeUnit.MILLISECONDS.toNanos(750);
        private boolean sealed;
        private Active basic,supplement;
        synchronized boolean allowed(){
            return !sealed&&System.nanoTime()-deadline<0&&!Thread.currentThread().isInterrupted();
        }
        synchronized boolean publish(Active value,boolean supplemental){
            if(!allowed())return false;
            Active previous=supplemental?supplement:basic;
            if(supplemental)supplement=value;else basic=value;
            // Reject preemption across deadline before making the state visible.
            if(!allowed()){
                if(supplemental)supplement=previous;else basic=previous;
                return false;
            }
            return true;
        }
        synchronized Active seal(boolean completed){
            sealed=true;
            Active value=completed&&supplement!=null?supplement:basic;
            return value==null?new Active():value;
        }
    }
    private static Active active(Instrumentation inst,Activity host){
        ActivePublication publication=new ActivePublication();
        FutureTask<Active> task=new FutureTask<>(()->{
            Active a=new Active();AccessibilityNodeInfo n=inst.getUiAutomation().getRootInActiveWindow();
            if(n==null)return a;
            try{
                a.fresh=n.refresh();a.visible=n.isVisibleToUser();int id=n.getWindowId();a.defined=defined(id);
                n.getBoundsInScreen(a.bounds);
                CharSequence pkg=n.getPackageName();
                if(pkg==null)a.category="UNKNOWN";
                else if(host.getPackageName().contentEquals(pkg)){a.own=true;a.category="OWN_OTHER";if(a.defined)a.ownId=id;}
                else if("android".contentEquals(pkg))a.category="ANDROID_SYSTEM";
                else if("com.android.systemui".contentEquals(pkg))a.category="SYSTEMUI";
                else if("com.android.launcher".contentEquals(pkg)||"com.android.launcher2".contentEquals(pkg)
                        ||"com.android.launcher3".contentEquals(pkg))a.category="LAUNCHER";
                else a.category="FOREIGN_OTHER";
                if(!publication.publish(a,false))return a;
                if("ANDROID_SYSTEM".equals(a.category)&&a.fresh&&a.visible&&a.defined&&!a.bounds.isEmpty()
                        &&publication.allowed()){
                    QookieSystemFocusWitness witness=QookieSystemFocusWitness.observe(
                            inst.getUiAutomation(),host,n,publication::allowed);
                    publication.publish(a.withSystem(witness),true);
                }
                return a;
            }finally{n.recycle();}
        });
        Thread worker=new Thread(task,"qookie-focus-diagnostic");worker.setDaemon(true);worker.start();
        try{task.get(750,TimeUnit.MILLISECONDS);return publication.seal(true);}
        catch(Exception unavailable){
            // Seal before cancel: Binder may complete despite interruption.
            // On timeout retain only a genuinely earlier basic observation.
            Active first=publication.seal(false);task.cancel(true);return first;
        }
    }
    static final class Snapshot {
        final Local local;final Active active;final boolean exact;final long sampleElapsed;
        Snapshot(Local local,Active active,boolean exact){this.local=local;this.active=active;this.exact=exact;sampleElapsed=SystemClock.elapsedRealtime();}
        String receipt(){
            return " focusSampleElapsed="+sampleElapsed+" focusCategory="+(exact?"OWN_EXACT":active.category)+" activeRootFresh="+active.fresh
                    +" activeRootVisible="+active.visible+" activeRootDefined="+active.defined+" rootBoundsKnown="+(!active.bounds.isEmpty())+" exactRootOwner="+exact
                    +" localDecorWindow="+(local==null?-1:local.decorId)+" localHudWindow="+(local==null?-1:local.hudId)
                    +" localSameToken="+(local!=null&&local.sameToken)+" activeOwnPackage="+active.own
                    +" ownWindow="+(exact?active.ownId:-1)+active.system.receipt();
        }
    }
    static Snapshot observe(Instrumentation inst,Activity host,View hud){
        Local before=local(host,hud);Active a=active(inst,host);Local after=local(host,hud);
        boolean exact=before!=null&&before.owner&&before.focus&&before.same(after)&&after.owner&&after.focus
                &&a.own&&a.fresh&&a.visible&&a.defined&&before.decorId==a.ownId
                &&!a.bounds.isEmpty()&&before.decorBounds.contains(a.bounds);
        return new Snapshot(before,a,exact);
    }
    static Bitmap capture(Instrumentation inst,Activity host,View hud,Snapshot first){
        if(!first.exact)return null;
        Snapshot before=observe(inst,host,hud);
        if(!before.exact||!first.local.same(before.local)||first.active.ownId!=before.active.ownId)return null;
        Bitmap frame=FailureWindowWitness.frame(()->inst.getUiAutomation().takeScreenshot());
        if(frame==null)return null;
        Snapshot after=observe(inst,host,hud);
        if(after.exact&&before.local.same(after.local)&&before.active.ownId==after.active.ownId)return frame;
        frame.recycle();return null;
    }
}
