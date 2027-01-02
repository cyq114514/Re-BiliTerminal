package com.RobinNotBad.BiliClient.activity.music;

import android.app.Activity;
import android.app.Instrumentation;
import android.app.UiAutomation;
import android.accessibilityservice.AccessibilityServiceInfo;
import android.content.Context;
import android.content.Intent;
import android.graphics.Rect;
import android.os.Build;
import android.os.Bundle;
import android.os.IBinder;
import android.os.SystemClock;
import android.util.DisplayMetrics;
import android.view.Gravity;
import android.view.View;
import android.view.WindowManager;
import android.view.accessibility.AccessibilityNodeInfo;
import android.view.accessibility.AccessibilityWindowInfo;
import android.widget.TextView;
import androidx.appcompat.app.AppCompatActivity;
import com.RobinNotBad.BiliClient.ui.FailureWindowWitness;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

/** Inert Activity substitution in the isolated API28 round fixture process ONLY.
 * No hidden API invocation, settings/permission changes, media warm-up or business UI. */
@androidx.test.filters.SdkSuppress(minSdkVersion = 28)
public final class Api28MusicWarningProbe {
    public static final String EXTRA="com.RobinNotBad.BiliClient.test.API28_MUSIC_WARNING_PROBE";
    private static final String MARKER="RE-BILI CI PROBE";
    private static final long FOCUS_MS=4500,RETIRE_MS=2500;
    private static final Rect SCREEN=new Rect(0,0,240,240);

    // Existing test Instrumentation.newActivity supplies this for one explicit intent only.
    // Use normal AppCompat lifecycle so naturally used framework APIs are not forced/suppressed.
    public static final class ProbeActivity extends AppCompatActivity {
        @Override protected void onCreate(Bundle saved){
            super.onCreate(saved);
            TextView marker=new TextView(this);marker.setText(MARKER);marker.setTextSize(14);
            marker.setGravity(Gravity.CENTER);setContentView(marker);
        }
    }

    public static final class Receipt {
        final int pid,probeWindow,dialogWindow;final ProbeActivity probe;final View decor;final IBinder token;
        final boolean acknowledged;
        Receipt(int pid,ProbeActivity p,Local owner,int dialog,boolean acknowledged){
            this.pid=pid;probe=p;probeWindow=owner.id;decor=owner.decor;token=owner.token;
            dialogWindow=dialog;this.acknowledged=acknowledged;
        }
        void verifySubject(Instrumentation inst,MusicDeviceAcceptance.FixturePage subject,boolean priorPrefsSame){
            boolean[] ready={false,false};
            inst.runOnMainSync(()->{
                ready[0]=probe.isDestroyed()&&!decor.isAttachedToWindow()&&decor.getWindowToken()==null;
                ready[1]=subject!=null&&subject.fixtureResumed&&!subject.isFinishing()&&!subject.isDestroyed()
                        &&subject.getWindow().getDecorView()!=decor&&subject.getWindow().getDecorView().isAttachedToWindow()
                        &&subject.getWindow().getDecorView().getWindowToken()!=null
                        &&subject.getWindow().getDecorView().getWindowToken()!=token&&profile(subject,288);
            });
            require(Api28WarningProbePolicy.target(pid,android.os.Process.myPid(),probe,subject,ready[0],ready[1],priorPrefsSame),
                    "API28 probe/subject process, retirement or physical/high-DPI profile changed");
            android.util.Log.i("AU-QA","API28_WARNING_PROBE_SUBJECT pid="+pid+" probeWindow="+probeWindow
                    +" subject="+System.identityHashCode(subject)+" native=240x240@160 appDpi=288 priorProbeRetired=true");
        }
    }

