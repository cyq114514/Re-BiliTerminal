package com.RobinNotBad.BiliClient.ui;

import android.app.Activity;
import android.app.Instrumentation;
import android.app.UiAutomation;
import android.graphics.Bitmap;
import android.graphics.Rect;
import android.graphics.Canvas;
import android.graphics.drawable.Drawable;
import android.os.Build;
import android.os.Looper;
import android.os.Handler;
import android.os.IBinder;
import android.os.ResultReceiver;
import android.os.Bundle;
import android.os.SystemClock;
import android.view.InputDevice;
import android.view.MotionEvent;
import android.view.View;
import android.view.ViewGroup;
import android.view.accessibility.AccessibilityNodeInfo;
import android.widget.CompoundButton;
import android.widget.EditText;
import android.widget.ScrollView;
import android.widget.TextView;
import android.view.inputmethod.InputMethodManager;
import com.RobinNotBad.BiliClient.hiwear.HiwearConsentCheckBox;
import com.RobinNotBad.BiliClient.activity.announcement.HiwearAnnouncementActivity;
import com.RobinNotBad.BiliClient.util.ScreenProfile;
import com.RobinNotBad.BiliClient.R;

/** Test-only bridge to the existing complete per-glyph, real compositor and physical circle
 * evidence. No product input hook, screenshot surrogate, view.draw screenshot or direct click. */
public final class HiwearAccountVisualEvidence {
    private final Instrumentation runner;
    public HiwearAccountVisualEvidence(Instrumentation runner){this.runner=runner;}
    private void main(Runnable r){if(Looper.myLooper()==Looper.getMainLooper())r.run();else runner.runOnMainSync(r);}
    private static void require(boolean ok,String message){if(!ok)throw new AssertionError(message);}

    // Fixed, bounded diagnostic channel. It holds geometry/identities only, never
    // typed text, cookie values, URLs or accessibility text. Not an acceptance receipt.
    private final java.util.ArrayDeque<String> trace=new java.util.ArrayDeque<>();
    private String stage="start",lastOwner="";
    private boolean failedCaptured;
    private Activity lastEditorOwner;
    private EditText lastEditor;
    private IBinder lastEditorToken;
    private int lastEditorWindow=-1;
    // Only set after a fresh API21 same-owner invisible active-root observation
    // is independently replaced by two actually visible exact registry roots.
    private Activity legacyRegistryActivity;
    private int legacyRegistryOwner=-1;
    // API30 Wear manual attachment only. The pinned actual decor and Binder
    // survive the whole physical reveal/tap, never a different window or stage.
    private ManualOwner manualPin;
    private int manualRegistryAttempts,manualRegistryAccepted,manualRegistryFailed;
    private String manualRejection;
    // Last rejected same-owner registry pair; retain only existing samples.
    private PointerWindow manualFirstFocus,manualSecondFocus;
    private boolean enteredAccount;
    private int outgoingWindow=-1;
    private Object returnBaseline; // API30-only diagnostic, never an acceptance token
    private boolean returnBaselineTried;
    public void rememberOutgoingWindow(int id){outgoingWindow=id;}
    // One early, already verified account glyph stage, before any credentials.
    // Do not insert a query, sleep or change between the original BACK witness
    // and BACK. The existing exact outgoing window ID later must match this one.
    public void captureReturnBaseline(Activity account,int owner,String tag){
        try{
            if(returnBaselineTried||!returnProbeScope(account,tag)||!"shot-remember".equals(stage)||
                    !"com.RobinNotBad.BiliClient.hiwear.HiwearAccountActivity".equals(account.getClass().getName()))return;
            returnBaselineTried=true;
            ManualOwner before=manualDecor(account,owner);
            if(before==null)return;
            Object data=Api30Return.baseline(runner.getUiAutomation(),owner);
            if(sameManualOwner(before,manualDecor(account,owner)))returnBaseline=data;
        }catch(Throwable ignored){/* diagnostics must not change acceptance */}
    }
    private boolean returnProbeScope(Activity a,String tag){
        return Build.VERSION.SDK_INT==30&&"square-100".equals(tag)&&a!=null&&
                com.RobinNotBad.BiliClient.BuildConfig.DEBUG&&
                "com.RobinNotBad.BiliClient.re.test".equals(a.getPackageName())&&
                ("goldfish".equals(Build.HARDWARE)||"ranchu".equals(Build.HARDWARE))&&
                a.getPackageManager().hasSystemFeature("android.hardware.type.watch");
    }
    @androidx.annotation.RequiresApi(30)
    private static final class Api30Return {
        static Object baseline(UiAutomation u,int owner){return HiwearReturnWindowProbe.baseline(u,owner);}
        static Object observe(UiAutomation u,Object data,int outgoing,int current,int w,int h,Rect target){
            return HiwearReturnWindowProbe.observe(u,(HiwearReturnWindowProbe.Baseline)data,outgoing,current,w,h,target);
        }
        static String receipt(Object observation,Rect button,boolean stable){
            return ((HiwearReturnWindowProbe.Observation)observation).receipt(button,stable);
        }
        static String unknown(Object data){
            return HiwearReturnWindowProbe.unavailable((HiwearReturnWindowProbe.Baseline)data).receipt(new Rect(),false);
        }
    }
    private Rect returnTarget(Activity a,View target,ManualOwner expected,int width,int height){
        if(!sameManualOwner(expected,manualDecor(a,expected.window)))return null;
        Rect[] box={null};
        main(()->{
            Rect r=new Rect();
            if(target!=null&&target.isAttachedToWindow()&&target.getRootView()==expected.decor&&
                    OfflineFeedDeviceEvidence.screenBounds(target,r)&&!r.isEmpty()&&new Rect(0,0,width,height).contains(r))box[0]=r;
        });
        return box[0];
    }
    private void returnWindowProbe(Activity a,View target,ManualOwner expected,int outgoing,int width,int height){
        String receipt;
        try{
            Rect before=returnTarget(a,target,expected,width,height);
            if(before==null)receipt=Api30Return.unknown(returnBaseline);
            else{
                Object o=Api30Return.observe(runner.getUiAutomation(),returnBaseline,outgoing,expected.window,width,height,before);
                Rect after=returnTarget(a,target,expected,width,height);
                receipt=Api30Return.receipt(o,before,before.equals(after));
            }
        }catch(Throwable unavailable){receipt=Api30Return.unknown(returnBaseline);}
        note("manual-return-window-probe "+receipt);
    }
    public void stage(String stage){
        if("account-entry-ready".equals(stage)){if(enteredAccount)returnBaseline=null;enteredAccount=true;}
        if(!this.stage.equals(stage)){
            manualPin=null;manualRejection=null;
            manualFirstFocus=manualSecondFocus=null;
            manualRegistryAttempts=manualRegistryAccepted=manualRegistryFailed=0;
        }
        this.stage=stage;
        note("phase "+stage);
        if(Build.VERSION.SDK_INT==21 && stage.matches("[a-z0-9-]{1,48}"))
            android.util.Log.i("HiWearPhase","phase="+stage);
    }
    public void backupDiagnostic(String diagnostic){note("backup-diagnostic "+diagnostic);}
    public void fixtureInputDiagnostic(String stage,int id,int length,boolean retained){
        // Fixed operation identity, lengths and boolean only; no typed values.
        note("fixture-input phase="+stage+" resource="+id+" length="+length+" retained="+retained);
    }
    public void exportDiagnostic(String diagnostic){note("export-diagnostic "+diagnostic);}
    public void entryViewport(Rect old,Rect now,boolean nonEditor){note("entry-window expected="+old.toShortString()+" actual="+now.toShortString()+" nonEditor="+nonEditor);}
    private void note(String line){
        if(trace.size()>=72)trace.removeFirst();
        trace.addLast(SystemClock.uptimeMillis()+" "+stage+" "+line);
    }
    private void ownerNote(String line){if(!lastOwner.equals(line)){lastOwner=line;note(line);}}
    private String geometry(Activity a,View target,int scrollId){
        String[] result={""};main(()->{
            View decor=a.getWindow().getDecorView(),focus=a.getCurrentFocus(),scroll=a.findViewById(scrollId);
            Rect frame=new Rect(),visible=new Rect(),shown=new Rect();decor.getWindowVisibleDisplayFrame(frame);
            OfflineFeedDeviceEvidence.screenBounds(scroll,visible);
            if(target!=null)OfflineFeedDeviceEvidence.screenBounds(target,shown);
            int[] loc=new int[2],pos=new int[2];if(scroll!=null)scroll.getLocationOnScreen(loc);if(target!=null)target.getLocationOnScreen(pos);
            Surface surf=new Surface(a,scrollId);
            Rect gestures=OfflineFeedDeviceEvidence.gestureArea(a,scrollId);
            int slop=android.view.ViewConfiguration.get(a).getScaledTouchSlop();
            int before=scroll==null?-1:scroll.getScrollY();
            result[0]="activity="+a.getClass().getSimpleName()+" owner="+System.identityHashCode(a)+
                    " focused="+a.hasWindowFocus()+" attached="+decor.isAttachedToWindow()+" shown="+decor.isShown()+
                    " finishing="+a.isFinishing()+" destroyed="+a.isDestroyed()+" real="+surf.w+"x"+surf.h+
                    " logical="+surf.logicalRound+" native="+surf.nativeRound+" window="+frame.toShortString()+
                    " surface="+surf.viewport.toShortString()+" gesture="+gestures.toShortString()+" slop="+slop+
                    " focus="+(focus==null?"none":focus.getClass().getSimpleName()+":"+focus.getId())+
                    " editor="+(focus instanceof EditText)+" softMode="+a.getWindow().getAttributes().softInputMode+
                    " scroll="+(scroll==null?"none":loc[0]+","+loc[1]+":"+scroll.getWidth()+"x"+scroll.getHeight()+
                      " measured="+scroll.getMeasuredWidth()+"x"+scroll.getMeasuredHeight()+" y="+before+
                      " bounds="+visible.toShortString()+" pad="+scroll.getPaddingLeft()+","+scroll.getPaddingTop()+","+scroll.getPaddingRight()+","+scroll.getPaddingBottom()+
                      " clip="+(Build.VERSION.SDK_INT>=21&&scroll instanceof ScrollView?Boolean.toString(Api21.clip((ScrollView)scroll)):"unavailable-api") +
                      " canUp="+scroll.canScrollVertically(-1)+" canDown="+scroll.canScrollVertically(1))+
                    " target="+(target==null?"none":target.getId()+":"+target.getClass().getSimpleName()+
                      " bounds="+shown.toShortString()+" pos="+pos[0]+","+pos[1]+" size="+target.getWidth()+"x"+target.getHeight()+
                      " attached="+target.isAttachedToWindow()+" shown="+target.isShown());
        });return result[0];
    }
    public void failure(Activity a,View target,int scrollId,String tag,Throwable error) {
        // Preserve the first error and its still-attached state; later density restoration
        // or teardown may not replace the failure PNG/trace. The calling test is a clean
        // signed-out emulator fixture with fake inputs, never a real account or document.
        if(failedCaptured)return;failedCaptured=true;
        note("first-failure "+error.getClass().getSimpleName());
        ManualOwner rejectedOwner=null;int rejectedOutgoing=-1,rejectedWidth=0,rejectedHeight=0;
        if("tap-notice-attachment".equals(stage)&&manualRegistryAttempts>0)
            note("manual-registry attempts="+manualRegistryAttempts+
                    " accepted="+manualRegistryAccepted+" failed="+manualRegistryFailed);
        if("tap-notice-attachment".equals(stage)&&manualRejection!=null)
            note("manual-last-rejection "+(enteredAccount?"return":"initial")+" "+manualRejection);
        if("tap-notice-attachment".equals(stage)&&"root-or-focus".equals(manualRejection)){
            // Red-only retained samples. No new owner query or screenshot, and
            // a diagnostic failure cannot replace the original assertion.
            try{
                String first=manualFocusFields(manualFirstFocus),second=manualFocusFields(manualSecondFocus);
                if(first!=null&&second!=null&&(!manualFirstFocus.exact||!manualSecondFocus.exact))
                    note("manual-root-focus first="+first+" second="+second);
                // Compare only the retained rejected pair, before any later diagnostic
                // window lookups. This is not proof of opacity or a missing root.
                if(enteredAccount&&manualPin!=null&&manualNoticeStage(a)&&
                        "1,1,true,true,false".equals(first)&&first.equals(second)){
                    android.util.DisplayMetrics dm=new android.util.DisplayMetrics();
                    a.getWindowManager().getDefaultDisplay().getRealMetrics(dm);
                    String witness=returnIdentity(outgoingWindow,manualPin.window,dm.widthPixels,dm.heightPixels,
                            manualFirstFocus.geometry,manualSecondFocus.geometry);
                    if(witness!=null)note("manual-return-identity "+witness);
                    if("account-above".equals(witness)&&manualRegistryAttempts>0&&manualRegistryAccepted==0&&
                            manualRegistryFailed==manualRegistryAttempts&&returnProbeScope(a,tag)&&error instanceof AssertionError){
                        rejectedOwner=manualPin;rejectedOutgoing=outgoingWindow;rejectedWidth=dm.widthPixels;rejectedHeight=dm.heightPixels;
                    }
                }
            }catch(Throwable unavailable){/* leave the original failure intact */}
        }
        for (StackTraceElement frame : error.getStackTrace()) {
            if (frame.getClassName().endsWith(".HiwearAccountUiContract") && frame.getLineNumber() > 0)
                note("contract-line " + frame.getLineNumber());
        }
        java.io.File out=new java.io.File(runner.getTargetContext().getFilesDir(),"hiwear-account");
        try{
            if(!out.isDirectory()&&!out.mkdirs())throw new java.io.IOException("diagnostic directory");
            if(a!=null){
                try{note(geometry(a,target,scrollId));}catch(Throwable unavailable){
                    error.addSuppressed(unavailable);note("geometry-error "+unavailable.getClass().getSimpleName());
                }
                int exact=-1;
                try{exact=ownedWindow(a);}catch(Throwable unavailable){
                    error.addSuppressed(unavailable);note("active-owner-error "+unavailable.getClass().getSimpleName());
                }
                try{int decor=decorWindow(a);
                    note("failure-owner exact="+exact+" decor="+decor);
                    // Decor focus is checked before AND after actual compositor acquisition.
                    // Unconfirmed accessibility ownership is labelled diagnostic-only,
                    // never accepted as a painted/tapped control or proof frame.
                    if(decor>=0){
                        Bitmap image=OfflineFeedDeviceEvidence.capture(runner,a);
                        if(image!=null)try {
                            if(decorWindow(a)==decor){
                                java.io.ByteArrayOutputStream bytes=new java.io.ByteArrayOutputStream();
                                if(image.compress(Bitmap.CompressFormat.PNG,100,bytes)){
                                    try(java.io.FileOutputStream f=new java.io.FileOutputStream(new java.io.File(out,"hiwear-account-"+tag+"-first-failure.png.b64"))){
                                        f.write(android.util.Base64.encode(bytes.toByteArray(),android.util.Base64.NO_WRAP));
                                    }
                                    note("diagnostic-compositor="+image.getWidth()+"x"+image.getHeight()+" exactBefore="+exact+" exactAfter="+ownedWindow(a));
                                }
                            }else note("diagnostic-compositor discarded: decor changed");
                        }finally{image.recycle();}
                    }else note("diagnostic-compositor unavailable: no focused attached local decor");
                }catch(Throwable unavailable){error.addSuppressed(unavailable);note("diagnostic-error "+unavailable.getClass().getSimpleName());}
            }else note("no activity reference");
        }catch(Throwable unavailable){error.addSuppressed(unavailable);}
        finally{
            // Original failure trace and compositor attempt already happened. No
            // new click, waitOwner retry, recapture, dismissal or gate result.
            if(rejectedOwner!=null)try{
                returnWindowProbe(a,target,rejectedOwner,rejectedOutgoing,rejectedWidth,rejectedHeight);
            }catch(Throwable ignored){/* never replace original red */}
            finally{returnBaseline=null;}
            try(java.io.FileOutputStream f=new java.io.FileOutputStream(new java.io.File(out,"hiwear-account-"+tag+"-diagnostics.txt"))){
                f.write(("HIWEAR_DIAGNOSTIC_ONLY schema=1 tag="+tag+"\n").getBytes(java.nio.charset.StandardCharsets.UTF_8));
                for(String line:trace)f.write((line+"\n").getBytes(java.nio.charset.StandardCharsets.UTF_8));
            }catch(Throwable unavailable){error.addSuppressed(unavailable);}
        }
    }

