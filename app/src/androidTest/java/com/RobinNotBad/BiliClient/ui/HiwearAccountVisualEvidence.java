package com.RobinNotBad.BiliClient.ui;

import android.app.Activity;
import android.app.Instrumentation;
import android.app.UiAutomation;
import android.graphics.Bitmap;
import android.graphics.Rect;
import android.os.Build;
import android.os.Looper;
import android.os.SystemClock;
import android.view.InputDevice;
import android.view.MotionEvent;
import android.view.View;
import android.view.accessibility.AccessibilityNodeInfo;
import android.widget.CompoundButton;
import android.widget.EditText;
import android.widget.ScrollView;
import android.widget.TextView;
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
    public void stage(String stage){this.stage=stage;note("phase "+stage);}
    public void backupDiagnostic(String diagnostic){note("backup-diagnostic "+diagnostic);}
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
    private int ownedWindow(Activity a){
        int local=decorWindow(a);
        AccessibilityNodeInfo active=runner.getUiAutomation().getRootInActiveWindow();
        if(local<0)local=decorWindow(a); // fresh actual active-root registration may assign the local ID
        if(local<0){if(active!=null)active.recycle();ownerNote("decor unavailable after fresh active-root query");return -1;}
        if(active!=null)try {
            boolean refreshed=active.refresh();int id=active.getWindowId();
            CharSequence pkg=active.getPackageName();
            boolean ours=pkg!=null&&a.getPackageName().contentEquals(pkg),shown=active.isVisibleToUser();
            ownerNote("decor="+local+" root="+id+" pkg="+(pkg==null?"none":pkg)+" refreshed="+refreshed+" visible="+shown);
            if(refreshed)return id==local&&shown&&ours&&decorWindow(a)==local?local:-1;
            // Proven stale/not-refreshable same-package root may be superseded only by a
            // second fresh registry snapshot. A reported foreign owner is never bypassed.
            if(pkg!=null&&!ours)return -1;
        }finally{active.recycle();}
        else ownerNote("decor="+local+" root absent");
        if(Build.VERSION.SDK_INT<21)return -1;
        StringBuilder observed=new StringBuilder();boolean exact=Api21.exact(runner,a,local,observed);
        ownerNote("decor="+local+" interactiveRegistryExact="+exact+" registry="+observed);
        return exact&&decorWindow(a)==local?local:-1;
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
    @androidx.annotation.RequiresApi(21)
    private static final class Api21{
        static boolean clip(ScrollView v){return v.getClipToPadding();}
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
        long end=SystemClock.uptimeMillis()+6500;int last=-1;
        while(SystemClock.uptimeMillis()<end){
            int id=ownedWindow(a);if(id>=0&&last==id)return id;
            last=id;
            if(decorWindow(a)<0&&Build.VERSION.SDK_INT==28)Api28DebugWarning.acknowledge(runner);
            SystemClock.sleep(90);
        }
        throw new AssertionError("no exact active account/announcement window");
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
        boolean inside(int x,int y){
            if(!viewport.contains(x,y))return false;
            if(!nativeRound&&!logicalRound)return true;
            int radius=Math.min(w,h)/2-2;long dx=(long)x-w/2,dy=(long)y-h/2;
            return radius>0 && dx*dx+dy*dy<=(long)radius*radius;
        }
        boolean fits(Rect r,int x,int y){
            return !r.isEmpty() && r.contains(x,y) && inside(x,y) &&
                    inside(r.left,r.top)&&inside(r.left,r.bottom-1)&&inside(r.right-1,r.top)&&inside(r.right-1,r.bottom-1);
        }
        boolean same(Surface b){return b!=null&&w==b.w&&h==b.h&&nativeRound==b.nativeRound&&
                logicalRound==b.logicalRound&&viewport.equals(b.viewport);}
    }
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
    private Snapshot snapshot(Activity a,TextView t,int scrollId,boolean clickable){
        Snapshot[] value={null};
        main(()->{
            if(!t.isShown()||!t.isAttachedToWindow()||!childOf(t,a.findViewById(scrollId))||
                    (clickable&&(!t.isEnabled()||!t.isClickable())))return;
            Surface surface=new Surface(a,scrollId);
            OfflineFeedDeviceEvidence.EntryTarget glyph=OfflineFeedDeviceEvidence.completeTextGlyph(a,t);
            if(glyph!=null&&surface.fits(glyph.ink,glyph.x,glyph.y))
                value[0]=new Snapshot(glyph,t instanceof CompoundButton?(((CompoundButton)t).isChecked()?1:0):-1,surface,consentsOnMain(a));
        });
        return value[0];
    }
    private static final class Snapshot {
        final OfflineFeedDeviceEvidence.EntryTarget target;final int checked,consents;final Surface surface;
        Snapshot(OfflineFeedDeviceEvidence.EntryTarget target,int checked,Surface surface,int consents){
            this.target=target;this.checked=checked;this.surface=surface;this.consents=consents;
        }
        boolean same(Snapshot next){return next!=null&&checked==next.checked&&consents==next.consents&&surface.same(next.surface)&&target.same(next.target);}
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

    private Proof painted(Activity a,TextView view,int scrollId,boolean clickable,int expectedConsents){
        long end=SystemClock.uptimeMillis()+6500;
        Snapshot prior=null;Bitmap oldFrame=null;double[] oldScore=null;int oldWindow=-1;
        try {
            while(SystemClock.uptimeMillis()<end){
                require(consents(a)==expectedConsents,"both consents unchanged before each real frame");
                int owner=ownedWindow(a);Snapshot now=owner<0?null:snapshot(a,view,scrollId,clickable);
                if(now!=null){
                    Bitmap frame=OfflineFeedDeviceEvidence.capture(runner,a);
                    if(frame!=null){
                        boolean retain=false;
                        try{
                            Snapshot after=snapshot(a,view,scrollId,clickable);double[] score=now.target.score(frame);
                            require(consents(a)==expectedConsents&&now.consents==expectedConsents&&
                                    (after==null||after.consents==expectedConsents),"both consents unchanged after each real frame");
                            boolean good=frame.getWidth()==now.surface.w&&frame.getHeight()==now.surface.h&&now.same(after)&&owner==ownedWindow(a)&&score[0]>=.45&&score[1]>=20;
                            if(!good)note("painted score="+score[0]+","+score[1]+" stable="+now.same(after)+" owner="+owner);
                            if(good&&oldWindow==owner&&prior!=null&&now.same(prior)&&oldScore!=null&&oldFrame!=null){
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
                ScreenProfile.Profile geometry=ScreenProfile.of(surf.w,surf.h,ScreenProfile.current(a).density,
                        surf.nativeRound,surf.nativeRound||surf.logicalRound?ScreenProfile.MODE_ROUND:ScreenProfile.MODE_SQUARE,true);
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

    public void tap(Activity a,TextView view,int scrollId){
        try(Proof proof=reveal(a,view,scrollId,true)){
            require(proof.window==awaitOwner(a)&&proof.snapshot.same(snapshot(a,view,scrollId,true)),"exact drawn label at real touch");
            int bit=view.getId()==R.id.hiwear_remember?1:view.getId()==R.id.hiwear_trust?2:0;
            int initial=consents(a);
            note("tap point="+proof.x+","+proof.y+" consent-before="+initial+" clicked-bit="+bit);
            require(initial==proof.consents,"both consent states immediately before actual tap");
            tapAt(proof.snapshot.target.x,proof.snapshot.target.y);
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
    public void focusEditor(Activity a,EditText edit,int scrollId){
        for(int drag=0;drag<36;drag++){
            int id=awaitOwner(a);Rect area=viewport(a,scrollId),hit=editorHit(a,edit,scrollId);
            if(hit!=null&&ownedWindow(a)==id&&hit.equals(editorHit(a,edit,scrollId))){
                int initial=consents(a);
                tapAt(hit.centerX(),hit.centerY());
                require(consents(a)==initial,"editor focus must not change consent");
                return;
            }
            int[] center={0};main(()->{int[] p=new int[2];edit.getLocationOnScreen(p);center[0]=p[1]+edit.getHeight()/2;});
            note("editor drag="+drag+" "+geometry(a,edit,scrollId));
            int d=center[0]-area.centerY();physicalScroll(a,scrollId,Math.abs(d)<12?(d<0?-16:16):d);
        }
        throw new AssertionError("actual editor focus point not reached");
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
    // END HIWEAR PHYSICAL STROKE
    private void physicalScroll(Activity a,int scrollId,int wanted){
        int owner=awaitOwner(a);Rect area=viewport(a,scrollId);
        Surface[] actual={null};main(()->actual[0]=new Surface(a,scrollId));Surface surf=actual[0];
        if(!area.intersect(surf.viewport))throw new AssertionError("no intersecting physical stroke viewport");
        int x=area.centerX(),lo=area.top+2,hi=area.bottom-3;
        while(lo<hi&&!surf.inside(x,lo))lo++;
        while(hi>lo&&!surf.inside(x,hi))hi--;
        int[] slop={0},prior={0};boolean[] direction={false};View[] scrollOwner={null};
        main(()->{View view=scrollOwner[0]=a.findViewById(scrollId);slop[0]=android.view.ViewConfiguration.get(view.getContext()).getScaledTouchSlop();
            prior[0]=view.getScrollY();direction[0]=view.canScrollVertically(wanted>0?1:-1);});
        // Measure actual Android threshold and amount of ink shift, leaving useful
        // post-interception movement within the same real physical viewport.
        int[] stroke=measuredStroke(lo,hi,wanted,slop[0],direction[0]);
        note("stroke wanted="+wanted+" area="+area.toShortString()+" x="+x+" safe="+lo+","+hi+
                " slop="+slop[0]+" possible="+direction[0]+" priorY="+prior[0]);
        require(ownedWindow(a)==owner,"same native window before safe scroll");
        require(stroke!=null,"physical safe stroke beyond actual touch slop");
        int from=stroke[0],to=stroke[1];int[] points=strokeWaypoints(from,to,slop[0]);
        require(points!=null,"actual stroke has post-interception MOVE distance");
        note("stroke plan from="+from+" to="+to+" moves="+java.util.Arrays.toString(points));
        require(surf.inside(x,from)&&surf.inside(x,to)&&area.contains(x,from)&&area.contains(x,to),"actual stroke endpoints");
        // Accessibility-window lookup may block; recapture the actual attached
        // viewport/region and scroll identity immediately before the DOWN event.
        int[] consentBefore={-1};boolean[] fresh={false};
        main(()->{
            View now=a.findViewById(scrollId);Surface current=new Surface(a,scrollId);
            Rect currentGestures=OfflineFeedDeviceEvidence.gestureArea(a,scrollId);
            fresh[0]=now==scrollOwner[0]&&now.isAttachedToWindow()&&a.hasWindowFocus()&&surf.same(current)&&
                    currentGestures.intersect(current.viewport)&&currentGestures.equals(area)&&
                    current.inside(x,from)&&current.inside(x,to)&&currentGestures.contains(x,from)&&currentGestures.contains(x,to)&&
                    android.view.ViewConfiguration.get(now.getContext()).getScaledTouchSlop()==slop[0]&&
                    now.canScrollVertically(wanted>0?1:-1)&&now.getScrollY()==prior[0];
            consentBefore[0]=consentsOnMain(a);
        });
        require(fresh[0],"physical scroll geometry/owner changed before DOWN");
        long down=SystemClock.uptimeMillis();event(down,MotionEvent.ACTION_DOWN,x,from);
        for(int y:points){SystemClock.sleep(24);event(down,MotionEvent.ACTION_MOVE,x,y);}
        // Same tested no-fling real stroke as Stage1: stationary final event and hold.
        SystemClock.sleep(100);event(down,MotionEvent.ACTION_MOVE,x,to);
        SystemClock.sleep(40);event(down,MotionEvent.ACTION_UP,x,to);runner.waitForIdleSync();SystemClock.sleep(90);
        int[] after={0},consentAfter={-1};boolean[] sameScroll={false};
        main(()->{View now=a.findViewById(scrollId);sameScroll[0]=now==scrollOwner[0]&&now.isAttachedToWindow();
            if(now!=null)after[0]=now.getScrollY();consentAfter[0]=consentsOnMain(a);});
        note("stroke afterY="+after[0]+" (before="+prior[0]+") consent="+consentBefore[0]+"->"+consentAfter[0]+" sameScroller="+sameScroll[0]);
        require(consentAfter[0]==consentBefore[0],"physical scroll changed explicit consent without a tap");
        require(sameScroll[0]&&ownedWindow(a)==owner&&movedAsRequested(prior[0],after[0],wanted),
                "real swipe did not advance the same owned scroll in the requested direction");

    }
    private void tapAt(int x,int y){long down=SystemClock.uptimeMillis();event(down,MotionEvent.ACTION_DOWN,x,y);event(down,MotionEvent.ACTION_UP,x,y);runner.waitForIdleSync();SystemClock.sleep(80);}
    private void event(long down,int action,float x,float y){
        MotionEvent e=MotionEvent.obtain(down,SystemClock.uptimeMillis(),action,x,y,0);e.setSource(InputDevice.SOURCE_TOUCHSCREEN);
        try{runner.sendPointerSync(e);}finally{e.recycle();}
    }
}