    private static void require(boolean ok,String reason){if(!ok)throw new AssertionError(reason);}
    private static boolean profile(Activity activity,int dpi){
        DisplayMetrics physical=new DisplayMetrics();activity.getWindowManager().getDefaultDisplay().getRealMetrics(physical);
        return Api28WarningProbePolicy.geometry(physical.widthPixels,physical.heightPixels,physical.densityDpi,
                activity.getResources().getDisplayMetrics().densityDpi,
                activity.getResources().getConfiguration().densityDpi,dpi);
    }
    private static final class Local {
        View decor;IBinder token;int id=-1;boolean valid,focus;final Rect decorBounds=new Rect();
        boolean same(Local other){return valid&&other!=null&&other.valid&&decor==other.decor&&token==other.token
                &&id==other.id&&decorBounds.equals(other.decorBounds);}
    }
    private static Local local(Instrumentation inst,ProbeActivity owner,FailureWindowWitness.Registry resumed){
        Local l=new Local();
        inst.runOnMainSync(()->{
            l.decor=owner.getWindow().getDecorView();l.token=l.decor.getWindowToken();
            l.focus=owner.hasWindowFocus()&&l.decor.hasWindowFocus();
            int[] xy=new int[2];l.decor.getLocationOnScreen(xy);
            l.decorBounds.set(xy[0],xy[1],xy[0]+l.decor.getWidth(),xy[1]+l.decor.getHeight());
            AccessibilityNodeInfo n=l.decor.createAccessibilityNodeInfo();
            if(n!=null)try{l.id=n.getWindowId();}finally{n.recycle();}
            l.valid=resumed.resumed(owner)&&!owner.isDestroyed()&&!owner.isFinishing()
                    &&l.decor.isAttachedToWindow()&&l.decor.isShown()&&l.token!=null
                    &&Api28WarningProbePolicy.defined(l.id)&&!l.decorBounds.isEmpty()&&SCREEN.contains(l.decorBounds)&&profile(owner,160);
        });
        return l;
    }

    private static boolean samePackage(AccessibilityNodeInfo n){
        return n.getPackageName()!=null&&Api28WarningProbePolicy.TARGET.contentEquals(n.getPackageName());
    }
    private static boolean visibleIn(AccessibilityNodeInfo n,int window,Rect within){
        Rect b=new Rect();n.getBoundsInScreen(b);
        return n.getWindowId()==window&&samePackage(n)&&n.isVisibleToUser()&&!b.isEmpty()
                &&within.contains(b)&&SCREEN.contains(b);
    }

    private static final class Observation implements AutoCloseable {
        Local local;int rootId=-1;boolean own,warning,modalObserved,foreignModal;AccessibilityNodeInfo button;
        @Override public void close(){if(button!=null)button.recycle();}
    }