    private int decorWindow(Activity a){
        int[] id={-1};
        main(()->{
            View decor=a.getWindow().getDecorView();
            if(!a.hasWindowFocus()||a.isFinishing()||a.isDestroyed()||!decor.isAttachedToWindow()||!decor.isShown())return;
            AccessibilityNodeInfo node=decor.createAccessibilityNodeInfo();
            if(node!=null)try{id[0]=node.getWindowId();}finally{node.recycle();}
        });
        // Android AccessibilityNodeInfo's undefined window id is Integer.MAX_VALUE.
        return id[0]>=0 && id[0]<Integer.MAX_VALUE?id[0]:-1;
    }
    // Fixed failure-only categories. No package strings or arbitrary window IDs cross
    // the host diagnostic boundary. These observations never authorize a touch.
    private enum OwnerProbe {
        DECOR, FOREIGN, MISMATCH, HIDDEN, CHANGED, ROOT, LEGACY, REGISTRY, EXACT
    }
    private OwnerProbe lastOwnerProbe=OwnerProbe.ROOT;
    private int ownerResult(int result,OwnerProbe probe){
        lastOwnerProbe=probe;
        return result;
    }

    private static final class ManualOwner {
        final View decor;final IBinder token;final int window;
        ManualOwner(View decor,IBinder token,int window){this.decor=decor;this.token=token;this.window=window;}
    }
    private boolean manualNoticeStage(Activity a){
        // Short-circuit all non-target activities/versions/phases before PM.
        boolean announcement=a instanceof HiwearAnnouncementActivity;
        boolean attachment="tap-notice-attachment".equals(stage);
        return Build.VERSION.SDK_INT==30&&announcement&&attachment&&api30ManualNoticeScope(Build.VERSION.SDK_INT,
                a.getPackageManager().hasSystemFeature("android.hardware.type.watch"),announcement,attachment);
    }
    private ManualOwner manualDecor(Activity a,int window){
        if(window<0||window==Integer.MAX_VALUE)return null;
        ManualOwner[] result={null};
        main(()->{
            View decor=a.getWindow().getDecorView();IBinder token=decor.getWindowToken();
            if(token==null||!a.hasWindowFocus()||a.isFinishing()||a.isDestroyed()||
                    !decor.isAttachedToWindow()||!decor.isShown()||decor.getWindowVisibility()!=View.VISIBLE)return;
            AccessibilityNodeInfo info=decor.createAccessibilityNodeInfo();
            if(info!=null)try{
                if(info.getWindowId()==window&&decor.getWindowToken()==token)
                    result[0]=new ManualOwner(decor,token,window);
            }finally{info.recycle();}
        });
        return result[0];
    }
    private static boolean sameManualOwner(ManualOwner expected,ManualOwner now){
        return expected!=null&&now!=null&&manualTokenMatches(
                expected.window,now.window,expected.decor,now.decor,expected.token,now.token);
    }
    private boolean currentManualOwner(Activity a,int window){
        // A once-pinned attachment gesture cannot cease to be scoped simply
        // because the fixture eligibility changes mid-gesture.
        if(manualPin!=null)return sameManualOwner(manualPin,manualDecor(a,window));
        return !manualNoticeStage(a);
    }
    private boolean beforeManualDeadline(Activity a,long end){
        // Registry lookups are synchronous; an observation that returns after
        // the original wait budget must not turn a timeout into a pass.
        return (manualPin==null&&!manualNoticeStage(a))||SystemClock.uptimeMillis()<end;
    }
    private int manualVisibleRegistryOwner(Activity a,int window,ManualOwner initial){
        manualRegistryAttempts++;
        if(manualRegistryAttempts==1)android.util.Log.i("HiWearManualOwner","registry-fallback-attempted");
        // Neither the old hidden active node nor local View geometry is a
        // positive witness. Both independent interactive-registry roots must
        // independently be visible, fresh, unique and exactly focused.
        boolean exact=false;
        try{
            PointerWindow first=Api21.pointer(runner,a,window,null);
            boolean sameAfterFirst=sameManualOwner(initial,manualDecor(a,window))&&currentManualOwner(a,window);
            PointerWindow second=Api21.pointer(runner,a,window,null);
            boolean sameAfterSecond=sameManualOwner(initial,manualDecor(a,window))&&currentManualOwner(a,window);
            exact=api30ManualVisiblePair(first.known,first.exact,first.ime,first.ownImeRoute,
                    second.known,second.exact,second.ime,second.ownImeRoute,stableManualGeometry(first.geometry,second.geometry),
                    sameAfterFirst,sameAfterSecond);
            if(!exact)manualRejection=!first.known||!second.known?"unknown":
                    first.ime||second.ime?"ime":!first.ownImeRoute||!second.ownImeRoute?"route":
                    !first.exact||!second.exact?"root-or-focus":
                    !stableManualGeometry(first.geometry,second.geometry)?"geometry":"token";
            if(!exact){
                manualFirstFocus="root-or-focus".equals(manualRejection)?first:null;
                manualSecondFocus="root-or-focus".equals(manualRejection)?second:null;
            }
            ownerNote("API30 manual registry pair exact="+exact+" first="+first.geometry+" second="+second.geometry);
            return exact?ownerResult(window,OwnerProbe.EXACT):ownerResult(-1,OwnerProbe.REGISTRY);
        }finally{
            if(exact){
                if(++manualRegistryAccepted==1)android.util.Log.i("HiWearManualOwner","registry-fallback-accepted");
            }else if(++manualRegistryFailed==1)android.util.Log.i("HiWearManualOwner","registry-fallback-failed");
        }
    }