    private static boolean uniqueText(AccessibilityNodeInfo root,String resource,String expected,int id,Rect bounds,boolean message){
        List<AccessibilityNodeInfo> nodes=root.findAccessibilityNodeInfosByViewId(resource);
        if(nodes==null)return false;
        try{
            if(nodes.size()!=1)return false;
            AccessibilityNodeInfo n=nodes.get(0);
            return n.refresh()&&visibleIn(n,id,bounds)&&(message?Api28WarningProbePolicy.exactMessage(n.getText())
                    :Api28WarningProbePolicy.exactLabel(n.getText(),expected));
        }finally{for(AccessibilityNodeInfo n:nodes)n.recycle();}
    }
    private static boolean ownMarker(AccessibilityNodeInfo root,int id,Rect bounds){
        List<AccessibilityNodeInfo> nodes=root.findAccessibilityNodeInfosByText(MARKER);
        if(nodes==null)return false;
        try{
            int count=0;
            for(AccessibilityNodeInfo n:nodes)if(n.refresh()&&visibleIn(n,id,bounds)
                    &&MARKER.contentEquals(n.getText()==null?"":n.getText()))count++;
            return count==1;
        }finally{for(AccessibilityNodeInfo n:nodes)n.recycle();}
    }
    private static Observation observe(Instrumentation inst,ProbeActivity probe,FailureWindowWitness.Registry resumed,int oldDialog){
        Observation o=new Observation();o.local=local(inst,probe,resumed);
        if(!o.local.valid)return o;
        UiAutomation automation=inst.getUiAutomation();
        AccessibilityNodeInfo root=automation.getRootInActiveWindow();
        List<AccessibilityWindowInfo> windows=null;AccessibilityWindowInfo actual=null;
        if(root==null)return o;
        try{
            boolean refreshed=root.refresh();boolean fresh=refreshed&&samePackage(root)&&root.isVisibleToUser();
            o.rootId=root.getWindowId();Rect rootBounds=new Rect();root.getBoundsInScreen(rootBounds);
            actual=root.getWindow();if(actual==null)return o;
            Rect actualBounds=new Rect();actual.getBoundsInScreen(actualBounds);
            boolean positive=refreshed&&Api28WarningProbePolicy.defined(o.rootId)&&actual.getId()==o.rootId
                    &&actual.isActive()&&actual.isFocused()&&!actualBounds.isEmpty();
            o.modalObserved=positive&&o.rootId!=o.local.id;
            o.foreignModal=positive&&(actual.getType()!=AccessibilityWindowInfo.TYPE_APPLICATION
                    ||root.getPackageName()!=null&&!samePackage(root));
            windows=automation.getWindows();if(windows==null||windows.isEmpty())return o;
            int active=0,focused=0,match=0,ownerMatches=0;boolean ownerExact=false,known=true,oldAbsent=true;
            Set<Integer> ids=new HashSet<>();
            for(AccessibilityWindowInfo w:windows){
                int id=w.getId();if(id==oldDialog)oldAbsent=false;
                if(w.isActive())active++;if(w.isFocused())focused++;
                Rect listed=new Rect();w.getBoundsInScreen(listed);
                if(id==o.rootId&&w.getType()==AccessibilityWindowInfo.TYPE_APPLICATION&&w.isActive()&&w.isFocused()
                        &&actualBounds.equals(listed))match++;
                if(id==o.local.id){
                    ownerMatches++;
                    ownerExact=w.getType()==AccessibilityWindowInfo.TYPE_APPLICATION&&listed.equals(o.local.decorBounds)
                            &&(o.rootId==o.local.id?w.isActive()&&w.isFocused():!w.isActive()&&!w.isFocused());
                }
                if(!Api28WarningProbePolicy.defined(id)||!ids.add(id)||w.getType()!=AccessibilityWindowInfo.TYPE_APPLICATION
                        ||(id!=o.local.id&&id!=o.rootId))known=false;
            }
            boolean registry=Api28WarningProbePolicy.registry(o.local.id,o.rootId,actual.getId(),actual.getType(),
                    active,focused,match,ownerMatches,windows.size(),ownerExact,known,fresh,!rootBounds.isEmpty()&&SCREEN.contains(actualBounds)
                    &&actualBounds.contains(rootBounds)&&actual.isActive()&&actual.isFocused());
            Local current=local(inst,probe,resumed);
            if(!registry||!o.local.same(current)||o.local.focus!=current.focus)return o;
            if(o.rootId==o.local.id){
                o.own=Api28WarningProbePolicy.settled(o.local.id,o.rootId,o.local.focus,registry,
                        ownMarker(root,o.rootId,actualBounds),oldAbsent);
                return o;
            }
            if(o.local.focus)return o;
            String title=inst.getTargetContext().getApplicationInfo().loadLabel(inst.getTargetContext().getPackageManager()).toString();
            boolean titleOk=uniqueText(root,"android:id/alertTitle",title,o.rootId,actualBounds,false);
            boolean messageOk=uniqueText(root,"android:id/message",Api28WarningProbePolicy.MESSAGE,o.rootId,actualBounds,true);
            List<AccessibilityNodeInfo> buttons=root.findAccessibilityNodeInfosByViewId("android:id/button1");
            if(buttons==null)return o;
            AccessibilityNodeInfo found=null;
            try{
                if(buttons.size()==1){
                    AccessibilityNodeInfo b=buttons.get(0);
                    if(b.refresh()&&"android:id/button1".equals(b.getViewIdResourceName())
                            &&visibleIn(b,o.rootId,actualBounds)&&b.isEnabled()&&b.isClickable()
                            &&(b.getActions()&AccessibilityNodeInfo.ACTION_CLICK)!=0
                            &&Api28WarningProbePolicy.exactOk(b.getText(),inst.getTargetContext().getString(android.R.string.ok)))
                        found=AccessibilityNodeInfo.obtain(b);
                }
            }finally{for(AccessibilityNodeInfo n:buttons)n.recycle();}
            o.warning=titleOk&&messageOk&&found!=null;
            if(o.warning)o.button=found;else if(found!=null)found.recycle();
            return o;
        }finally{
            if(windows!=null)for(AccessibilityWindowInfo w:windows)w.recycle();
            if(actual!=null)actual.recycle();root.recycle();
        }
    }