    private int ownedWindow(Activity a){
        int local=decorWindow(a);boolean legacyInvisible=false,manualInvisible=false;
        boolean manual=manualNoticeStage(a);
        ManualOwner before=manual&&local>=0?manualDecor(a,local):null;
        AccessibilityNodeInfo active=runner.getUiAutomation().getRootInActiveWindow();
        if(local<0)local=decorWindow(a);
        if(local<0){if(active!=null)active.recycle();ownerNote("decor unavailable after fresh active-root query");return ownerResult(-1,OwnerProbe.DECOR);}
        if(manual){
            ManualOwner now=manualDecor(a,local);
            if(now==null||(before!=null&&!sameManualOwner(before,now))||
                    (manualPin!=null&&!sameManualOwner(manualPin,now))){
                if(active!=null)active.recycle();
                return ownerResult(-1,OwnerProbe.CHANGED);
            }
            if(manualPin==null)manualPin=now;
        }
        if(active!=null)try {
            boolean refreshed=active.refresh();int id=active.getWindowId();
            CharSequence pkg=active.getPackageName();
            boolean ours=pkg!=null&&a.getPackageName().contentEquals(pkg),shown=active.isVisibleToUser();
            ownerNote("decor="+local+" root="+id+" pkg="+(pkg==null?"none":pkg)+" refreshed="+refreshed+" visible="+shown);
            if(refreshed){
                if(id==local&&shown&&ours&&decorWindow(a)==local&&currentManualOwner(a,local))
                    return ownerResult(local,OwnerProbe.EXACT);
                legacyInvisible=mayCheckLegacyInvisible(Build.VERSION.SDK_INT,refreshed,ours,id==local,shown,decorWindow(a)==local);
                manualInvisible=mayCheckApi30ManualInvisible(manual,refreshed,ours,id==local,shown,
                        before!=null&&sameManualOwner(before,manualPin)&&currentManualOwner(a,local));
                if(!legacyInvisible&&!manualInvisible)return ownerResult(-1,pkg==null?OwnerProbe.ROOT:!ours?OwnerProbe.FOREIGN:
                        id!=local?OwnerProbe.MISMATCH:!shown?OwnerProbe.HIDDEN:OwnerProbe.CHANGED);
            }
            // Foreign reported owner never superseded; no acceptance of the
            // invisible active root itself, even on API21.
            if(pkg!=null&&!ours)return ownerResult(-1,OwnerProbe.FOREIGN);
        }finally{active.recycle();}
        else ownerNote("decor="+local+" root absent");
        if(Build.VERSION.SDK_INT<21)return ownerResult(-1,OwnerProbe.ROOT);
        if(manualInvisible)return manualVisibleRegistryOwner(a,local,before);
        if(legacyInvisible){
            PointerWindow first=Api21.pointer(runner,a,local,null);
            boolean sameLocal=decorWindow(a)==local;
            PointerWindow second=Api21.pointer(runner,a,local,null);
            boolean exact=legacyVisibleRegistryPair(first.known,first.exact,first.ime,
                    second.known,second.exact,second.ime,first.geometry.equals(second.geometry),
                    sameLocal&&decorWindow(a)==local);
            ownerNote("API21 independent visible registry pair exact="+exact+" first="+first.geometry+" second="+second.geometry);
            if(!exact)return ownerResult(-1,OwnerProbe.LEGACY);
            // The ordinary caller still needs awaitOwner's two observations,
            // paired actual glyph frames, and actual pointer path clearance.
            legacyRegistryActivity=a;legacyRegistryOwner=local;
            return ownerResult(local,OwnerProbe.EXACT);
        }
        StringBuilder observed=new StringBuilder();boolean exact=Api21.exact(runner,a,local,observed);
        ownerNote("decor="+local+" interactiveRegistryExact="+exact+" registry="+observed);
        return exact&&decorWindow(a)==local&&currentManualOwner(a,local)?ownerResult(local,OwnerProbe.EXACT):
                ownerResult(-1,exact?OwnerProbe.CHANGED:OwnerProbe.REGISTRY);
    }
    /** Density-only witness: a current attached, focused and laid-out Activity
     * is sufficient to read its real resources, even when old accessibility assigns
     * no valid window id. This is NOT an input/screenshot authorization. */
    public void awaitDensityWitness(Activity a,int viewId){
        long end=SystemClock.uptimeMillis()+12000;
        View[] lastDecor={null},lastView={null};String lastGeometry=null;
        while(SystemClock.uptimeMillis()<end){
            View[] decor={null},button={null};String[] actual={null};
            main(()->{
                View d=a.getWindow().getDecorView(),v=a.findViewById(viewId);
                Rect window=new Rect(),shown=new Rect();d.getWindowVisibleDisplayFrame(window);
                if(!a.hasWindowFocus()||a.isFinishing()||a.isDestroyed()||!d.isAttachedToWindow()||!d.isShown()||
                        v==null||!v.isAttachedToWindow()||v.getRootView()!=d||!v.isShown()||v.getWidth()<=0||v.getHeight()<=0||
                        window.isEmpty()||!OfflineFeedDeviceEvidence.screenBounds(v,shown)||!shown.intersect(window))return;
                android.util.DisplayMetrics real=new android.util.DisplayMetrics();a.getWindowManager().getDefaultDisplay().getRealMetrics(real);
                android.content.res.Resources local=a.getResources();
                int config=local.getConfiguration().densityDpi,metrics=local.getDisplayMetrics().densityDpi;
                if(real.widthPixels<=0||real.heightPixels<=0||config<=0||metrics<=0)return;
                decor[0]=d;button[0]=v;
                actual[0]="owner="+System.identityHashCode(a)+" display="+real.widthPixels+"x"+real.heightPixels+
                        " window="+window.toShortString()+" button="+shown.toShortString()+" measured="+v.getWidth()+"x"+v.getHeight()+
                        " density="+config+"/"+metrics+"/"+local.getDisplayMetrics().scaledDensity;
            });
            if(actual[0]!=null&&decor[0]==lastDecor[0]&&button[0]==lastView[0]&&actual[0].equals(lastGeometry)){
                note("density-only two actual laid-out focused local snapshots "+actual[0]);return;
            }
            lastDecor[0]=decor[0];lastView[0]=button[0];lastGeometry=actual[0];
            if(actual[0]==null&&Build.VERSION.SDK_INT==28)Api28DebugWarning.acknowledge(runner);
            SystemClock.sleep(90);
        }
        throw new AssertionError("no stable focused attached density-only probe");
    }
    static final class PointerWindow {
        final boolean known,exact,ime,clear,ownImeRoute;final String geometry,imeIds;
        final int activeCount,focusedCount,rootVisibility;
        final boolean ownActive,ownFocused;
        PointerWindow(boolean known,boolean exact,boolean ime,boolean clear,boolean ownImeRoute,String geometry,String imeIds){
            this(known,exact,ime,clear,ownImeRoute,geometry,imeIds,-1,-1,false,false,-1);
        }
        PointerWindow(boolean known,boolean exact,boolean ime,boolean clear,boolean ownImeRoute,String geometry,String imeIds,
                      int activeCount,int focusedCount,boolean ownActive,boolean ownFocused,int rootVisibility){
            this.known=known;this.exact=exact;this.ime=ime;this.clear=clear;this.ownImeRoute=ownImeRoute;
            this.geometry=geometry;this.imeIds=imeIds;this.activeCount=activeCount;this.focusedCount=focusedCount;
            this.ownActive=ownActive;this.ownFocused=ownFocused;this.rootVisibility=rootVisibility;
        }
    }
    // BEGIN RETAINED RETURN IDENTITY
    static String returnIdentity(int outgoing,int current,int width,int height,String first,String second){
        if(outgoing<0||current<0||outgoing==Integer.MAX_VALUE||current==Integer.MAX_VALUE||
                current==outgoing||width<=0||height<=0||first==null||!first.equals(second)||
                first.length()>=1800)return null;
        // Api21.pointer serializes the registry with Rect.toShortString().
        String bounds="[0,0]["+width+","+height+"];";
        String host=current+":1:0:true:true:"+bounds;
        String upper=outgoing+":1:1:false:false:"+bounds;
        return first.equals(upper+host)||first.equals(host+upper)?"account-above":"other-layout";
    }
    // END RETAINED RETURN IDENTITY
    // BEGIN SCOPED MANUAL ROOT FOCUS DIAGNOSTIC
    private static String manualFocusFields(PointerWindow p){
        if(p==null||!p.known||p.ime||!p.ownImeRoute||p.activeCount<0||p.activeCount>99
                ||p.focusedCount<0||p.focusedCount>99||p.rootVisibility< -1||p.rootVisibility>1
                ||(p.ownActive&&p.activeCount==0)||(p.ownFocused&&p.focusedCount==0)
                ||((p.rootVisibility>=0)!=(p.ownActive&&p.ownFocused)))return null;
        boolean exact=p.activeCount==1&&p.focusedCount==1&&p.ownActive&&p.ownFocused&&p.rootVisibility==1;
        if(p.exact!=exact)return null;
        return p.activeCount+","+p.focusedCount+","+p.ownActive+","+p.ownFocused+","
                +(p.rootVisibility<0?"u":Boolean.toString(p.rootVisibility==1));
    }
    // END SCOPED MANUAL ROOT FOCUS DIAGNOSTIC
    // BEGIN HIWEAR WINDOW PATH (host-tested exact source)
    static boolean windowPathClear(int ownerLayer,int otherLayer,boolean sameOwner,boolean ime,
            boolean knownBounds,boolean overlaps){
        if(sameOwner)return !ime&&knownBounds;
        if(ime)return false;
        if(otherLayer<ownerLayer)return true;
        return knownBounds&&!overlaps;
    }
    static boolean ownImeRouteWitness(boolean unique,int ownCount,boolean application,
                                      boolean knownBounds,boolean ownFreshRoot,boolean foreignApplicationActive){
        // This only authorizes another own-token hide of our editor, NEVER
        // an actual pointer. App root may be covered by opaque IME; exact
        // fresh package/window identity is still required, no foreign app
        // may be active or focused.
        return unique&&ownCount==1&&application&&knownBounds&&ownFreshRoot&&!foreignApplicationActive;
    }
    static boolean mayCheckLegacyInvisible(int sdk,boolean refreshed,boolean packageOwn,boolean sameId,
                                           boolean visible,boolean sameDecor){
        return sdk==21&&refreshed&&packageOwn&&sameId&&!visible&&sameDecor;
    }
    static boolean legacyVisibleRegistryPair(boolean firstKnown,boolean firstExact,boolean firstIme,
                                             boolean secondKnown,boolean secondExact,boolean secondIme,
                                             boolean sameGeometry,boolean sameDecor){
        return firstKnown&&firstExact&&!firstIme&&secondKnown&&secondExact&&!secondIme&&sameGeometry&&sameDecor;
    }
    // BEGIN API30 MANUAL NOTICE REGISTRY (host-tested exact source)
    static boolean api30ManualNoticeScope(int sdk,boolean wear,boolean manualAnnouncement,boolean attachment){
        return sdk==30&&wear&&manualAnnouncement&&attachment;
    }
    static boolean manualTokenMatches(int expectedWindow,int actualWindow,Object expectedDecor,Object actualDecor,
                                      Object expectedToken,Object actualToken){
        return expectedWindow>=0&&expectedWindow<Integer.MAX_VALUE&&actualWindow==expectedWindow&&
                expectedDecor!=null&&expectedDecor==actualDecor&&expectedToken!=null&&expectedToken==actualToken;
    }
    static boolean mayCheckApi30ManualInvisible(boolean scope,boolean refreshed,boolean own,boolean sameWindow,
                                                boolean visible,boolean sameToken){
        return scope&&refreshed&&own&&sameWindow&&!visible&&sameToken;
    }
    static boolean stableManualGeometry(String first,String second){
        // Api21.pointer bounds its diagnostic window geometry at 1800 chars.
        // A shared truncated prefix must not prove the complete registry equal.
        return first!=null&&second!=null&&!first.isEmpty()&&first.length()<1800&&second.length()<1800&&first.equals(second);
    }
    static boolean api30ManualVisiblePair(boolean firstKnown,boolean firstExact,boolean firstIme,boolean firstOwn,
                                         boolean secondKnown,boolean secondExact,boolean secondIme,boolean secondOwn,
                                         boolean sameGeometry,boolean sameAfterFirst,boolean sameAfterSecond){
        return firstOwn&&secondOwn&&sameAfterFirst&&sameAfterSecond&&
                legacyVisibleRegistryPair(firstKnown,firstExact,firstIme,secondKnown,secondExact,secondIme,
                        sameGeometry,sameAfterFirst&&sameAfterSecond);
    }
    // END API30 MANUAL NOTICE REGISTRY
    static boolean hiddenResultAccepted(boolean submitted,int result){
        // InputMethodManager.RESULT_UNCHANGED_HIDDEN=1, RESULT_HIDDEN=3.
        return submitted&&(result==1||result==3);
    }
    /** Separate accepted hide receipt from any late request. The registry can
     * report the same IME for a short time after RESULT_HIDDEN. I API30
     * returned result=3 while IME id3 remained, then a redundant hide returned
     * false and discarded the first real result. A second hide is allowed only
     * for independently witnessed new input-method visibility/identity. */
    static final class ImeHideTransition {
        private boolean baselineKnown,absentSeen,issued;
        private String baselineIds,candidate="";
        private int absenceCount,candidateCount;
        private long candidateSince,acceptedAt=-1;
        int acceptedResult=-1;
        ImeHideTransition(boolean known,boolean ime,String ids){
            baselineKnown=known&&(!ime||!ids.isEmpty());baselineIds=baselineKnown?ids:"";
            if(baselineKnown&&!ime)absentSeen=true;
        }
        private void clearCandidate(){candidate="";candidateCount=0;candidateSince=0;}
        private static boolean newIdentity(String before,String after){
            String old=","+before+",";
            for(String id:after.split(","))if(!id.isEmpty()&&!old.contains(","+id+","))return true;
            return false;
        }
        boolean observe(boolean known,boolean ime,String ids,boolean submitted,int result,boolean sameEditor,long now){
            if(acceptedResult<0&&hiddenResultAccepted(submitted,result)){
                acceptedResult=result;acceptedAt=now;
                // The IME present when a real result arrives may be that
                // very request's still-listed surface, even if the registry
                // was empty just BEFORE requesting hide. Rebase so it cannot
                // later become a spurious "new" IME merely by lingering.
                baselineKnown=known&&(!ime||!ids.isEmpty());
                baselineIds=baselineKnown?ids:"";
                absentSeen=baselineKnown&&!ime;absenceCount=0;clearCandidate();
            }
            if(!known||(ime&&ids.isEmpty())){clearCandidate();absenceCount=0;return false;}
            if(!baselineKnown){baselineKnown=true;baselineIds=ids;}
            if(!ime){
                if(++absenceCount>=2)absentSeen=true;
                clearCandidate();return false;
            }
            absenceCount=0;
            // A still-listed initial id is not new, even long after result 3.
            boolean newlyObserved=absentSeen||newIdentity(baselineIds,ids);
            if(issued||!sameEditor||!newlyObserved){clearCandidate();return false;}
            if(!ids.equals(candidate)){candidate=ids;candidateCount=1;candidateSince=now;}
            else candidateCount++;
            if(candidateCount<2||now-candidateSince<90||
                    (acceptedAt>=0&&now-acceptedAt<300)||(submitted&&result<0))return false;
            issued=true;return true;
        }
    }
    // END HIWEAR WINDOW PATH
    public static boolean wearEditorWitness(Activity a){
        return Build.VERSION.SDK_INT>=21&&(Build.VERSION.SDK_INT==28||
                a.getPackageManager().hasSystemFeature("android.hardware.type.watch")||ScreenProfile.current(a).deviceRound);
    }
    @androidx.annotation.RequiresApi(21)
    private static final class Api21{
        static boolean clip(ScrollView v){return v.getClipToPadding();}
        /** Fresh interactive registry; an active app root can coexist with a
         * full-screen handwriting IME. Only inspect the exact application's
         * root; other windows contribute identity/type/layer/bounds, not text. */
        static PointerWindow pointer(Instrumentation r,Activity a,int id,Rect path){
            UiAutomation automation=r.getUiAutomation();
            android.accessibilityservice.AccessibilityServiceInfo info=automation.getServiceInfo();
            if(info==null||id<0||id==Integer.MAX_VALUE)return new PointerWindow(false,false,false,false,false,"registry unavailable","");
            int prior=info.flags,flag=android.accessibilityservice.AccessibilityServiceInfo.FLAG_RETRIEVE_INTERACTIVE_WINDOWS;
            java.util.List<android.view.accessibility.AccessibilityWindowInfo> windows=null;
            try{
                if((prior&flag)==0){info.flags=prior|flag;automation.setServiceInfo(info);}
                windows=automation.getWindows();
                if(windows==null||windows.isEmpty())return new PointerWindow(false,false,false,false,false,"registry empty","");
                int active=0,focused=0,owners=0,ownerLayer=Integer.MIN_VALUE;boolean exactRoot=false,ime=false;
                int rootVisibility=-1; boolean ownActive=false,ownFocused=false;
                boolean ownApplication=false,ownFreshRoot=false,foreignApplicationActive=false;
                Rect ownerBounds=new Rect();StringBuilder geometry=new StringBuilder();
                java.util.HashSet<Integer> ids=new java.util.HashSet<>();boolean unique=true;
                java.util.TreeSet<Integer> imeIds=new java.util.TreeSet<>();boolean imeIdentityKnown=true;
                for(android.view.accessibility.AccessibilityWindowInfo w:windows){
                    int type=w.getType();boolean windowActive=w.isActive(),windowFocused=w.isFocused();
                    if(windowActive)active++;if(windowFocused)focused++;
                    ime|=type==android.view.accessibility.AccessibilityWindowInfo.TYPE_INPUT_METHOD;
                    unique&=w.getId()>=0&&w.getId()<Integer.MAX_VALUE&&ids.add(w.getId());
                    Rect bounds=new Rect();w.getBoundsInScreen(bounds);
                    if(type==android.view.accessibility.AccessibilityWindowInfo.TYPE_INPUT_METHOD){
                        if(w.getId()<0||w.getId()==Integer.MAX_VALUE||bounds.isEmpty())imeIdentityKnown=false;
                        else imeIds.add(w.getId());
                    }
                    if(geometry.length()<1800)geometry.append(w.getId()).append(':').append(type).append(':')
                        .append(w.getLayer()).append(':').append(w.isActive()).append(':').append(w.isFocused()).append(':')
                        .append(bounds.toShortString()).append(';');
                    if(w.getId()!=id){
                        if(type==android.view.accessibility.AccessibilityWindowInfo.TYPE_APPLICATION&&(w.isActive()||w.isFocused()))
                            foreignApplicationActive=true;
                        continue;
                    }
                    owners++;ownerLayer=w.getLayer();ownerBounds.set(bounds);
                    ownActive=windowActive;ownFocused=windowFocused;
                    ownApplication=type==android.view.accessibility.AccessibilityWindowInfo.TYPE_APPLICATION;
                    if(!ownApplication)continue;
                    AccessibilityNodeInfo root=w.getRoot();
                    if(root!=null)try{
                        ownFreshRoot=root.refresh()&&root.getWindowId()==id&&
                            a.getPackageName().contentEquals(root.getPackageName()==null?"":root.getPackageName());
                        // Same short-circuited visibility read as the original
                        // proof. -1 means it was not evaluated in this sample.
                        exactRoot=ownFreshRoot&&w.isActive()&&w.isFocused()
                                &&(rootVisibility=(root.isVisibleToUser()?1:0))==1;
                    }finally{root.recycle();}
                }
                boolean exact=unique&&owners==1&&active==1&&focused==1&&exactRoot&&!ownerBounds.isEmpty();
                boolean clear=exact&&!ime&&path!=null&&!path.isEmpty()&&ownerBounds.contains(path);
                for(android.view.accessibility.AccessibilityWindowInfo w:windows){
                    Rect bounds=new Rect();w.getBoundsInScreen(bounds);
                    boolean same=w.getId()==id;
                    clear&=windowPathClear(ownerLayer,w.getLayer(),same,
                            w.getType()==android.view.accessibility.AccessibilityWindowInfo.TYPE_INPUT_METHOD,
                            !bounds.isEmpty(),path!=null&&Rect.intersects(bounds,path));
                }
                StringBuilder imeIdentity=new StringBuilder();
                if(imeIdentityKnown&&unique)for(int window:imeIds){
                    if(imeIdentity.length()>0)imeIdentity.append(',');imeIdentity.append(window);
                }
                boolean ownImeRoute=ownImeRouteWitness(unique,owners,ownApplication,!ownerBounds.isEmpty(),
                        ownFreshRoot,foreignApplicationActive);
                return new PointerWindow(unique,exact,ime,clear,ownImeRoute,geometry.toString(),imeIdentity.toString(),
                        active,focused,ownActive,ownFocused,rootVisibility);
            }finally{
                if(windows!=null)for(android.view.accessibility.AccessibilityWindowInfo w:windows)w.recycle();
                if((prior&flag)==0){info.flags=prior;automation.setServiceInfo(info);}
            }
        }
        static boolean exact(Instrumentation r,Activity a,int id,StringBuilder observed){
            UiAutomation automation=r.getUiAutomation();
            android.accessibilityservice.AccessibilityServiceInfo info=automation.getServiceInfo();
            if(info==null)return false;
            int prior=info.flags,flag=android.accessibilityservice.AccessibilityServiceInfo.FLAG_RETRIEVE_INTERACTIVE_WINDOWS;
            java.util.List<android.view.accessibility.AccessibilityWindowInfo> windows=null;
            try{
                if((prior&flag)==0){info.flags=prior|flag;automation.setServiceInfo(info);}
                windows=automation.getWindows();int active=0,focused=0,exact=0;
                for(android.view.accessibility.AccessibilityWindowInfo w:windows){
                    if(w.isActive())active++;if(w.isFocused())focused++;
                    if(observed.length()<1024)observed.append(w.getId()).append(':').append(w.getType()).append(':')
                            .append(w.isActive()).append(':').append(w.isFocused()).append(',');
                    if(w.getId()!=id||!w.isActive()||!w.isFocused()||w.getType()!=android.view.accessibility.AccessibilityWindowInfo.TYPE_APPLICATION)continue;
                    AccessibilityNodeInfo root=w.getRoot();if(root!=null)try{
                        if(root.refresh()&&root.isVisibleToUser()&&root.getWindowId()==id&&a.getPackageName().contentEquals(root.getPackageName()==null?"":root.getPackageName()))exact++;
                    }finally{root.recycle();}
                }
                return active==1&&focused==1&&exact==1;
            }finally{
                if(windows!=null)for(android.view.accessibility.AccessibilityWindowInfo w:windows)w.recycle();
                if((prior&flag)==0){info.flags=prior;automation.setServiceInfo(info);}
            }
        }
    }
    public int awaitOwner(Activity a){
        long end=SystemClock.uptimeMillis()+6500;int last=-1,samples=0;
        int[] counts=new int[OwnerProbe.values().length];
        while(SystemClock.uptimeMillis()<end){
            int id=ownedWindow(a);
            samples++;counts[lastOwnerProbe.ordinal()]++;
            if(id>=0&&last==id&&beforeManualDeadline(a,end))return id;
            last=id;
            if(decorWindow(a)<0&&Build.VERSION.SDK_INT==28)Api28DebugWarning.acknowledge(runner);
            SystemClock.sleep(90);
        }
        // The original deadline, exact-owner checks and failure are unchanged.
        // Only one complete bounded categorical receipt on this failed await.
        StringBuilder summary=new StringBuilder("owner-timeout samples=").append(samples);
        for(OwnerProbe probe:OwnerProbe.values())
            summary.append(' ').append(probe.name().toLowerCase(java.util.Locale.US)).append('=')
                    .append(counts[probe.ordinal()]);
        note(summary.toString());
        throw new AssertionError("no exact active account/announcement window");
    }
    private static Rect pointPath(int x,int y){return new Rect(x,y,x+1,y+1);}
    private boolean requiresPointerRegistry(Activity a,int owner){
        return wearEditorWitness(a)||(Build.VERSION.SDK_INT==21&&legacyRegistryActivity==a&&legacyRegistryOwner==owner);
    }
    private boolean clearPointerNow(Activity a,int owner,Rect path){
        if(!currentManualOwner(a,owner))return false;
        if(!requiresPointerRegistry(a,owner))return true;
        PointerWindow w=Api21.pointer(runner,a,owner,path);
        ownerNote("pointer-window exact="+w.exact+" ime="+w.ime+" clear="+w.clear+" path="+path.toShortString()+" registry="+w.geometry);
        return w.clear&&decorWindow(a)==owner&&currentManualOwner(a,owner);
    }
    private void awaitClearPointer(Activity a,int owner,Rect path){
        if(!requiresPointerRegistry(a,owner))return;
        long end=SystemClock.uptimeMillis()+6500;boolean prior=false;
        while(SystemClock.uptimeMillis()<end){
            boolean clear=ownedWindow(a)==owner&&clearPointerNow(a,owner,path);
            if(clear&&prior&&beforeManualDeadline(a,end))return;
            prior=clear;SystemClock.sleep(90);
        }
        throw new AssertionError("no exact own Wear touch path clear of interactive overlays");
    }
    private Rect viewport(Activity a,int scrollId){
        Rect[] r={null};main(()->r[0]=OfflineFeedDeviceEvidence.gestureArea(a,scrollId));
        require(r[0]!=null&&!r[0].isEmpty(),"actual gesture-safe account viewport");return r[0];
    }