    // Re-read the actual active root and the exact message/title/button immediately
    // before the only click. No coordinate fallback, invisible/foreign control or stale root.
    private static boolean confirmClick(Instrumentation inst,ProbeActivity probe,FailureWindowWitness.Registry resumed,Observation prior){
        Local current=local(inst,probe,resumed);
        if(!prior.local.same(current)||current.focus)return false;
        AccessibilityNodeInfo root=inst.getUiAutomation().getRootInActiveWindow();if(root==null)return false;
        AccessibilityWindowInfo window=null;List<AccessibilityWindowInfo> windows=null;
        try{
            if(!root.refresh())return false;
            window=root.getWindow();if(window==null)return false;
            int rootId=root.getWindowId();
            boolean positive=Api28WarningProbePolicy.defined(rootId)&&window.getId()==rootId&&window.isActive()&&window.isFocused();
            if(positive&&(window.getType()!=AccessibilityWindowInfo.TYPE_APPLICATION
                    ||root.getPackageName()!=null&&!samePackage(root)
                    ||rootId!=prior.rootId&&rootId!=current.id))
                throw new AssertionError("API28 probe observed different/foreign modal during click confirmation");
            if(!samePackage(root)||!root.isVisibleToUser()||rootId!=prior.rootId||window.getId()!=rootId
                    ||window.getType()!=AccessibilityWindowInfo.TYPE_APPLICATION||!window.isActive()||!window.isFocused())return false;
            Rect bounds=new Rect(),rootBounds=new Rect();window.getBoundsInScreen(bounds);root.getBoundsInScreen(rootBounds);
            if(bounds.isEmpty()||!SCREEN.contains(bounds)||rootBounds.isEmpty()||!bounds.contains(rootBounds))return false;
            windows=inst.getUiAutomation().getWindows();
            if(windows==null||windows.isEmpty())return false;
            int active=0,focused=0,match=0,ownerMatches=0;boolean known=true,ownerExact=false;Set<Integer> ids=new HashSet<>();
            for(AccessibilityWindowInfo w:windows){
                int id=w.getId();Rect listed=new Rect();w.getBoundsInScreen(listed);
                if(w.isActive())active++;if(w.isFocused())focused++;
                if(id==prior.rootId&&w.getType()==AccessibilityWindowInfo.TYPE_APPLICATION&&w.isActive()&&w.isFocused()
                        &&bounds.equals(listed))match++;
                if(id==current.id){
                    ownerMatches++;ownerExact=w.getType()==AccessibilityWindowInfo.TYPE_APPLICATION
                            &&listed.equals(current.decorBounds)&&!w.isActive()&&!w.isFocused();
                }
                if(!Api28WarningProbePolicy.defined(id)||!ids.add(id)||w.getType()!=AccessibilityWindowInfo.TYPE_APPLICATION
                        ||(id!=current.id&&id!=prior.rootId))known=false;
            }
            if(!Api28WarningProbePolicy.registry(current.id,prior.rootId,window.getId(),window.getType(),
                    active,focused,match,ownerMatches,windows.size(),ownerExact,known,true,true))return false;
            String title=inst.getTargetContext().getApplicationInfo().loadLabel(inst.getTargetContext().getPackageManager()).toString();
            if(!uniqueText(root,"android:id/alertTitle",title,prior.rootId,bounds,false)
                    ||!uniqueText(root,"android:id/message",Api28WarningProbePolicy.MESSAGE,prior.rootId,bounds,true))return false;
            List<AccessibilityNodeInfo> buttons=root.findAccessibilityNodeInfosByViewId("android:id/button1");
            if(buttons==null)return false;
            try{
                if(buttons.size()!=1||prior.button==null)return false;
                AccessibilityNodeInfo b=buttons.get(0);
                if(!b.refresh()||!b.equals(prior.button)||!"android:id/button1".equals(b.getViewIdResourceName())
                        ||!visibleIn(b,prior.rootId,bounds)||!b.isEnabled()||!b.isClickable()
                        ||(b.getActions()&AccessibilityNodeInfo.ACTION_CLICK)==0
                        ||!Api28WarningProbePolicy.exactOk(b.getText(),inst.getTargetContext().getString(android.R.string.ok)))return false;
                Local again=local(inst,probe,resumed);if(!current.same(again)||again.focus)return false;
                AccessibilityNodeInfo freshButton=AccessibilityNodeInfo.obtain(b);
                prior.button.recycle();prior.button=freshButton;return true;
            }finally{for(AccessibilityNodeInfo n:buttons)n.recycle();}
        }finally{
            if(windows!=null)for(AccessibilityWindowInfo w:windows)w.recycle();
            if(window!=null)window.recycle();root.recycle();
        }
    }

    private static int observedModal(int observed,Observation now){
        if(now.foreignModal)throw new AssertionError("API28 probe observed foreign/non-application modal");
        if(!now.modalObserved)return observed;
        require(Api28WarningProbePolicy.sameObservedModal(observed,now.rootId,false),"API28 probe observed different modal");
        return now.rootId;
    }

    private static boolean retired(Instrumentation inst,ProbeActivity probe,Local owner,int dialog){
        boolean[] flags={false,false};
        inst.runOnMainSync(()->{flags[0]=probe.isDestroyed();flags[1]=!owner.decor.isAttachedToWindow()&&owner.decor.getWindowToken()==null;});
        List<AccessibilityWindowInfo> windows=inst.getUiAutomation().getWindows();boolean known=windows!=null&&!windows.isEmpty(),absent=true;
        Set<Integer> ids=new HashSet<>();
        if(windows!=null)try{for(AccessibilityWindowInfo w:windows){
            int id=w.getId();known&=Api28WarningProbePolicy.defined(id)&&ids.add(id);
            absent&=id!=owner.id&&id!=dialog;
        }}finally{for(AccessibilityWindowInfo w:windows)w.recycle();}
        return Api28WarningProbePolicy.retired(owner.id,dialog,flags[0],flags[1],known,absent);
    }