    /** Use the attached display metrics, not density-overridden resource/window dimensions.
     * Logical square never erases the native circle. Never change the application's mode. */
    private static final class Surface {
        final boolean nativeRound,logicalRound; final int w,h;final Rect viewport;
        Surface(Activity a,int scrollId){
            ScreenProfile.Profile selected=ScreenProfile.current(a);
            nativeRound=selected.deviceRound;logicalRound=selected.roundUi;
            android.util.DisplayMetrics dm=new android.util.DisplayMetrics();
            a.getWindowManager().getDefaultDisplay().getRealMetrics(dm);w=dm.widthPixels;h=dm.heightPixels;
            viewport=new Rect();View scroll=a.findViewById(scrollId);View decor=a.getWindow().getDecorView();
            Rect frame=new Rect();decor.getWindowVisibleDisplayFrame(frame);
            if(!decor.isAttachedToWindow()||scroll==null||!scroll.isAttachedToWindow()||
                    !OfflineFeedDeviceEvidence.screenBounds(scroll,viewport)||!viewport.intersect(frame)||
                    !viewport.intersect(0,0,w,h))viewport.setEmpty();
        }
        ScreenProfile.Profile proofProfile(float density){
            return physicalProofProfile(w,h,density,nativeRound,logicalRound);
        }
        boolean inside(int x,int y){
            return viewport.contains(x,y)&&physicalInkInside(w,h,nativeRound,logicalRound,x,y);
        }
        boolean fits(Rect r,int x,int y){
            return !r.isEmpty() && r.contains(x,y) && inside(x,y) &&
                    inside(r.left,r.top)&&inside(r.left,r.bottom-1)&&inside(r.right-1,r.top)&&inside(r.right-1,r.bottom-1);
        }
        boolean same(Surface b){return b!=null&&w==b.w&&h==b.h&&nativeRound==b.nativeRound&&
                logicalRound==b.logicalRound&&viewport.equals(b.viewport);}
    }
    // BEGIN HIWEAR PHYSICAL GLYPH GEOMETRY (host-tested exact source)
    static ScreenProfile.Profile physicalProofProfile(int width,int height,float density,boolean nativeRound,boolean logicalRound){
        return ScreenProfile.of(width,height,density,nativeRound,
                nativeRound||logicalRound?ScreenProfile.MODE_ROUND:ScreenProfile.MODE_SQUARE,true);
    }
    static boolean physicalInkInside(int w,int h,boolean nativeRound,boolean logicalRound,int x,int y){
        if(w<=0||h<=0||x<0||y<0||x>=w||y>=h)return false;
        if(!nativeRound&&!logicalRound)return true;
        int radius=Math.min(w,h)/2-2;long dx=(long)x-w/2,dy=(long)y-h/2;
        return radius>0&&dx*dx+dy*dy<=(long)radius*radius;
    }
    // END HIWEAR PHYSICAL GLYPH GEOMETRY
    private static boolean childOf(View child,View scroll){
        if(scroll==null)return false;
        for(View v=child;v!=null;v=v.getParent() instanceof View?(View)v.getParent():null)if(v==scroll)return true;
        return false;
    }
    private static int consentsOnMain(Activity a){
        View keep=a.findViewById(R.id.hiwear_remember),trust=a.findViewById(R.id.hiwear_trust);
        if(keep==null&&trust==null)return -1;
        require(keep instanceof CompoundButton&&trust instanceof CompoundButton,"both consent targets must exist");
        return (((CompoundButton)keep).isChecked()?1:0)|(((CompoundButton)trust).isChecked()?2:0);
    }
    private int consents(Activity a){int[] bits={-1};main(()->bits[0]=consentsOnMain(a));return bits[0];}
    // BEGIN HIWEAR COMPACT INDICATOR COVERAGE (host-tested exact source)
    static int[] indicatorMaskStats(int[] mask){
        int peak=0,strong=0,clear=0,opaqueEnough=0;
        for(int alpha:mask){
            if(alpha<0||alpha>255)return null;
            peak=Math.max(peak,alpha);
            if(alpha>=160)strong++;
            if(alpha<=8)clear++;
            if(alpha>=96)opaqueEnough++;
        }
        return new int[]{peak,strong,clear,opaqueEnough};
    }
    /** Indicator-only normalization of geometric coverage from the actual
     * live, state-tinted drawable. H/I native outline uses a partial-alpha
     * theme tint (#78FEFEFE), while the existing glyph comparator requires
     * template alpha >=160 for strong pixels. Never manufacture geometry
     * from a blank/faint template or normalize compositor pixels. */
    static int[] geometricIndicatorCoverage(int[] actualAlpha){
        int[] stats=indicatorMaskStats(actualAlpha);
        if(stats==null||stats[0]<96||stats[3]<8||stats[2]<8)return null;
        int[] coverage=new int[actualAlpha.length];
        for(int i=0;i<coverage.length;i++)coverage[i]=(actualAlpha[i]*255+stats[0]/2)/stats[0];
        int[] normalized=indicatorMaskStats(coverage);
        return normalized!=null&&normalized[1]>=8&&normalized[2]>=8?coverage:null;
    }
    /** Require the expected stroke in each of four quadrants. The overall
     * compositor Pearson/contrast matcher alone may accept a clipped side.
     * Read only real luminance; clear background in each region is local. */
    static int minIndicatorQuadrantCoverage(int[] mask,int[] luminance,int w,int h){
        if(w<8||h<8||mask.length!=w*h||luminance.length!=mask.length)return -1;
        int minimum=100;
        for(int quadrant=0;quadrant<4;quadrant++){
            int l=(quadrant&1)==0?0:w/2,r=(quadrant&1)==0?w/2:w;
            int t=(quadrant&2)==0?0:h/2,b=(quadrant&2)==0?h/2:h;
            int strong=0,clear=0;long in=0,out=0;
            for(int y=t;y<b;y++)for(int x=l;x<r;x++){
                int i=y*w+x;
                if(mask[i]>=160){strong++;in+=luminance[i];}
                else if(mask[i]<=8){clear++;out+=luminance[i];}
            }
            if(strong<4||clear<4)return -1;
            double background=out/(double)clear,delta=in/(double)strong-background;
            if(Math.abs(delta)<20)return -1;
            int polarity=delta>0?1:-1,covered=0;
            for(int y=t;y<b;y++)for(int x=l;x<r;x++){
                int i=y*w+x;
                if(mask[i]>=160&&polarity*(luminance[i]-background)>=20)covered++;
            }
            minimum=Math.min(minimum,covered*100/strong);
        }
        return minimum;
    }
    static double indicatorMarkContrast(int[] mask,int[] luminance){
        if(mask.length!=luminance.length)return -1;
        int strong=0,clear=0;long in=0,out=0;
        for(int i=0;i<mask.length;i++){
            if(mask[i]>=160){strong++;in+=luminance[i];}
            else if(mask[i]<=8){clear++;out+=luminance[i];}
        }
        return strong>=8&&clear>=8?Math.abs(in/(double)strong-out/(double)clear):-1;
    }
    /** An unchecked interior must be both flat AND near its actual outside
     * clear background. A uniform filled square must not pass as unchecked. */
    static double[] uncheckedIndicatorInterior(int[] mask,int[] luminance,int w,int h,int il,int it,int ir,int ib){
        if(w<8||h<8||mask.length!=w*h||luminance.length!=mask.length||il<0||it<0||ir>w||ib>h||il>=ir||it>=ib)
            return new double[]{-1,-1};
        int lo=255,hi=0,count=0,outer=0;long sum=0,bg=0;
        for(int y=it;y<ib;y++)for(int x=il;x<ir;x++){
            int v=luminance[y*w+x];lo=Math.min(lo,v);hi=Math.max(hi,v);sum+=v;count++;
        }
        int edge=Math.max(1,Math.min(w,h)/8);
        for(int y=0;y<h;y++)for(int x=0;x<w;x++){
            int i=y*w+x;
            if((x<edge||x>=w-edge||y<edge||y>=h-edge)&&mask[i]<=8){bg+=luminance[i];outer++;}
        }
        return outer>=8&&count>0?new double[]{hi-lo,Math.abs(sum/(double)count-bg/(double)outer)}:new double[]{-1,-1};
    }
    // END HIWEAR COMPACT INDICATOR COVERAGE
    /** Actual compact native button bounds/state plus a temporary drawable mask.
     * The mask is merely a template; it is never saved as a screenshot. The
     * complete label AND compact outline/tick must match original compositor
     * pixels in the same two frames. Wide Material controls remain unchanged. */
    private static final class IndicatorSnapshot {
        final OfflineFeedDeviceEvidence.EntryTarget all,check;
        final Rect interior;final boolean checked;final int[] rawStats,coverageStats;
        IndicatorSnapshot(OfflineFeedDeviceEvidence.EntryTarget all,OfflineFeedDeviceEvidence.EntryTarget check,Rect interior,
                          boolean checked,int[] rawStats,int[] coverageStats){
            this.all=all;this.check=check;this.interior=interior;this.checked=checked;
            this.rawStats=rawStats;this.coverageStats=coverageStats;
        }
        boolean same(IndicatorSnapshot b){return b!=null&&checked==b.checked&&interior.equals(b.interior)&&
                java.util.Arrays.equals(rawStats,b.rawStats)&&all.same(b.all)&&(check==null?b.check==null:check.same(b.check));}
        boolean painted(Bitmap frame,StringBuilder diagnostic){
            double[] whole=all.score(frame),tick=checked?check.score(frame):new double[]{-1,-1};
            diagnostic.append(" raw[peak,strong,clear,>=96]=").append(java.util.Arrays.toString(rawStats))
                    .append(" normalized=").append(java.util.Arrays.toString(coverageStats))
                    .append(" whole=").append(whole[0]).append(',').append(whole[1])
                    .append(" tick=").append(tick[0]).append(',').append(tick[1]);
            // Preserve the same actual compositor q/contrast threshold; apply
            // additional whole-icon regional visibility and state negatives.
            Rect crop=all.crop,display=new Rect(0,0,frame.getWidth(),frame.getHeight());
            int w=crop.width(),h=crop.height();int[] pixels=new int[w*h];
            boolean regionPassed=false;int best=Integer.MIN_VALUE;double bestRange=-1,bestDelta=-1;
            int il=interior.left-crop.left,it=interior.top-crop.top,ir=interior.right-crop.left,ib=interior.bottom-crop.top;
            double limit=Math.max(16,whole[1]*.65);
            for(int dy=-1;dy<=1;dy++)for(int dx=-1;dx<=1;dx++){
                Rect r=new Rect(crop);r.offset(dx,dy);if(!display.contains(r))continue;
                frame.getPixels(pixels,0,w,r.left,r.top,w,h);
                for(int i=0;i<pixels.length;i++){
                    int c=pixels[i];pixels[i]=(((c>>16)&255)+2*((c>>8)&255)+(c&255))/4;
                }
                int coverage=minIndicatorQuadrantCoverage(all.mask,pixels,w,h);
                double range=-1,delta=-1;boolean state;
                if(checked){
                    int[] innerPixels=new int[interior.width()*interior.height()];
                    for(int y=0;y<interior.height();y++)
                        System.arraycopy(pixels,(it+y)*w+il,innerPixels,y*interior.width(),interior.width());
                    delta=indicatorMarkContrast(check.mask,innerPixels);
                    state=delta>=20;
                }else{
                    double[] interiorCheck=uncheckedIndicatorInterior(all.mask,pixels,w,h,il,it,ir,ib);
                    range=interiorCheck[0];delta=interiorCheck[1];
                    state=range>=0&&delta>=0&&range<limit&&delta<limit;
                }
                boolean current=coverage>=80&&state;
                if(current&&!regionPassed||current==regionPassed&&coverage>best){
                    best=coverage;bestRange=range;bestDelta=delta;
                }
                regionPassed|=current;
            }
            diagnostic.append(" quadrants=").append(best).append(" innerRange=").append(bestRange)
                    .append(" innerContrast=").append(bestDelta).append(" regionPassed=").append(regionPassed);
            return whole[0]>=.45&&whole[1]>=20&&regionPassed&&(!checked||(tick[0]>=.45&&tick[1]>=20));
        }
    }
    private static IndicatorSnapshot compactIndicator(HiwearConsentCheckBox box,Surface surf){
        Drawable d=box.getButtonDrawable();
        require(d!=null,"actual native consent indicator");
        Rect local=new Rect(d.getBounds()),visible=new Rect();
        if(local.isEmpty()||local.width()>box.getWidth()/5+1||local.width()<8||local.height()<8||
                !OfflineFeedDeviceEvidence.screenBounds(box,visible))return null;
        float sx=1,sy=1;
        for(View v=box;v!=null;v=v.getParent() instanceof View?(View)v.getParent():null){
            if(v.getRotation()!=0||v.getRotationX()!=0||v.getRotationY()!=0)return null;
            sx*=v.getScaleX();sy*=v.getScaleY();
        }
        int[] origin=new int[2];box.getLocationOnScreen(origin);
        Rect actual=new Rect(origin[0]+Math.round(local.left*sx),origin[1]+Math.round(local.top*sy),
                origin[0]+Math.round(local.right*sx),origin[1]+Math.round(local.bottom*sy));
        if(actual.width()<8||actual.height()<8||!visible.contains(actual)||!surf.fits(actual,actual.centerX(),actual.centerY()))return null;
        Bitmap mask=Bitmap.createBitmap(actual.width(),actual.height(),Bitmap.Config.ARGB_8888);
        int[] alpha=new int[actual.width()*actual.height()];
        try{
            // Preserve the live drawable's exact original bounds and state.
            d.setBounds(0,0,local.width(),local.height());
            Canvas c=new Canvas(mask);c.scale(actual.width()/(float)local.width(),actual.height()/(float)local.height());d.draw(c);
            mask.getPixels(alpha,0,actual.width(),0,0,actual.width(),actual.height());
        }finally{d.setBounds(local);mask.recycle();}
        for(int i=0;i<alpha.length;i++)alpha[i]>>>=24;
        int[] rawStats=indicatorMaskStats(alpha),coverage=geometricIndicatorCoverage(alpha);
        require(coverage!=null,"actual live compact indicator template has real geometry: raw="+java.util.Arrays.toString(rawStats));
        int[] normalizedStats=indicatorMaskStats(coverage);
        Rect inner=new Rect(actual);inner.inset(Math.max(1,actual.width()*3/10),Math.max(1,actual.height()*3/10));
        if(inner.isEmpty())return null;
        int[] tick=new int[inner.width()*inner.height()];int rawInk=0,normalizedInk=0;
        for(int y=0;y<inner.height();y++)for(int x=0;x<inner.width();x++){
            int index=(inner.top-actual.top+y)*actual.width()+inner.left-actual.left+x;
            int a=alpha[index],m=coverage[index];tick[y*inner.width()+x]=m;
            if(a>=96)rawInk++;if(m>=96)normalizedInk++;
        }
        boolean checked=box.isChecked();
        require(checked?rawInk>=4&&normalizedInk>=4:rawInk==0&&normalizedInk==0,
                "native compact tick mask follows actual checked state");
        OfflineFeedDeviceEvidence.EntryTarget whole=new OfflineFeedDeviceEvidence.EntryTarget(actual,actual,actual,actual,coverage);
        OfflineFeedDeviceEvidence.EntryTarget mark=checked?new OfflineFeedDeviceEvidence.EntryTarget(inner,inner,inner,inner,tick):null;
        return new IndicatorSnapshot(whole,mark,inner,checked,rawStats,normalizedStats);
    }
    private Snapshot snapshot(Activity a,TextView t,int scrollId,boolean clickable){
        Snapshot[] value={null};
        main(()->{
            if(!t.isShown()||!t.isAttachedToWindow()||!childOf(t,a.findViewById(scrollId))||
                    (clickable&&(!t.isEnabled()||!t.isClickable())))return;
            Surface surface=new Surface(a,scrollId);
            OfflineFeedDeviceEvidence.EntryTarget glyph=OfflineFeedDeviceEvidence.completeTextGlyph(a,t,
                    surface.proofProfile(t.getResources().getDisplayMetrics().density));
            if(glyph!=null&&surface.fits(glyph.ink,glyph.x,glyph.y)){
                IndicatorSnapshot indicator=null;
                if(t instanceof HiwearConsentCheckBox){
                    HiwearConsentCheckBox box=(HiwearConsentCheckBox)t;
                    AccessibilityNodeInfo node=box.createAccessibilityNodeInfo();
                    require(node!=null,"actual native checkable consent node");
                    try{require(node.isCheckable()&&node.isChecked()==box.isChecked()&&node.isClickable()&&
                            node.getText()!=null&&box.getText().toString().contentEquals(node.getText()),
                            "single native consent label and checked accessibility semantics");}
                    finally{node.recycle();}
                    if(box.usesCompactIndicator()){
                        indicator=compactIndicator(box,surface);
                        if(indicator==null)return;
                    }
                }
                value[0]=new Snapshot(glyph,t instanceof CompoundButton?(((CompoundButton)t).isChecked()?1:0):-1,
                        surface,consentsOnMain(a),indicator);
            }
        });
        return value[0];
    }
    private static final class Snapshot {
        final OfflineFeedDeviceEvidence.EntryTarget target;final int checked,consents;final Surface surface;
        final IndicatorSnapshot indicator;
        Snapshot(OfflineFeedDeviceEvidence.EntryTarget target,int checked,Surface surface,int consents,IndicatorSnapshot indicator){
            this.target=target;this.checked=checked;this.surface=surface;this.consents=consents;this.indicator=indicator;
        }
        boolean same(Snapshot next){return next!=null&&checked==next.checked&&consents==next.consents&&surface.same(next.surface)&&
                target.same(next.target)&&(indicator==null?next.indicator==null:indicator.same(next.indicator));}
    }
    public static final class Proof implements AutoCloseable{
        private final Snapshot snapshot;
        public final int owner,window,checked,scroll,consents;
        public final Bitmap first,second;
        public final Rect ink,viewport;public final int x,y; public final boolean nativeRound,logicalRound;
        public final double[] firstScore,secondScore;
        private Proof(Activity a,int window,int scroll,Snapshot snap,Bitmap first,Bitmap second,double[] p,double[] q){
            this.owner=System.identityHashCode(a);this.window=window;this.scroll=scroll;this.snapshot=snap;
            this.checked=snap.checked;this.consents=snap.consents;this.ink=new Rect(snap.target.ink);this.first=first;this.second=second;
            viewport=new Rect(snap.surface.viewport);x=snap.target.x;y=snap.target.y;
            nativeRound=snap.surface.nativeRound;logicalRound=snap.surface.logicalRound;
            firstScore=p;secondScore=q;
        }
        @Override public void close(){first.recycle();second.recycle();}
    }

    // BEGIN KITKAT ACTION SETTLE
    private static boolean needsActionSettle(int sdk,boolean clickable,int scrollId,int action){
        return sdk==19&&clickable&&scrollId==R.id.hiwear_account_scroll
                &&(action==R.id.hiwear_login||action==R.id.hiwear_cancel||action==R.id.hiwear_logout);
    }

    private static final class ActionSettle {
        private Object token;
        private int window,scroll;
        private long since;
        private Snapshot previous;

        boolean ready(long now,int id,Object current,int y,Snapshot next){
            if(id<0||current==null||next==null){
                token=null;previous=null;return false;
            }
            // Same continuous stability requirement as the KitKat editor. Every
            // poll still observes the real owner and full glyph, without input.
            if(now<since){token=null;previous=null;return false;}
            if(current!=token||id!=window||y!=scroll||previous==null||!previous.same(next)){
                token=current;window=id;scroll=y;previous=next;since=now;return false;
            }
            return now-since>=500;
        }
    }
    // END KITKAT ACTION SETTLE

    private boolean settledAction(ActionSettle gate,Activity a,TextView view,int scrollId,int owner,Snapshot now){
        boolean[] ready={false};
        main(()->{
            View scroll=a.findViewById(scrollId),decor=a.getWindow().getDecorView();
            IBinder token=view.getWindowToken();
            boolean current=scroll!=null&&a.hasWindowFocus()&&token!=null&&scroll.getWindowToken()==token
                    &&decor.getWindowToken()==token&&!view.isLayoutRequested()
                    &&!scroll.isLayoutRequested()&&!decor.isLayoutRequested();
            ready[0]=gate.ready(SystemClock.uptimeMillis(),owner,current?token:null,
                    current?scroll.getScrollY():0,now);
        });
        return ready[0];
    }