    static Receipt run(Instrumentation inst){
        Context ctx=inst.getTargetContext();int pid=android.os.Process.myPid();
        require(Api28WarningProbePolicy.scope(Build.VERSION.SDK_INT,ctx.getPackageName(),
                (ctx.getApplicationInfo().flags&android.content.pm.ApplicationInfo.FLAG_DEBUGGABLE)!=0,Build.HARDWARE,true),
                "API28 warning probe requires isolated target debug AVD");
        DisplayMetrics display=new DisplayMetrics();((WindowManager)ctx.getSystemService(Context.WINDOW_SERVICE)).getDefaultDisplay().getRealMetrics(display);
        require(display.widthPixels==240&&display.heightPixels==240&&display.densityDpi==160,"API28 probe native geometry mismatch");
        UiAutomation automation=inst.getUiAutomation();AccessibilityServiceInfo info=automation.getServiceInfo();
        require(info!=null,"API28 probe observer unavailable");
        int prior=info.flags,flags=AccessibilityServiceInfo.FLAG_RETRIEVE_INTERACTIVE_WINDOWS|AccessibilityServiceInfo.FLAG_REPORT_VIEW_IDS;
        ProbeActivity probe=null;
        try(FailureWindowWitness.Registry resumed=new FailureWindowWitness.Registry(inst)){
            info.flags=prior|flags;automation.setServiceInfo(info);
            require(automation.getServiceInfo()!=null&&(automation.getServiceInfo().flags&flags)==flags,"API28 probe observer unavailable");
            Activity launched=inst.startActivitySync(new Intent(ctx,MusicPlayerActivity.class)
                    .putExtra(EXTRA,true).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK));
            require(launched instanceof ProbeActivity,"API28 probe did not create inert test Activity");
            probe=(ProbeActivity)launched;final ProbeActivity owner=probe;
            require(profile(owner,160),"API28 probe not at actual unscaled app density");
            long until=SystemClock.elapsedRealtime()+FOCUS_MS;Local previousOwn=null,settled=null;
            boolean attempted=false;int dialog=-1,seenModal=-1;
            while(SystemClock.elapsedRealtime()<until){
                try(Observation first=observe(inst,owner,resumed,dialog)){
                    seenModal=observedModal(seenModal,first);
                    if(first.own){
                        require(Api28WarningProbePolicy.modalResolved(seenModal,dialog,attempted),
                                "API28 probe unknown modal disappeared without exact acknowledgement");
                        if(first.local.same(previousOwn)){settled=first.local;break;}
                        previousOwn=first.local;
                    }else{
                        previousOwn=null;
                        if(first.warning&&!attempted){
                            try(Observation second=observe(inst,owner,resumed,dialog)){
                                seenModal=observedModal(seenModal,second);
                                Local current=local(inst,owner,resumed);
                                boolean same=first.rootId==second.rootId&&first.local.same(second.local)
                                        &&first.button!=null&&first.button.equals(second.button)
                                        &&second.local.same(current)&&!current.focus;
                                if(same&&second.warning&&confirmClick(inst,owner,resumed,second)
                                        &&Api28WarningProbePolicy.warning(second.local.id,second.rootId,second.local.focus,
                                        true,true,true,true,same,attempted,SystemClock.elapsedRealtime(),until)){
                                    attempted=true;dialog=second.rootId;
                                    require(second.button.performAction(AccessibilityNodeInfo.ACTION_CLICK),
                                            "exact API28 debug warning action rejected");
                                }
                            }
                        }
                    }
                }
                SystemClock.sleep(100);
            }
            require(settled!=null&&SystemClock.elapsedRealtime()<until,"API28 probe exact warning/owned focus not verified");
            require(pid==android.os.Process.myPid(),"API28 probe PID changed");
            Local proof=settled;
            inst.runOnMainSync(owner::finish);
            long retirementUntil=SystemClock.elapsedRealtime()+RETIRE_MS;boolean gone=false;
            while(SystemClock.elapsedRealtime()<retirementUntil){
                if(retired(inst,owner,proof,dialog)){gone=true;break;}
                SystemClock.sleep(100);
            }
            require(gone&&SystemClock.elapsedRealtime()<retirementUntil,"API28 probe exact window did not retire");
            android.util.Log.i("AU-QA","API28_WARNING_PROBE pid="+pid+" probe="+System.identityHashCode(owner)
                    +" ownWindow="+proof.id+" warningWindow="+dialog+" native=240x240@160 appDpi=160 "
                    +(attempted?"ACK_EXACT":"NOT_PRESENT")+" ownedFocusTwice=true retired=true");
            return new Receipt(pid,owner,proof,dialog,attempted);
        }finally{
            if(probe!=null){ProbeActivity owner=probe;inst.runOnMainSync(()->{if(!owner.isFinishing()&&!owner.isDestroyed())owner.finish();});}
            info.flags=prior;automation.setServiceInfo(info);
            require(automation.getServiceInfo()!=null&&automation.getServiceInfo().flags==prior,"API28 probe observer flags not restored");
        }
    }
}