    private Proof painted(Activity a,TextView view,int scrollId,boolean clickable,int expectedConsents){
        long end=SystemClock.uptimeMillis()+6500;
        ActionSettle settle=needsActionSettle(Build.VERSION.SDK_INT,clickable,scrollId,view.getId())
                ?new ActionSettle():null;
        Snapshot prior=null;Bitmap oldFrame=null;double[] oldScore=null;int oldWindow=-1;
        try {
            while(SystemClock.uptimeMillis()<end){
                require(consents(a)==expectedConsents,"both consents unchanged before each real frame");
                int owner=ownedWindow(a);Snapshot now=owner<0?null:snapshot(a,view,scrollId,clickable);
                // A moving or relaid-out label also invalidates any retained frame.
                // This consumes the original deadline, never a second reveal.
                boolean settled=settle==null||settledAction(settle,a,view,scrollId,owner,now);
                if(now!=null&&settled){
                    Bitmap frame=OfflineFeedDeviceEvidence.capture(runner,a);
                    if(frame!=null){
                        boolean retain=false;
                        try{
                            Snapshot after=snapshot(a,view,scrollId,clickable);double[] score=now.target.score(frame);
                            require(consents(a)==expectedConsents&&now.consents==expectedConsents&&
                                    (after==null||after.consents==expectedConsents),"both consents unchanged after each real frame");
                            boolean dimensions=frame.getWidth()==now.surface.w&&frame.getHeight()==now.surface.h;
                            StringBuilder iconDiagnostic=new StringBuilder();
                            boolean icon=now.indicator==null||(dimensions&&now.indicator.painted(frame,iconDiagnostic));
                            boolean good=dimensions&&now.same(after)&&owner==ownedWindow(a)&&score[0]>=.45&&score[1]>=20&&icon;
                            if(now.indicator!=null)note("compact actual indicator="+now.indicator.all.ink.toShortString()+
                                    " checked="+now.indicator.checked+" compositor="+icon+iconDiagnostic);
                            if(!good)note("painted score="+score[0]+","+score[1]+" stable="+now.same(after)+" owner="+owner+" indicator="+icon);
                            if(good&&oldWindow==owner&&prior!=null&&now.same(prior)&&oldScore!=null&&oldFrame!=null&&
                                     beforeManualDeadline(a,end)&&(settle==null||SystemClock.uptimeMillis()<end)){
                                int[] scroll={0};main(()->scroll[0]=((ScrollView)a.findViewById(scrollId)).getScrollY());
                                Proof proof=new Proof(a,owner,scroll[0],now,oldFrame,frame,oldScore,score);
                                oldFrame=null;retain=true;return proof;
                            }
                            if(oldFrame!=null)oldFrame.recycle();oldFrame=good?frame:null;retain=good;
                            prior=good?now:null;oldScore=good?score:null;oldWindow=good?owner:-1;
                        }finally{if(!retain)frame.recycle();}
                    }else{
                        if(oldFrame!=null)oldFrame.recycle();oldFrame=null;prior=null;oldScore=null;oldWindow=-1;
                    }
                }else{
                    if(oldFrame!=null)oldFrame.recycle();oldFrame=null;prior=null;oldScore=null;oldWindow=-1;
                }
                SystemClock.sleep(90);
            }
            throw new AssertionError("two exact owner full-glyph compositor frames not achieved");
        }finally{if(oldFrame!=null)oldFrame.recycle();}
    }

    /** Exact complete layout ink determines possible physical scroll, never substitutes for pixels. */
    public Proof reveal(Activity a,TextView view,int scrollId,boolean clickable){
        int initial=consents(a);
        for(int drag=0;drag<=48;drag++){
            awaitOwner(a);int before=consents(a);
            note("reveal consent-initial="+initial+" actual="+before);
            require(before==initial,"revealing labels must not change either consent");
            Snapshot shown=snapshot(a,view,scrollId,clickable);
            if(shown!=null){
                require(shown.consents==initial,"visible label consent state unchanged");
                Proof proof=painted(a,view,scrollId,clickable,initial);
                if(proof.consents!=initial||consents(a)!=initial){
                    proof.close();throw new AssertionError("both consents must remain unchanged across painted reveal");
                }
                return proof;
            }
            if(drag==48)break;
            note("reveal drag="+drag+" "+geometry(a,view,scrollId));
            Rect area=viewport(a,scrollId);int[] delta={0};String[] inkDiag={""};
            main(()->{
                Surface surf=new Surface(a,scrollId);
                ScreenProfile.Profile geometry=surf.proofProfile(view.getResources().getDisplayMetrics().density);
                OfflineFeedDeviceEvidence.InkShift shift=OfflineFeedDeviceEvidence.scrollTargetInk(view,area,geometry);
                int[] pos=new int[2];view.getLocationOnScreen(pos);
                int target=pos[1]+view.getHeight()/2-area.centerY();
                if(shift!=null&&shift.minimum<=shift.maximum)
                    target=Math.max(shift.minimum,Math.min(shift.maximum,shift.ink.centerY()-(surf.nativeRound||surf.logicalRound?surf.h/2:area.centerY())));
                delta[0]=Math.abs(target)<12?(target<0?-16:16):target;
                inkDiag[0]=shift==null?"layout ink unavailable":"layout ink="+shift.ink.toShortString()+" shift="+shift.minimum+","+shift.maximum;
            });
            note("requested delta="+delta[0]+" "+inkDiag[0]);physicalScroll(a,scrollId,delta[0]);
        }
        throw new AssertionError("full glyph not reached by physical scroll");
    }

    public void tap(Activity a,TextView view,int scrollId){tap(a,view,scrollId,null);}
    public void tap(Activity a,TextView view,int scrollId,Runnable immediatelyBeforeDown){
        try(Proof proof=reveal(a,view,scrollId,true)){
            // One already-required owner/snapshot read; preserve the ordered
            // fail-closed checks and the fixed login/verify pre-touch category.
            boolean sameOwner=proof.window==awaitOwner(a);
            Snapshot actual=sameOwner?snapshot(a,view,scrollId,true):null;
            boolean sameSurface=actual!=null&&proof.snapshot.surface.same(actual.surface);
            boolean sameTarget=sameSurface&&proof.snapshot.target.same(actual.target);
            boolean sameProof=sameTarget&&proof.snapshot.same(actual);
            if(!sameProof&&("tap-login".equals(stage)||"tap-verify".equals(stage))){
                try{note("verify-pre-touch "+(!sameOwner?"owner-changed":actual==null?"snapshot-unavailable":"snapshot-changed"));}
                catch(Throwable unavailable){/* preserve the original first failed proof */}
            }
            require(sameOwner,"same window after painted label");
            require(actual!=null,"complete label still present before touch");
            require(sameSurface,"same viewport before touch");
            require(sameTarget,"same drawn glyph before touch");
            require(sameProof,"exact drawn label at real touch");
            Rect path=pointPath(proof.x,proof.y);
            awaitClearPointer(a,proof.window,path);
            require(proof.snapshot.same(snapshot(a,view,scrollId,true))&&clearPointerNow(a,proof.window,path),
                    "same actual drawn label and unobstructed real touch path");
            int bit=view.getId()==R.id.hiwear_remember?1:view.getId()==R.id.hiwear_trust?2:0;
            int initial=consents(a);
            note("tap point="+proof.x+","+proof.y+" consent-before="+initial+" clicked-bit="+bit);
            require(initial==proof.consents,"both consent states immediately before actual tap");
            if(immediatelyBeforeDown!=null){
                require(proof.snapshot.same(snapshot(a,view,scrollId,true))&&ownedWindow(a)==proof.window&&
                        clearPointerNow(a,proof.window,path)&&consents(a)==initial,"same real submission touch owner before values");
                // Read-only final field assertion is the last main-thread
                // operation before the physical DOWN.
                main(immediatelyBeforeDown);
            }
            if(manualPin!=null||manualNoticeStage(a))manualTapAt(a,proof.window,proof.snapshot.target.x,proof.snapshot.target.y);
            else tapAt(proof.snapshot.target.x,proof.snapshot.target.y);
            if(bit!=0){
                int after=consents(a);note("tap consent-after="+after+" expected="+(initial^bit));
                require(after==(initial^bit),"only the explicitly tapped consent may change");
            }
        }
    }

    private Rect editorHit(Activity a,EditText edit,int scrollId){
        Rect[] hit={null};
        main(()->{
            Rect shown=new Rect(),area=OfflineFeedDeviceEvidence.gestureArea(a,scrollId);Surface surf=new Surface(a,scrollId);
            if(edit.isAttachedToWindow()&&edit.isEnabled()&&childOf(edit,a.findViewById(scrollId))&&
                    OfflineFeedDeviceEvidence.screenBounds(edit,shown)&&shown.intersect(area)&&shown.width()>24&&
                    shown.height()>24&&surf.inside(shown.centerX(),shown.centerY()))hit[0]=shown;
        });
        return hit[0];
    }
    /** Fixture text input focuses through an actual touch, but makes no IME/hint glyph claim. */
    public int focusEditor(Activity a,EditText edit,int scrollId){
        for(int drag=0;drag<36;drag++){
            int id=awaitOwner(a);Rect area=viewport(a,scrollId),hit=editorHit(a,edit,scrollId);
            if(hit!=null&&ownedWindow(a)==id&&hit.equals(editorHit(a,edit,scrollId))){
                Rect path=pointPath(hit.centerX(),hit.centerY());
                awaitClearPointer(a,id,path);
                require(ownedWindow(a)==id&&hit.equals(editorHit(a,edit,scrollId))&&clearPointerNow(a,id,path),
                        "same exact visible editor and unobstructed real touch point");
                int initial=consents(a);IBinder[] token={null};main(()->token[0]=edit.getWindowToken());
                require(token[0]!=null,"actual attached own editor token");
                lastEditorOwner=a;lastEditor=edit;lastEditorToken=token[0];lastEditorWindow=id;
                tapAt(hit.centerX(),hit.centerY());
                require(consents(a)==initial,"editor focus must not change consent");
                return id;
            }
            int[] center={0};main(()->{int[] p=new int[2];edit.getLocationOnScreen(p);center[0]=p[1]+edit.getHeight()/2;});
            note("editor drag="+drag+" "+geometry(a,edit,scrollId));
            int d=center[0]-area.centerY();physicalScroll(a,scrollId,Math.abs(d)<12?(d<0?-16:16):d);
        }
        throw new AssertionError("actual editor focus point not reached");
    }
    private boolean sameEditor(Activity a,EditText edit,int window,Rect expected,boolean full){
        boolean[] valid={false};main(()->{
            View decor=a.getWindow().getDecorView();Rect now=new Rect();decor.getWindowVisibleDisplayFrame(now);
            valid[0]=lastEditorOwner==a&&lastEditor==edit&&lastEditorWindow==window&&lastEditorToken!=null&&
                    !a.isFinishing()&&!a.isDestroyed()&&edit.isAttachedToWindow()&&edit.getRootView()==decor&&
                    edit.getWindowToken()==lastEditorToken&&edit.hasFocus()&&a.getCurrentFocus()==edit&&
                    (!full||(a.hasWindowFocus()&&expected.equals(now)));
        });return valid[0];
    }
    /** KitKat can finish resizing or panning after hideSoftInputFromWindow
     * returns. Wait for the original frame and scroll to settle before reveal. */
    public void awaitKitkatEditorLayout(Activity a,EditText edit,int scrollId,Rect expected,int window){
        long deadline=SystemClock.uptimeMillis()+6000,stableSince=0;
        int previous=Integer.MIN_VALUE;
        int initial=consents(a);
        while(SystemClock.uptimeMillis()<deadline){
            require(consents(a)==initial,"editor layout changed consent");
            if(ownedWindow(a)==window && sameEditor(a,edit,window,expected,true)){
                int[] offset={0};
                main(()->offset[0]=((ScrollView)a.findViewById(scrollId)).getScrollY());
                if(offset[0]!=previous){
                    previous=offset[0];
                    stableSince=SystemClock.uptimeMillis();
                }else if(SystemClock.uptimeMillis()-stableSince>=500)return;
            }else previous=Integer.MIN_VALUE;
            SystemClock.sleep(70);
        }
        throw new AssertionError("KitKat editor window and scroll did not settle");
    }
    private static final class HideRequest {
        final java.util.concurrent.atomic.AtomicInteger result=new java.util.concurrent.atomic.AtomicInteger(-1);
        boolean submitted;
    }
    private HideRequest requestOwnHide(Activity a,EditText edit,int window,Rect expected){
        require(sameEditor(a,edit,window,expected,false),"same genuine own editor token for IME hide");
        HideRequest request=new HideRequest();
        main(()->{
            require(edit.isAttachedToWindow()&&edit.getWindowToken()==lastEditorToken&&a.getCurrentFocus()==edit,
                    "same editor immediately before own-token IME hide");
            Object service=a.getSystemService(android.content.Context.INPUT_METHOD_SERVICE);
            require(service instanceof InputMethodManager,"actual platform input-method manager");
            ResultReceiver result=new ResultReceiver(new Handler(Looper.getMainLooper())){
                @Override protected void onReceiveResult(int code,Bundle data){request.result.set(code);}
            };
            request.submitted=((InputMethodManager)service).hideSoftInputFromWindow(lastEditorToken,0,result);
        });
        note("own-token IME hide submitted="+request.submitted);return request;
    }
    private static final String FIXED_PRIVACY="HiWear 与哔哩账号独立。公开公告无需登录。本机保存的登录状态不进入设置备份。信任本机不能跳过首次两步验证。";
    private static final class ImeMarker {
        final TextView view;final IBinder token;final int line;final OfflineFeedDeviceEvidence.EntryTarget glyph;
        ImeMarker(TextView v,int line,OfflineFeedDeviceEvidence.EntryTarget glyph){
            view=v;token=v.getWindowToken();this.line=line;this.glyph=glyph;
        }
        boolean same(ImeMarker other){
            return other!=null&&view==other.view&&token!=null&&token==other.token&&line==other.line&&glyph.same(other.glyph);
        }
    }

    // BEGIN COMPLETE FIXED IME LINE INK
    static int[] completeImeLineInk(int[] alpha,int w,int h,int top,int bottom,int originX,int originY,
            int shownL,int shownT,int shownR,int shownB,int viewportL,int viewportT,int viewportR,int viewportB,
            int physicalW,int physicalH,boolean nativeRound,boolean logicalRound) {
        if(alpha==null||w<8||h<8||(long)w*h!=alpha.length||top<=0||bottom>=h||bottom-top<4)return null;
        int left=w,right=-1,first=h,last=-1,count=0;
        for(int y=top;y<bottom;y++)for(int x=0;x<w;x++)if(alpha[y*w+x]>=96){
            // Full rendered line band, never crop escaped/cut-off glyph ink to fit.
            if(x==0||x==w-1||y==top||y==bottom-1)return null;
            int px=originX+x,py=originY+y;
            if(px<shownL||px>=shownR||py<shownT||py>=shownB||
                    px<viewportL||px>=viewportR||py<viewportT||py>=viewportB||
                    !physicalInkInside(physicalW,physicalH,nativeRound,logicalRound,px,py))return null;
            left=Math.min(left,x);right=Math.max(right,x+1);first=Math.min(first,y);last=Math.max(last,y+1);count++;
        }
        if(count<8||right-left<8||last-first<3)return null;
        return new int[]{left,first,right,last};
    }
    // END COMPLETE FIXED IME LINE INK

    /** Independent hidden-keyboard compositor witness only. It does NOT prove a
     * complete functional label/whole privacy paragraph, and no editor text
     * is ever used. The exact fixed privacy TextView supplies full real Layout
     * ink for one line, even when other lines are outside a native circular display. */
    private ImeMarker fixedPrivacyLine(Activity a,Surface surface,Rect window){
        if(Build.VERSION.SDK_INT!=30||!surface.nativeRound||surface.logicalRound)return null;
        View v=a.findViewById(R.id.hiwear_account_privacy);
        if(!(v instanceof TextView)||!v.isShown()||!v.isAttachedToWindow()||v.getWindowToken()==null)return null;
        TextView text=(TextView)v;android.text.Layout layout=text.getLayout();
        if(layout==null||!FIXED_PRIVACY.contentEquals(text.getText())||!FIXED_PRIVACY.contentEquals(layout.getText())
                ||layout.getLineCount()<2||layout.getLineEnd(layout.getLineCount()-1)!=FIXED_PRIVACY.length())return null;
        for(View child=v;child!=null;child=child.getParent() instanceof View?(View)child.getParent():null)
            if(!child.getMatrix().isIdentity()||child.getAlpha()<.99f)return null;
        Rect shown=new Rect();
        if(!OfflineFeedDeviceEvidence.screenBounds(text,shown)||!shown.intersect(window)||!shown.intersect(surface.viewport))return null;
        final int margin=3,w=text.getWidth()+2*margin,h=text.getHeight()+2*margin;
        if(w<8||h<8||(long)w*h>200000)return null;
        int[] pos=new int[2];text.getLocationOnScreen(pos);
        int originX=pos[0]-margin,originY=pos[1]-margin;
        int baselineOffset=margin+text.getTotalPaddingTop()-text.getScrollY();
        Bitmap template=Bitmap.createBitmap(w,h,Bitmap.Config.ARGB_8888);
        try{
            Canvas canvas=new Canvas(template);
            canvas.translate(margin+text.getCompoundPaddingLeft()-text.getScrollX(),baselineOffset);
            layout.draw(canvas);
            int[] alpha=new int[w*h];template.getPixels(alpha,0,w,0,0,w,h);
            for(int i=0;i<alpha.length;i++)alpha[i]>>>=24;
            for(int line=0;line<layout.getLineCount();line++){
                int start=layout.getLineStart(line),end=layout.getLineEnd(line);
                if(start<0||end>FIXED_PRIVACY.length()||end<=start||
                        FIXED_PRIVACY.substring(start,end).trim().length()<4||
                        layout.getEllipsisCount(line)!=0||layout.getLineLeft(line)<-1||
                        layout.getLineRight(line)>layout.getWidth()+1)continue;
                int top=baselineOffset+layout.getLineTop(line),bottom=baselineOffset+layout.getLineBottom(line);
                int[] box=completeImeLineInk(alpha,w,h,top,bottom,originX,originY,shown.left,shown.top,shown.right,shown.bottom,
                        surface.viewport.left,surface.viewport.top,surface.viewport.right,surface.viewport.bottom,
                        surface.w,surface.h,surface.nativeRound,surface.logicalRound);
                if(box==null)continue;
                Rect ink=new Rect(originX+box[0],originY+box[1],originX+box[2],originY+box[3]);
                if(!surface.fits(ink,ink.centerX(),ink.centerY()))continue;
                Rect crop=new Rect(ink);crop.inset(-2,-2);
                if(!crop.intersect(shown)||!crop.intersect(originX,originY+top,originX+w,originY+bottom))continue;
                int[] pixels=new int[crop.width()*crop.height()];
                for(int y=0;y<crop.height();y++)for(int x=0;x<crop.width();x++)
                    pixels[y*crop.width()+x]=alpha[(crop.top-originY+y)*w+crop.left-originX+x];
                return new ImeMarker(text,line,new OfflineFeedDeviceEvidence.EntryTarget(shown,shown,ink,crop,pixels));
            }
        }finally{template.recycle();}
        return null;
    }

    private ImeMarker ownMarker(Activity a,int scrollId){
        ImeMarker[] answer={null};
        main(()->{
            Surface s=new Surface(a,scrollId);
            Rect window=new Rect();a.getWindow().getDecorView().getWindowVisibleDisplayFrame(window);
            // Fixed non-secret page labels only. The actual field text is never
            // rendered into a diagnostic marker or exported as proof.
            for(int id:new int[]{R.id.pageName,R.id.hiwear_account_status,R.id.hiwear_account_privacy,
                    R.id.hiwear_remember,R.id.hiwear_trust,R.id.hiwear_login,R.id.hiwear_challenge_title,
                    R.id.hiwear_verify,R.id.hiwear_cancel,R.id.hiwear_query,R.id.hiwear_refresh_files}){
                View v=a.findViewById(id);if(!(v instanceof TextView)||!v.isShown()||!v.isAttachedToWindow())continue;
                OfflineFeedDeviceEvidence.EntryTarget glyph=OfflineFeedDeviceEvidence.completeTextGlyph(a,(TextView)v,
                        s.proofProfile(v.getResources().getDisplayMetrics().density));
                if(glyph!=null&&window.contains(glyph.ink)){answer[0]=new ImeMarker((TextView)v,-1,glyph);return;}
            }
            answer[0]=fixedPrivacyLine(a,s,window);
        });return answer[0];
    }
    /** The stock Wear handwriting surface can cover all pixels while the
     * app's root and visible-window rectangle still appear active (H raw API28).
     * A real same-token hide result, fresh no-IME registry and TWO stable own
     * compositor label frames are prerequisites for any subsequent pointer.
     * Never touch a foreign window or retry an injected gesture. */
    public void awaitWearEditorHidden(Activity a,EditText edit,int scrollId,Rect expected,int owner){
        require(wearEditorWitness(a)&&!expected.isEmpty(),"actual Wear fixture entry viewport");
        int initial=consents(a);
        PointerWindow baseline=Api21.pointer(runner,a,owner,viewportForWindow(a,scrollId));
        ImeHideTransition transition=new ImeHideTransition(baseline.known&&baseline.ownImeRoute,baseline.ime,baseline.imeIds);
        note("IME-hide before-request known="+baseline.known+" ownRoute="+baseline.ownImeRoute+
                " ime="+baseline.ime+" ids="+baseline.imeIds);
        HideRequest request=requestOwnHide(a,edit,owner,expected);
        long end=SystemClock.uptimeMillis()+10000,stableSince=0;
        boolean lateHide=false;
        // Failure-only funnel. No extra UI queries and no IDs, text or input in the receipt.
        int polls=0,accepted=0,exact=0,noIme=0,owned=0,editor=0,marker=0,clear=0,captured=0,painted=0;
        ImeMarker prior=null;
        while(SystemClock.uptimeMillis()<end){
            require(consents(a)==initial,"IME dismissal cannot change either consent");
            Rect path=viewportForWindow(a,scrollId);
            PointerWindow observed=Api21.pointer(runner,a,owner,path);
            int result=request.result.get();
            boolean genuineLate=transition.observe(observed.known&&observed.ownImeRoute,observed.ime,observed.imeIds,
                    request.submitted,result,observed.ime&&observed.ownImeRoute&&sameEditor(a,edit,owner,expected,false),
                    SystemClock.uptimeMillis());
            ownerNote("IME-hide observed result="+result+" accepted="+transition.acceptedResult+" submitted="+request.submitted+
                    " lateHide="+lateHide+" ownRoute="+observed.ownImeRoute+" exact="+observed.exact+" ime="+observed.ime+" ids="+observed.imeIds+
                    " clear="+observed.clear+" registry="+observed.geometry);
            // Never treat the registry lagging the same RESULT_HIDDEN as a
            // second IME. Keep the genuine accepted receipt even if the one
            // independently proved late request is rejected.
            if(genuineLate){
                require(!lateHide,"at most one genuine new-IME hide request");
                lateHide=true;request=requestOwnHide(a,edit,owner,expected);
                prior=null;stableSince=0;SystemClock.sleep(90);continue;
            }
            polls++;
            if(transition.acceptedResult>=0)accepted++;
            if(transition.acceptedResult>=0&&observed.exact)exact++;
            if(transition.acceptedResult>=0&&observed.exact&&!observed.ime)noIme++;
            boolean hasOwner=transition.acceptedResult>=0&&observed.exact&&!observed.ime&&ownedWindow(a)==owner;
            if(hasOwner)owned++;
            if(hasOwner&&sameEditor(a,edit,owner,expected,true)){
                editor++;
                ImeMarker now=ownMarker(a,scrollId);
                if(now!=null)marker++;
                // Only the actually observed marker's ink must be clear here:
                // an unrelated system strip elsewhere is not a keyboard and
                // cannot authorize or veto an as-yet unchosen next touch.
                // Each real subsequent DOWN independently proves its own path.
                PointerWindow beforeMarker=now==null?null:Api21.pointer(runner,a,owner,now.glyph.ink);
                if(beforeMarker!=null&&beforeMarker.clear)clear++;
                Bitmap frame=now==null||beforeMarker==null||!beforeMarker.clear?null:OfflineFeedDeviceEvidence.capture(runner,a);
                boolean good=false;
                if(frame!=null)try{
                    captured++;
                    double[] score=now.glyph.score(frame);
                    ImeMarker after=ownMarker(a,scrollId);
                    PointerWindow fresh=Api21.pointer(runner,a,owner,now.glyph.ink);
                    Surface[] physical={null};main(()->physical[0]=new Surface(a,scrollId));
                    good=now.same(after)&&fresh.clear&&ownedWindow(a)==owner&&sameEditor(a,edit,owner,expected,true)&&
                            score[0]>=.45&&score[1]>=20&&frame.getWidth()==physical[0].w&&frame.getHeight()==physical[0].h;
                    note("IME-hide real own marker score="+score[0]+","+score[1]+" current="+good+
                            " resource="+now.view.getId()+" fixedPrivacyLine="+now.line);
                    if(good)painted++;
                    if(good&&prior!=null&&now.same(prior)&&SystemClock.uptimeMillis()-stableSince>=300){
                        require(consents(a)==initial,"IME hidden evidence consent unchanged");
                        android.util.Log.i("HIWEAR-IME","actual owned input window="+owner+" hiddenResult="+transition.acceptedResult+
                                " latestRequestResult="+result+" lateHide="+lateHide+" unobstructed own compositor pairs=true");
                        return;
                    }
                }finally{frame.recycle();}
                if(good){
                    if(prior==null||!now.same(prior))stableSince=SystemClock.uptimeMillis();
                    prior=now;
                }else{prior=null;stableSince=0;}
            }else{prior=null;stableSince=0;}
            SystemClock.sleep(120);
        }
        note("ime-timeout "+polls+","+accepted+","+exact+","+noIme+","+owned+","+editor+","+marker+","+clear+","+captured+","+painted);
        throw new AssertionError("Wear IME not genuinely hidden with same owned compositor and touch path");
    }
    /** Fixture-only assignment after the successful real hide proof above.
     * The same attached editor and exact registry remain required; no input
     * injection, production IME policy or real credential entry is claimed. */
    public void assignSyntheticAfterWearHide(Activity a,EditText edit,int scrollId,Rect expected,int owner,String fixture){
        Rect hit=editorHit(a,edit,scrollId);
        require(wearEditorWitness(a)&&hit!=null&&sameEditor(a,edit,owner,expected,true)&&ownedWindow(a)==owner&&
                clearPointerNow(a,owner,pointPath(hit.centerX(),hit.centerY())),
                "same actual hidden-IME editor and clear own path for synthetic fixture value");
        main(()->{
            require(sameEditor(a,edit,owner,expected,true)&&hit.equals(editorHit(a,edit,scrollId)),
                    "same focused attached editor at synthetic assignment");
            edit.setText(fixture);
            require(fixture.contentEquals(edit.getText()),"synthetic value retained immediately after hidden-IME assignment");
        });
    }
    private Rect viewportForWindow(Activity a,int scrollId){
        Rect[] path={new Rect()};main(()->path[0]=OfflineFeedDeviceEvidence.gestureArea(a,scrollId));return path[0];
    }
    // BEGIN HIWEAR PHYSICAL STROKE (host-tested exact source)
    static int[] measuredStroke(int lo,int hi,int wanted,int slop,boolean direction){
        if(lo<0||hi<=lo||wanted==0||slop<0||slop>10000||!direction)return null;
        int minimum=Math.max(16,slop+Math.max(8,slop/2)),max=hi-lo;
        if(max<minimum)return null;
        // The requested ink shift is content movement, not raw finger travel. Add
        // actual interception slop, bounded by the already-proven safe viewport.
        int dist=Math.max(minimum,(int)Math.min(Math.abs((long)wanted)+slop+1L,max));
        int from=wanted>0?lo+(max+dist)/2:lo+(max-dist)/2;
        int to=wanted>0?from-dist:from+dist;
        return from>=lo&&from<=hi&&to>=lo&&to<=hi?new int[]{from,to}:null;
    }
    /** Cross interception slop before the final three real MOVE events; a uniformly
     * split tiny drag can cross slop only on its UP-edge and move no content (observed
     * 29px slop, 33px travel on API30). Keep motion inside the same safe line segment. */
    static int[] strokeWaypoints(int from,int to,int slop){
        int sign=to>from?1:to<from?-1:0,dist=Math.abs(to-from),cross=slop+1;
        if(sign==0||slop<0||dist-cross<6)return null;
        int rest=dist-cross;
        return new int[]{from+sign*(cross/2),from+sign*cross,from+sign*(cross+rest/3),
                from+sign*(cross+2*rest/3),to};
    }
    static boolean movedAsRequested(int before,int after,int wanted){
        return wanted>0?after>before:wanted<0&&after<before;
    }
    /** The AOSP API19/21 ScrollView real clamp/touch range subtracts the
     * padded inner height. Its inherited scrollbar predicate may instead use
     * the full viewport and incorrectly report no remaining scroll. */
    static int legacyPaddedRemaining(int height,int topPad,int bottomPad,int childHeight,
                                    int childTop,int childBottom,int y,int wanted){
        if(height<=0||topPad<0||bottomPad<0||childHeight<=0||childTop!=topPad||
                (long)childTop+childHeight!=childBottom||wanted==0||y<0)return -1;
        long inner=(long)height-topPad-bottomPad;
        if(inner<=0)return -1;
        long range=Math.max(0,(long)childHeight-inner);
        if(y>range||range>Integer.MAX_VALUE)return -1;
        return wanted>0?(int)(range-y):y;
    }
    static boolean legacyPaddedFallback(boolean nativeDirection,boolean eligible,int remaining,int slop){
        return !nativeDirection&&eligible&&slop>=0&&remaining>slop;
    }
    static int paddedStrokeIntent(int wanted,int remaining){
        if(wanted==0||remaining<=0)return 0;
        return (wanted>0?1:-1)*(int)Math.min(Math.abs((long)wanted),(long)remaining);
    }
    // END HIWEAR PHYSICAL STROKE
    private static final class ScrollRangeWitness {
        final View scroll,child;
        final int y,slop,remaining,max;
        final boolean nativeDirection,fallback;
        final String geometry;
        ScrollRangeWitness(View scroll,View child,int y,int slop,int remaining,int max,
                           boolean nativeDirection,boolean fallback,String geometry){
            this.scroll=scroll;this.child=child;this.y=y;this.slop=slop;this.remaining=remaining;this.max=max;
            this.nativeDirection=nativeDirection;this.fallback=fallback;this.geometry=geometry;
        }
        boolean allowed(){return nativeDirection||fallback;}
        boolean sameBefore(ScrollRangeWitness next){
            if(next==null||scroll!=next.scroll||y!=next.y||slop!=next.slop||
                    nativeDirection!=next.nativeDirection||fallback!=next.fallback||!next.allowed())return false;
            return !fallback||(child==next.child&&remaining==next.remaining&&max==next.max&&geometry.equals(next.geometry));
        }
    }
    /** Read actual attached one-child legacy account ScrollView; no scrollTo,
     * resources guess or newer/global product path. */
    private ScrollRangeWitness scrollRangeWitness(Activity a,int scrollId,int wanted){
        View view=a.findViewById(scrollId);
        if(view==null||!view.isAttachedToWindow())return null;
        int slop=android.view.ViewConfiguration.get(view.getContext()).getScaledTouchSlop(),y=view.getScrollY();
        boolean nativeDirection=view.canScrollVertically(wanted>0?1:-1);
        boolean eligible=(Build.VERSION.SDK_INT==19||Build.VERSION.SDK_INT==21)&&scrollId==R.id.hiwear_account_scroll&&
                view.getClass()==com.RobinNotBad.BiliClient.ui.widget.RotaryScrollView.class;
        View child=null;int remaining=-1,max=-1;String geometry="native";
        if(eligible){
            ScrollView scroll=(ScrollView)view;
            if(scroll.getChildCount()==1){
                child=scroll.getChildAt(0);
                ViewGroup.LayoutParams params=child.getLayoutParams();
                boolean noMargins=params instanceof ViewGroup.MarginLayoutParams&&
                   ((ViewGroup.MarginLayoutParams)params).topMargin==0&&((ViewGroup.MarginLayoutParams)params).bottomMargin==0;
                boolean simple=child.isAttachedToWindow()&&child.getParent()==scroll&&child.isShown()&&
                    noMargins&&child.getHeight()==child.getMeasuredHeight()&&scroll.getHeight()==scroll.getMeasuredHeight()&&
                    child.getScaleY()==1f&&child.getRotation()==0f&&child.getTranslationY()==0f&&
                    scroll.getScaleY()==1f&&scroll.getRotation()==0f;
                int height=scroll.getHeight(),top=scroll.getPaddingTop(),bottom=scroll.getPaddingBottom();
                if(simple){
                    remaining=legacyPaddedRemaining(height,top,bottom,child.getHeight(),child.getTop(),child.getBottom(),y,wanted);
                    max=legacyPaddedRemaining(height,top,bottom,child.getHeight(),child.getTop(),child.getBottom(),0,1);
                }
                geometry="childH="+child.getHeight()+" childTop="+child.getTop()+" childBottom="+child.getBottom()+
                    " parentH="+height+" pad="+top+","+bottom+" simple="+simple+" remaining="+remaining+" range="+max;
            }else geometry="legacy child count="+scroll.getChildCount();
        }
        return new ScrollRangeWitness(view,child,y,slop,remaining,max,nativeDirection,
                    legacyPaddedFallback(nativeDirection,eligible,remaining,slop),geometry);
    }
    private void physicalScroll(Activity a,int scrollId,int wanted){
        int owner=awaitOwner(a);Rect area=viewport(a,scrollId);
        Surface[] actual={null};main(()->actual[0]=new Surface(a,scrollId));Surface surf=actual[0];
        if(!area.intersect(surf.viewport))throw new AssertionError("no intersecting physical stroke viewport");
        int x=area.centerX(),lo=area.top+2,hi=area.bottom-3;
        while(lo<hi&&!surf.inside(x,lo))lo++;
        while(hi>lo&&!surf.inside(x,hi))hi--;
        ScrollRangeWitness[] first={null};main(()->first[0]=scrollRangeWitness(a,scrollId,wanted));
        ScrollRangeWitness range=first[0];require(range!=null,"attached actual scroller for safe stroke");
        int intended=range.fallback?paddedStrokeIntent(wanted,range.remaining):wanted;
        int[] stroke=measuredStroke(lo,hi,intended,range.slop,range.allowed());
        note("stroke wanted="+wanted+" intended="+intended+" area="+area.toShortString()+" x="+x+" safe="+lo+","+hi+
                " slop="+range.slop+" nativePossible="+range.nativeDirection+" paddedFallback="+range.fallback+
                " possible="+range.allowed()+" priorY="+range.y+" "+range.geometry);
        require(ownedWindow(a)==owner,"same native window before safe scroll");
        require(stroke!=null,"physical safe stroke beyond actual touch slop");
        int from=stroke[0],to=stroke[1];int[] points=strokeWaypoints(from,to,range.slop);
        require(points!=null,"actual stroke has post-interception MOVE distance");
        note("stroke plan from="+from+" to="+to+" moves="+java.util.Arrays.toString(points));
        require(surf.inside(x,from)&&surf.inside(x,to)&&area.contains(x,from)&&area.contains(x,to),"actual stroke endpoints");
        Rect strokePath=new Rect(x,Math.min(from,to),x+1,Math.max(from,to)+1);
        awaitClearPointer(a,owner,strokePath);
        // Accessibility-window lookup may block; recapture the actual attached
        // viewport/region and scroll identity immediately before the DOWN event.
        int[] consentBefore={-1};boolean[] fresh={false};ScrollRangeWitness[] remeasured={null};
        if(range.fallback)require(ownedWindow(a)==owner,"same native old padded scroller before fresh measurement");
        main(()->{
            ScrollRangeWitness now=remeasured[0]=scrollRangeWitness(a,scrollId,wanted);Surface current=new Surface(a,scrollId);
            Rect currentGestures=OfflineFeedDeviceEvidence.gestureArea(a,scrollId);
            fresh[0]=range.sameBefore(now)&&a.hasWindowFocus()&&surf.same(current)&&
                    currentGestures.intersect(current.viewport)&&currentGestures.equals(area)&&
                    current.inside(x,from)&&current.inside(x,to)&&currentGestures.contains(x,from)&&currentGestures.contains(x,to);
            consentBefore[0]=consentsOnMain(a);
        });
        if(range.fallback)note("pre-DOWN old padded geometry same="+fresh[0]+" "+
                (remeasured[0]==null?"no scroller":remeasured[0].geometry+" nativePossible="+remeasured[0].nativeDirection));
        require(fresh[0]&&clearPointerNow(a,owner,strokePath),"physical scroll geometry/owner/path changed before DOWN");
        require(currentManualOwner(a,owner),"manual attachment token before scroll DOWN");
        long down=SystemClock.uptimeMillis();event(down,MotionEvent.ACTION_DOWN,x,from);
        int previous=from;
        for(int y:points){SystemClock.sleep(24);guardManualGesture(a,owner,down,x,previous);event(down,MotionEvent.ACTION_MOVE,x,y);previous=y;}
        // Same tested no-fling real stroke as Stage1: stationary final event and hold.
        SystemClock.sleep(100);guardManualGesture(a,owner,down,x,previous);event(down,MotionEvent.ACTION_MOVE,x,to);
        SystemClock.sleep(40);guardManualGesture(a,owner,down,x,to);event(down,MotionEvent.ACTION_UP,x,to);runner.waitForIdleSync();SystemClock.sleep(90);
        int[] after={0},consentAfter={-1};boolean[] sameScroll={false};
        main(()->{View now=a.findViewById(scrollId);sameScroll[0]=now==range.scroll&&now.isAttachedToWindow();
            if(now!=null)after[0]=now.getScrollY();
            if(range.fallback)sameScroll[0]&=now instanceof ScrollView&&((ScrollView)now).getChildCount()==1&&
                ((ScrollView)now).getChildAt(0)==range.child&&after[0]>=0&&after[0]<=range.max;
            consentAfter[0]=consentsOnMain(a);});
        note("stroke afterY="+after[0]+" (before="+range.y+") consent="+consentBefore[0]+"->"+consentAfter[0]+" sameScroller="+sameScroll[0]);
        require(consentAfter[0]==consentBefore[0],"physical scroll changed explicit consent without a tap");
        require(sameScroll[0]&&ownedWindow(a)==owner&&movedAsRequested(range.y,after[0],wanted),
                "real swipe did not advance the same owned scroll in the requested direction");

    }
    private void guardManualGesture(Activity a,int owner,long down,int x,int y){
        Throwable failure;
        try{
            if(currentManualOwner(a,owner))return;
            failure=new AssertionError("manual attachment token changed during gesture");
        }catch(RuntimeException|Error unavailable){failure=unavailable;}
        // An already-started gesture is cancelled, never completed against
        // another token. A failed observation also cancels; there is no retry,
        // replacement DOWN or foreign click, and the original error survives.
        try{event(down,MotionEvent.ACTION_CANCEL,x,y);}catch(Throwable unavailable){
            if(unavailable!=failure)failure.addSuppressed(unavailable);
        }
        if(failure instanceof RuntimeException)throw (RuntimeException)failure;
        throw (Error)failure;
    }
    private void manualTapAt(Activity a,int owner,int x,int y){
        require(currentManualOwner(a,owner),"manual attachment token before tap DOWN");
        long down=SystemClock.uptimeMillis();event(down,MotionEvent.ACTION_DOWN,x,y);
        guardManualGesture(a,owner,down,x,y);
        event(down,MotionEvent.ACTION_UP,x,y);runner.waitForIdleSync();SystemClock.sleep(80);
    }
    private void tapAt(int x,int y){long down=SystemClock.uptimeMillis();event(down,MotionEvent.ACTION_DOWN,x,y);event(down,MotionEvent.ACTION_UP,x,y);runner.waitForIdleSync();SystemClock.sleep(80);}
    private void event(long down,int action,float x,float y){
        MotionEvent e=MotionEvent.obtain(down,SystemClock.uptimeMillis(),action,x,y,0);e.setSource(InputDevice.SOURCE_TOUCHSCREEN);
        try{runner.sendPointerSync(e);}finally{e.recycle();}
    }
}
