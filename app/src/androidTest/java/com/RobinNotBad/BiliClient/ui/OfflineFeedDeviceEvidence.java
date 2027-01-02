package com.RobinNotBad.BiliClient.ui;

import android.app.Activity;
import android.app.Application;
import android.app.Instrumentation;
import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.graphics.Rect;
import android.os.Build;
import android.os.Bundle;
import android.os.Looper;
import android.os.ParcelFileDescriptor;
import android.os.SystemClock;
import android.view.InputDevice;
import android.view.MotionEvent;
import android.view.View;
import android.widget.TextView;

import androidx.recyclerview.widget.RecyclerView;

import com.RobinNotBad.BiliClient.R;
import com.RobinNotBad.BiliClient.activity.video.local.LocalListActivity;
import com.RobinNotBad.BiliClient.util.RoundGeometry;
import com.RobinNotBad.BiliClient.util.ScreenProfile;

import java.io.IOException;
import java.util.Arrays;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.FutureTask;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;

import static org.junit.Assert.*;

/** Real window, compositor, and touch evidence for the offline feed fixture. Never synthesizes screen evidence. */
final class OfflineFeedDeviceEvidence {
    private OfflineFeedDeviceEvidence() { }
    interface Check { boolean get(); }
    interface Save { void proof(Bitmap screenshot,String name); }

    static void main(Runnable action) {
        if (Looper.myLooper()==Looper.getMainLooper()) {action.run();return;}
        FutureTask<Void> work=new FutureTask<>(action,null);
        assertTrue("could not post real UI operation",new android.os.Handler(Looper.getMainLooper()).post(work));
        try {work.get(5,TimeUnit.SECONDS);}
        catch (TimeoutException stuck) {work.cancel(false);throw new AssertionError("actual UI main operation stalled >5s",stuck);}
        catch (InterruptedException interrupted) {work.cancel(false);Thread.currentThread().interrupt();throw new AssertionError("actual UI check interrupted",interrupted);}
        catch (ExecutionException failed) {
            Throwable cause=failed.getCause();
            if(cause instanceof Error)throw (Error)cause;
            if(cause instanceof RuntimeException)throw (RuntimeException)cause;
            throw new AssertionError("actual UI operation failed",cause);
        }
    }
    static boolean await(long timeout,Check check) {
        long deadline=SystemClock.uptimeMillis()+timeout;
        AtomicBoolean done=new AtomicBoolean();
        do {main(()->done.set(check.get()));if(done.get())return true;SystemClock.sleep(90);}
        while(SystemClock.uptimeMillis()<deadline);
        return false;
    }
    static void receipt(Instrumentation inst,String message) {
        Bundle b=new Bundle();b.putString("stream","\n"+message+"\n");inst.sendStatus(2,b);
    }
    /** Global-visible rectangles are root-relative; actual pointer and screenshot coordinates are screen-relative. */
    static boolean screenBounds(View v,Rect r) {
        if(v==null || !v.isShown() || !v.getGlobalVisibleRect(r)){r.setEmpty();return false;}
        int[] root=new int[2];v.getRootView().getLocationOnScreen(root);r.offset(root[0],root[1]);return !r.isEmpty();
    }

    /** Real active test-app window, no injection privilege expansion or unknown overlay input. */
    static void requireOwnedWindow(Instrumentation inst,Activity a) {
        requireOwnedWindow(inst,a,null);
    }
    private static void requireOwnedWindow(Instrumentation inst,Activity a,SquareDownWitness passiveRoot) {
        long end=SystemClock.uptimeMillis()+3000;
        do {
            AtomicBoolean focused=new AtomicBoolean();
            main(()->focused.set(a.hasWindowFocus()&&!a.isFinishing()&&!a.isDestroyed()
                    &&a.getWindow().getDecorView().isAttachedToWindow()&&a.getWindow().getDecorView().isShown()));
            if(focused.get()) {
                android.app.UiAutomation automation=inst.getUiAutomation();
                android.view.accessibility.AccessibilityNodeInfo root=automation.getRootInActiveWindow();
                try {
                    if(root!=null&&root.getPackageName()!=null&&a.getPackageName().contentEquals(root.getPackageName())&&root.isVisibleToUser()){
                        main(()->focused.set(a.hasWindowFocus()&&!a.isFinishing()&&!a.isDestroyed()));
                        if(focused.get()){
                            // Only cache the already-read root ID. Never add a UI query or receipt before DOWN.
                            if(passiveRoot!=null)passiveRoot.remember(automation,root);
                            return;
                        }
                    }
                }finally{if(root!=null)root.recycle();}
            }
            SystemClock.sleep(100);
        }while(SystemClock.uptimeMillis()<end);
        throw new AssertionError("no stable focused same-app active window for physical input");
    }

    /** Intersect actual app recycler, decor visible window and physical system gesture-safe area. */
    static Rect gestureArea(Activity a,int id) {
        Rect area=new Rect(),frame=new Rect();
        View recycler=a.findViewById(id),decor=a.getWindow().getDecorView();
        if(!a.hasWindowFocus()||!decor.isAttachedToWindow()||!screenBounds(recycler,area))return new Rect();
        decor.getWindowVisibleDisplayFrame(frame);
        if(!area.intersect(frame))return new Rect();
        android.util.DisplayMetrics real=new android.util.DisplayMetrics();
        a.getWindowManager().getDefaultDisplay().getRealMetrics(real);
        Rect physical=new Rect(0,0,real.widthPixels,real.heightPixels);
        if(Build.VERSION.SDK_INT>=29)Insets29.reduce(decor,physical);
        return area.intersect(physical)?area:new Rect();
    }

    // BEGIN ENTRY INTERIOR PURE GEOMETRY (host-tested from this exact source).
    static int[] entryInteriorBounds(int left,int top,int right,int bottom,int width,int height,
                                     int insetLeft,int insetTop,int insetRight,int insetBottom,
                                     int slop,float density) {
        if(width<=0||height<=0||slop<=0||Float.isNaN(density)||Float.isInfinite(density)||density<=0
                ||insetLeft<0||insetTop<0||insetRight<0||insetBottom<0)return null;
        // The system edge hit region can be larger than published gesture insets
        // on Wear. Reserve a physical-density and touch-slop based interior too.
        int reserve=Math.max(2*slop+1,Math.round(16f*density));
        int l=Math.max(left,Math.max(insetLeft,reserve));
        int t=Math.max(top,Math.max(insetTop,reserve));
        int r=Math.min(right,width-Math.max(insetRight,reserve));
        int b=Math.min(bottom,height-Math.max(insetBottom,reserve));
        return r>l&&b-t>slop+15?new int[]{l,t,r,b,reserve}:null;
    }
    // END ENTRY INTERIOR PURE GEOMETRY.

    @androidx.annotation.RequiresApi(29)
    private static final class Insets29 {
        static void reduce(View decor,Rect physical) {
            android.view.WindowInsets insets=decor.getRootWindowInsets();
            if(insets==null)return;
            android.graphics.Insets gesture=insets.getSystemGestureInsets();
            physical.set(physical.left+gesture.left,physical.top+gesture.top,physical.right-gesture.right,physical.bottom-gesture.bottom);
        }
        static Rect roundEntryInterior(Activity a,Rect area,int slop) {
            android.view.WindowInsets insets=a.getWindow().getDecorView().getRootWindowInsets();
            assertNotNull("actual round entry window insets unavailable",insets);
            android.graphics.Insets g=insets.getSystemGestureInsets(),m=insets.getMandatorySystemGestureInsets(),
                    t=insets.getTappableElementInsets();
            android.util.DisplayMetrics dm=new android.util.DisplayMetrics();
            a.getWindowManager().getDefaultDisplay().getRealMetrics(dm);
            int[] safe=entryInteriorBounds(area.left,area.top,area.right,area.bottom,dm.widthPixels,dm.heightPixels,
                    Math.max(g.left,Math.max(m.left,t.left)),Math.max(g.top,Math.max(m.top,t.top)),
                    Math.max(g.right,Math.max(m.right,t.right)),Math.max(g.bottom,Math.max(m.bottom,t.bottom)),
                    slop,dm.density);
            assertNotNull("actual app viewport has no gesture-safe interior",safe);
            return new Rect(safe[0],safe[1],safe[2],safe[3]);
        }
    }

    // On API 30 the native clock can resume before the covering Activity leaves
    // the accessibility window registry. Track the transition, then restore the
    // observer before any subsequent frame, ownership or touch assertions.
    static void finishBlocker(Instrumentation inst, Activity blocker, Activity feed) {
        finishBlocker(inst, blocker, feed, false);
    }

    static void finishBlocker(Instrumentation inst, Activity blocker, Activity feed, boolean diagnoseRoundLowZoom) {
        if (Build.VERSION.SDK_INT != 30) {
            main(blocker::finish);
            return;
        }
        try (RoundEntryWindows windows = new RoundEntryWindows(inst)) {
            main(blocker::finish);
            assertTrue("covering cache screen did not retire", await(3000, () ->
                    blocker.isDestroyed() && !blocker.getWindow().getDecorView().isAttachedToWindow()
                    && feed.hasWindowFocus() && !feed.isFinishing() && !feed.isDestroyed()));
            BlockerTrace trace=null;
            if(diagnoseRoundLowZoom)try{trace=new BlockerTrace();}catch(Throwable unavailable){/* keep original gate */}
            boolean refreshedObserver=false;
            long deadline = SystemClock.uptimeMillis() + 3000;
            do {
                int owner = trace==null?PlayerMoreSortTouch.currentWindow(inst, feed)
                        :PlayerMoreSortTouch.currentWindow(inst, feed, trace.initial);
                java.util.List<android.view.accessibility.AccessibilityWindowInfo> snapshot = windows.ui.getWindows();
                BlockerStage stage;
                try {
                    stage=scanBlockerWindows(inst,feed,owner,snapshot,trace);
                    if(stage==BlockerStage.PROVED)return;
                } finally {
                    for (android.view.accessibility.AccessibilityWindowInfo window : snapshot) window.recycle();
                }
                if(trace!=null)trace.rejected(stage);
                if(trace!=null&&!refreshedObserver&&stage==BlockerStage.INITIAL_OWNER
                        &&trace.initial.result==PlayerMoreSortTouch.BlockerOwnerResult.ROOT_HIDDEN){
                    refreshedObserver=true;
                    windows.refreshObserver();
                }
                SystemClock.sleep(90);
            } while (SystemClock.uptimeMillis() < deadline);
            String failure="offline feed did not recover its active application window";
            if(trace!=null)try{failure=trace.describe(failure);}catch(Throwable unavailable){/* retain original failure */}
            fail(failure);
        }
    }

    // BEGIN OFFLINE BLOCKER REGISTRY PROBE (existing short-circuit queries)
    private enum BlockerStage {
        INITIAL_OWNER, REGISTRY_MISSING, REGISTRY_INACTIVE, REGISTRY_UNFOCUSED,
        REGISTRY_NON_APPLICATION, RECHECK_OWNER, PROVED
    }
    private static BlockerStage further(BlockerStage a,BlockerStage b){return a.ordinal()>=b.ordinal()?a:b;}

    private static BlockerStage scanBlockerWindows(Instrumentation inst,Activity feed,int owner,
            java.util.List<android.view.accessibility.AccessibilityWindowInfo> snapshot,BlockerTrace trace) {
        BlockerStage stage=owner<0?BlockerStage.INITIAL_OWNER:BlockerStage.REGISTRY_MISSING;
        for(android.view.accessibility.AccessibilityWindowInfo window:snapshot){
            if(owner<0||window.getId()!=owner)continue;
            stage=further(stage,BlockerStage.REGISTRY_INACTIVE);
            if(!window.isActive())continue;
            stage=further(stage,BlockerStage.REGISTRY_UNFOCUSED);
            if(!window.isFocused())continue;
            stage=further(stage,BlockerStage.REGISTRY_NON_APPLICATION);
            if(window.getType()!=android.view.accessibility.AccessibilityWindowInfo.TYPE_APPLICATION)continue;
            stage=BlockerStage.RECHECK_OWNER;
            int current=trace==null?PlayerMoreSortTouch.currentWindow(inst,feed)
                    :PlayerMoreSortTouch.currentWindow(inst,feed,trace.recheck);
            if(current==owner)return BlockerStage.PROVED;
        }
        return stage;
    }

    /** Records one furthest reached rejection per failed poll. On duplicate
     * candidate entries, the last qualifying recheck is the observed reason.
     * Fixed enum counters only; no window IDs, screenshots, text or metadata. */
    private static final class BlockerTrace {
        private static final int MAX_POLLS=34; // original 3000ms deadline / 90ms sleep
        final PlayerMoreSortTouch.BlockerOwnerProbe initial=new PlayerMoreSortTouch.BlockerOwnerProbe();
        final PlayerMoreSortTouch.BlockerOwnerProbe recheck=new PlayerMoreSortTouch.BlockerOwnerProbe();
        final int[] initialCounts=new int[PlayerMoreSortTouch.BlockerOwnerResult.values().length];
        final int[] registryCounts=new int[BlockerStage.values().length];
        final int[] recheckCounts=new int[PlayerMoreSortTouch.BlockerOwnerResult.values().length];
        int polls;
        boolean invalid;
        void rejected(BlockerStage stage){
            if(polls>=MAX_POLLS||stage==BlockerStage.PROVED){invalid=true;return;}
            polls++;
            if(stage==BlockerStage.INITIAL_OWNER){
                if(initial.result==PlayerMoreSortTouch.BlockerOwnerResult.PROVED)invalid=true;
                initialCounts[initial.result.ordinal()]++;
            }else if(stage==BlockerStage.RECHECK_OWNER){
                // PROVED means another window was proved, not the original owner.
                recheckCounts[recheck.result.ordinal()]++;
            }else registryCounts[stage.ordinal()]++;
        }
        String describe(String original){
            if(invalid||polls<1||polls>MAX_POLLS)return original;
            StringBuilder out=new StringBuilder(original).append(" [blocker-owner-v1 polls=").append(polls);
            for(PlayerMoreSortTouch.BlockerOwnerResult r:PlayerMoreSortTouch.BlockerOwnerResult.values())
                if(initialCounts[r.ordinal()]!=0)out.append(" initial_").append(r.name()).append('=').append(initialCounts[r.ordinal()]);
            for(BlockerStage r:BlockerStage.values())
                if(registryCounts[r.ordinal()]!=0)out.append(" ").append(r.name()).append('=').append(registryCounts[r.ordinal()]);
            for(PlayerMoreSortTouch.BlockerOwnerResult r:PlayerMoreSortTouch.BlockerOwnerResult.values())
                if(recheckCounts[r.ordinal()]!=0)out.append(" recheck_")
                        .append(r==PlayerMoreSortTouch.BlockerOwnerResult.PROVED?"OTHER_PROVED_OWNER":r.name())
                        .append('=').append(recheckCounts[r.ordinal()]);
            return out.append(']').toString();
        }
    }
    // END OFFLINE BLOCKER REGISTRY PROBE

    /** Scope interactive-window observation to a round entry drag or cache return. */
    @androidx.annotation.RequiresApi(29)
    private static final class RoundEntryWindows implements AutoCloseable {
        final android.app.UiAutomation ui;
        final android.accessibilityservice.AccessibilityServiceInfo info;
        final int priorFlags;
        RoundEntryWindows(Instrumentation inst) {
            ui=inst.getUiAutomation();info=ui.getServiceInfo();
            assertNotNull("actual accessibility window service unavailable",info);
            priorFlags=info.flags;
            if((priorFlags&android.accessibilityservice.AccessibilityServiceInfo.FLAG_RETRIEVE_INTERACTIVE_WINDOWS)==0) {
                info.flags=priorFlags|android.accessibilityservice.AccessibilityServiceInfo.FLAG_RETRIEVE_INTERACTIVE_WINDOWS;
                ui.setServiceInfo(info);
            }
        }
        // BEGIN OFFLINE ENTRY OVERLAP DIAGNOSTIC (failure-only local scalars)
        private static final String ENTRY_OVERLAP_ASSERTION="actual round entry path overlaps a higher/ambiguous window";

        private static String entryOverlapFailure(Rect path,Rect bounds,int layer,int ownerLayer){
            try{
                // No window ID, absolute layer, coordinates, type lookup or
                // additional device query. Type was not read for this window.
                long pathWidth=(long)path.right-path.left,pathHeight=(long)path.bottom-path.top;
                long overlapWidth=(long)Math.min(path.right,bounds.right)-Math.max(path.left,bounds.left);
                long overlapHeight=(long)Math.min(path.bottom,bounds.bottom)-Math.max(path.top,bounds.top);
                if(layer<ownerLayer||pathWidth!=1||pathHeight<1||pathHeight>Integer.MAX_VALUE
                        ||overlapWidth!=1||overlapHeight<1||overlapHeight>pathHeight)return ENTRY_OVERLAP_ASSERTION;
                return ENTRY_OVERLAP_ASSERTION+" [entry-overlap-v1 competitor=non-owner type=unobserved layer="
                        +(layer==ownerLayer?"equal":"above")+" overlap="+overlapWidth+"x"+overlapHeight
                        +" path="+pathWidth+"x"+pathHeight+"]";
            }catch(Throwable unavailable){return ENTRY_OVERLAP_ASSERTION;}
        }
        // END OFFLINE ENTRY OVERLAP DIAGNOSTIC

        // API 30 cached AccessibilityWindowInfo fields only, on an ALREADY
        // rejected rectangle overlap. Never changes the decision or queries a
        // fresh root/window. The active registry ID is not the decor's ID.
        private static String entryOverlapWithRegion(Rect path,Rect bounds,int layer,int ownerLayer,
                android.view.accessibility.AccessibilityWindowInfo owner,Rect ownerBounds,
                android.view.accessibility.AccessibilityWindowInfo competitor,int from,int to) {
            String original=entryOverlapFailure(path,bounds,layer,ownerLayer);
            if(Build.VERSION.SDK_INT<30||original.equals(ENTRY_OVERLAP_ASSERTION))return original;
            try{return original+EntryRegion30.describe(owner,ownerBounds,competitor,bounds,path,from,to);}
            catch(Throwable unavailable){return original+" [entry-region-v2 type=unknown display=unknown owner-path=unknown"
                    +" owner-decor=unknown path=unknown down=unknown moves=unknown]";}
        }

        @androidx.annotation.RequiresApi(30)
        private static final class EntryRegion30 {
            private static String type(int value) {
                switch(value) {
                    case android.view.accessibility.AccessibilityWindowInfo.TYPE_APPLICATION:return "application";
                    case android.view.accessibility.AccessibilityWindowInfo.TYPE_INPUT_METHOD:return "input-method";
                    case android.view.accessibility.AccessibilityWindowInfo.TYPE_SYSTEM:return "system";
                    case android.view.accessibility.AccessibilityWindowInfo.TYPE_ACCESSIBILITY_OVERLAY:return "accessibility-overlay";
                    case android.view.accessibility.AccessibilityWindowInfo.TYPE_SPLIT_SCREEN_DIVIDER:return "split-screen-divider";
                    default:return "unknown";
                }
            }
            private static String result(String type,String display,String owner,String path,String down,String moves) {
                return " [entry-region-v2 type="+type+" display="+display+" owner-path="+owner
                        +" owner-decor=unknown path="+path+" down="+down+" moves="+moves+"]";
            }
            private static String unknown(String type,String display) {
                return result(type,display,"unknown","unknown","unknown","unknown");
            }
            static String describe(android.view.accessibility.AccessibilityWindowInfo owner,Rect ownerBounds,
                    android.view.accessibility.AccessibilityWindowInfo competitor,Rect competitorBounds,
                    Rect path,int from,int to) {
                try {
                    if(owner==null||competitor==null||owner==competitor||ownerBounds==null||competitorBounds==null
                            ||path==null||((long)path.right-path.left)!=1||path.top!=Math.min(from,to)
                            ||(long)path.bottom!=(long)Math.max(from,to)+1
                            ||Math.abs((long)to-from)>Integer.MAX_VALUE/7)return unknown("unknown","unknown");
                    String kind=type(competitor.getType());
                    int ownerDisplay=owner.getDisplayId(),otherDisplay=competitor.getDisplayId();
                    if(ownerDisplay<0||otherDisplay<0)return unknown(kind,"unknown");
                    if(ownerDisplay!=otherDisplay)return unknown(kind,"different");
                    android.graphics.Region ownerRegion=new android.graphics.Region();
                    android.graphics.Region competitorRegion=new android.graphics.Region();
                    owner.getRegionInScreen(ownerRegion);
                    competitor.getRegionInScreen(competitorRegion);
                    // Check the same cached objects agree with the bounds that
                    // caused rejection. Empty/inconsistent evidence is unknown.
                    if(ownerRegion.isEmpty()||competitorRegion.isEmpty()
                            ||!ownerBounds.equals(ownerRegion.getBounds())
                            ||!competitorBounds.equals(competitorRegion.getBounds()))return unknown(kind,"same");
                    android.graphics.Region missing=new android.graphics.Region(path);
                    String coverage=missing.op(ownerRegion,android.graphics.Region.Op.DIFFERENCE)?"incomplete":"covered";
                    android.graphics.Region overlap=new android.graphics.Region(competitorRegion);
                    boolean hit=overlap.op(path,android.graphics.Region.Op.INTERSECT);
                    boolean down=competitorRegion.contains(path.left,from);
                    int moves=0;
                    // Same integer sample positions as reach(); still only a
                    // description of the planned gesture, not actual input.
                    for(int n=1;n<=7;n++)if(competitorRegion.contains(path.left,from+(to-from)*n/7))moves++;
                    if(!hit&&(down||moves>0))return unknown(kind,"same");
                    return result(kind,"same",coverage,hit?"intersects":"disjoint",down?"hit":"miss",
                            moves==7?"all":moves==0?"none":"some");
                }catch(Throwable unavailable){return unknown("unknown","unknown");}
            }
        }

        void requirePath(Activity a,int x,int from,int to) {
            android.view.accessibility.AccessibilityNodeInfo active=ui.getRootInActiveWindow();
            assertNotNull("no actual active window for round entry drag",active);
            final int activeId;
            try {
                assertTrue("round entry drag active root is not the actual app",
                        active.isVisibleToUser()&&active.getPackageName()!=null&&a.getPackageName().contentEquals(active.getPackageName()));
                activeId=active.getWindowId();
            } finally {active.recycle();}
            java.util.List<android.view.accessibility.AccessibilityWindowInfo> windows=ui.getWindows();
            assertNotNull("actual interactive windows unavailable",windows);
            try {
                Rect path=new Rect(x,Math.min(from,to),x+1,Math.max(from,to)+1);
                int ownerLayer=Integer.MIN_VALUE; int matches=0;
                android.view.accessibility.AccessibilityWindowInfo owner=null;
                Rect ownerBounds=null;
                for(android.view.accessibility.AccessibilityWindowInfo w:windows)if(w.getId()==activeId){
                    Rect bounds=new Rect();w.getBoundsInScreen(bounds);
                    assertTrue("actual round entry path outside active app window",w.getType()==android.view.accessibility.AccessibilityWindowInfo.TYPE_APPLICATION
                            &&w.isActive()&&bounds.contains(path));ownerLayer=w.getLayer();matches++;
                    owner=w;ownerBounds=bounds;
                }
                assertEquals("actual round entry active app window absent or ambiguous",1,matches);
                for(android.view.accessibility.AccessibilityWindowInfo w:windows){
                    if(w.getId()==activeId)continue;
                    int layer=w.getLayer();
                    if(layer<ownerLayer)continue;
                    Rect bounds=new Rect();w.getBoundsInScreen(bounds);
                    boolean overlap=Rect.intersects(path,bounds);
                    assertFalse(overlap?entryOverlapWithRegion(path,bounds,layer,ownerLayer,owner,ownerBounds,w,from,to):ENTRY_OVERLAP_ASSERTION,overlap);
                }
            } finally {for(android.view.accessibility.AccessibilityWindowInfo w:windows)w.recycle();}
            main(()->assertTrue("actual cache owner lost focus before guarded round drag",
                    a.hasWindowFocus()&&!a.isFinishing()&&!a.isDestroyed()));
        }
        @Override public void close() {
            if(info.flags!=priorFlags){info.flags=priorFlags;ui.setServiceInfo(info);}
        }
        void refreshObserver() {
            int tracking=android.accessibilityservice.AccessibilityServiceInfo.FLAG_RETRIEVE_INTERACTIVE_WINDOWS;
            int active=priorFlags|tracking;
            try {
                info.flags=active&~tracking;
                ui.setServiceInfo(info);
            } finally {
                info.flags=active;
                ui.setServiceInfo(info);
            }
        }
    }

    /** Read-only witness of the exact RecyclerView's movement during injected input. */
    private static final class EntryScrollWitness implements AutoCloseable {
        final AtomicReference<RecyclerView> owner=new AtomicReference<>();
        final AtomicInteger movement=new AtomicInteger();
        final AtomicBoolean armed=new AtomicBoolean();
        final RecyclerView.OnScrollListener observer=new RecyclerView.OnScrollListener(){
            @Override public void onScrolled(RecyclerView rv,int dx,int dy){
                if(armed.get()&&rv==owner.get())movement.addAndGet(dy);
            }
        };
        EntryScrollWitness(Activity a) {
            main(()->{RecyclerView rv=a.findViewById(R.id.recyclerView);assertNotNull("actual entry list absent",rv);
                owner.set(rv);rv.addOnScrollListener(observer);});
        }
        void arm(){movement.set(0);armed.set(true);}
        int requireMovement(Activity a,boolean up) {
            main(()->assertSame("actual entry list changed during drag",owner.get(),a.findViewById(R.id.recyclerView)));
            int dy=movement.get();
            assertTrue("guarded physical entry drag did not move the actual list in requested direction",up?dy>0:dy<0);
            return dy;
        }
        @Override public void close(){main(()->owner.get().removeOnScrollListener(observer));}
    }

    static Bitmap capture(Instrumentation inst,Activity a) {
        android.util.DisplayMetrics metrics=new android.util.DisplayMetrics();
        main(()->a.getWindowManager().getDefaultDisplay().getRealMetrics(metrics));
        return capture(inst,metrics.widthPixels,metrics.heightPixels);
    }

    // Caller may measure these actual display dimensions in its existing before-frame
    // main-thread snapshot. No screenshot rescaling or additional guest main task.
    static Bitmap capture(Instrumentation inst,int width,int height) {
        assertTrue("actual display geometry unavailable",width>0&&height>0);
        AtomicReference<ParcelFileDescriptor> pipe=new AtomicReference<>();
        AtomicBoolean expired=new AtomicBoolean();
        FutureTask<Bitmap> work=new FutureTask<>(()->{
            Bitmap screen;
            // API 19–22 expose the compositor directly. Do not launch a second guest
            // process to deflate a PNG on the oldest single-core emulator.
            if(Build.VERSION.SDK_INT>=23){
                ParcelFileDescriptor fd=inst.getUiAutomation().executeShellCommand("screencap -p");
                pipe.set(fd);
                try(ParcelFileDescriptor.AutoCloseInputStream png=new ParcelFileDescriptor.AutoCloseInputStream(fd)){
                    if(expired.get())return null;
                    screen=android.graphics.BitmapFactory.decodeStream(png);
                }finally{pipe.compareAndSet(fd,null);}
            } else screen=inst.getUiAutomation().takeScreenshot();
            if(expired.get()&&screen!=null){screen.recycle();return null;}
            return screen;
        });
        Thread worker=new Thread(work,"offline-proof-capture");worker.setDaemon(true);worker.start();
        Bitmap frame;
        try{frame=work.get(5,TimeUnit.SECONDS);}
        catch(TimeoutException|InterruptedException stalled){
            expired.set(true);
            ParcelFileDescriptor fd=pipe.getAndSet(null);
            if(fd!=null)try{fd.close();}catch(IOException ignored){}
            work.cancel(true);
            if(stalled instanceof InterruptedException)Thread.currentThread().interrupt();
            throw new AssertionError("real compositor capture stalled >5s",stalled);
        }catch(ExecutionException failed){throw new AssertionError("real compositor capture failed",failed.getCause());}
        if(frame!=null&&(frame.getWidth()!=width||frame.getHeight()!=height)){
            int w=frame.getWidth(),h=frame.getHeight();frame.recycle();
            throw new AssertionError("actual screenshot "+w+"x"+h+" differs from real display "+width+"x"+height);
        }
        return frame;
    }

    static final class Route<T extends Activity> implements Application.ActivityLifecycleCallbacks {
        final Application app; final Class<T> kind;
        final AtomicReference<T> created=new AtomicReference<>(),resumed=new AtomicReference<>();
        final AtomicInteger count=new AtomicInteger(); final StringBuffer history=new StringBuffer();
        Route(Application app,Class<T> kind){this.app=app;this.kind=kind;}
        void register(){app.registerActivityLifecycleCallbacks(this);}
        void unregister(){app.unregisterActivityLifecycleCallbacks(this);}
        boolean focused(){T a=created.get();return count.get()==1&&a!=null&&a==resumed.get()&&a.hasWindowFocus()&&!a.isDestroyed()&&!a.isFinishing();}
        public void onActivityCreated(Activity a,Bundle state){if(kind.isInstance(a)){count.incrementAndGet();created.set(kind.cast(a));history.append("created;");}}
        public void onActivityResumed(Activity a){if(kind.isInstance(a)){resumed.set(kind.cast(a));history.append("resumed;");}}
        public void onActivityPaused(Activity a){if(kind.isInstance(a)){resumed.compareAndSet(kind.cast(a),null);history.append("paused;");}}
        public void onActivityDestroyed(Activity a){if(kind.isInstance(a)){resumed.compareAndSet(kind.cast(a),null);history.append("destroyed;");}}
        public void onActivityStarted(Activity a){}
        public void onActivityStopped(Activity a){}
        public void onActivitySaveInstanceState(Activity a,Bundle b){}
    }
    static boolean inside(Activity a,int x,int y){
        return inside(ScreenProfile.current(a),x,y);
    }
    private static boolean inside(ScreenProfile.Profile p,int x,int y){
        return !p.roundUi||RoundGeometry.isInsideCircle(x,y,p.widthPx/2,p.heightPx/2,Math.max(1,p.radius-2));
    }
    static final class EntryTarget {
        final Rect card,title,ink,crop;final int[] mask;final int x,y;
        EntryTarget(Rect card,Rect title,Rect ink,Rect crop,int[] mask){this.card=card;this.title=title;this.ink=ink;this.crop=crop;this.mask=mask;x=ink.centerX();y=ink.centerY();}
        boolean same(EntryTarget t){return t!=null&&card.equals(t.card)&&title.equals(t.title)&&ink.equals(t.ink)&&crop.equals(t.crop)&&Arrays.equals(mask,t.mask);}
        double[] score(Bitmap screen){
            double best=-1,contrast=-1;
            // One small bulk read, same original compositor pixels and same nine alignments.
            Rect patch=new Rect(crop);patch.inset(-1,-1);
            if(!patch.intersect(0,0,screen.getWidth(),screen.getHeight()))return new double[]{best,contrast};
            int stride=patch.width();int[] pixels=new int[stride*patch.height()];
            screen.getPixels(pixels,0,stride,patch.left,patch.top,patch.width(),patch.height());
            // Same exact integer luminance and nine alignments. Hoist invariant
            // integer mask/luminance work and accumulate exact integer sums; convert
            // once for the original Pearson/contrast arithmetic (all sums < 2^53).
            for(int i=0;i<pixels.length;i++){
                int c=pixels[i];pixels[i]=(((c>>16)&255)+2*((c>>8)&255)+(c&255))/4;
            }
            long maskSum=0,maskSquared=0;
            int n=mask.length,strong=0,clear=0;
            for(int m:mask){
                maskSum+=m;maskSquared+=m*m;
                if(m>=160)strong++;else if(m<=8)clear++;
            }
            if(n==0||strong<8||clear<8)return new double[]{best,contrast};
            double a=maskSum,aa=maskSquared,va=aa-a*a/n;
            if(va<=0)return new double[]{best,contrast};
            Rect display=new Rect(0,0,screen.getWidth(),screen.getHeight());
            for(int dy=-1;dy<=1;dy++)for(int dx=-1;dx<=1;dx++){
                Rect r=new Rect(crop);r.offset(dx,dy);
                if(!display.contains(r))continue;
                long sum=0,squared=0,product=0,in=0,out=0;
                for(int j=0;j<r.height();j++){
                    int pixel=(r.top-patch.top+j)*stride+r.left-patch.left,at=j*r.width();
                    for(int i=0;i<r.width();i++){
                        int m=mask[at+i],v=pixels[pixel+i];
                        sum+=v;squared+=v*v;product+=m*v;
                        if(m>=160)in+=v;else if(m<=8)out+=v;
                    }
                }
                double b=sum,bb=squared,ab=product,vb=bb-b*b/n;
                if(vb<=0)continue;
                double corr=Math.abs((ab-a*b/n)/Math.sqrt(va*vb)),delta=Math.abs((double)in/strong-(double)out/clear);
                if(corr>best){best=corr;contrast=delta;}
            }
            return new double[]{best,contrast};
        }
    }
    static EntryTarget target(LocalListActivity a){
        RecyclerView rv=a.findViewById(R.id.recyclerView);View card=a.findViewById(R.id.local_feed_entry);
        if(!a.hasWindowFocus()||rv==null||rv.getScrollState()!=RecyclerView.SCROLL_STATE_IDLE
                ||card==null||!card.isShown()||!card.isEnabled()||!card.isClickable()||!card.isAttachedToWindow())return null;
        TextView title=card.findViewById(R.id.audioEntryTitle);
        if(title==null||!title.isShown()||!"刷视频".contentEquals(title.getText()))return null;
        android.text.Layout layout=title.getLayout();
        if(layout==null||layout.getLineCount()!=1||layout.getEllipsisCount(0)!=0)return null;
        Rect cardRect=new Rect(),titleRect=new Rect(),listRect=new Rect();
        if(!screenBounds(card,cardRect)||!screenBounds(title,titleRect)||!screenBounds(rv,listRect))return null;
        return glyph(a,title,cardRect,titleRect,listRect,true);
    }

    /** Error hint must be the actual composed terminal glyph, not a previous loading frame.
     *  On tiny circles compare a substantial visible portion, not a claim of full message readability. */
    static EntryTarget terminalGlyph(Activity a){
        View v=a.findViewById(R.id.textPlayHint);
        if(!a.hasWindowFocus()||!(v instanceof TextView)||!v.isShown())return null;
        TextView text=(TextView)v;
        if(!text.getText().toString().contains("上滑跳过"))return null;
        Rect visible=new Rect();
        if(!screenBounds(text,visible))return null;
        return glyph(a,text,visible,visible,visible,false);
    }

    /** Test-only complete label proof for other real focused UI routes. The offline feed
     *  keeps its existing entry/terminal contracts and does not use this wrapper. */
    static EntryTarget completeTextGlyph(Activity a,TextView text) {
        Rect shown=new Rect();
        if (!a.hasWindowFocus() || !screenBounds(text,shown)) return null;
        return glyph(a,text,shown,shown,shown,true);
    }

    /** Same complete-glyph template/scorer for a separately focused, real dialog
     * decor. The caller independently matches its actual accessibility window,
     * so an inactive Activity behind a dialog is never the evidence owner.
     * Existing Activity/Short entry and terminal behavior is unchanged. */
    static EntryTarget completeOwnedTextGlyph(Activity activity,View ownedRoot,TextView text,Rect viewport) {
        if (ownedRoot == null || !ownedRoot.hasWindowFocus() || !ownedRoot.isShown()
                || !ownedRoot.isAttachedToWindow() || text == null || text.getRootView() != ownedRoot
                || !text.isEnabled() || !text.isAttachedToWindow()) return null;
        Rect shown = new Rect();
        if (!screenBounds(text,shown) || viewport == null || !shown.intersect(viewport)) return null;
        return glyph(activity,text,shown,shown,viewport,true);
    }

    /** Stage2 supplies the same attached physical display geometry as its
     * actual viewport, scroll planning and compositor receipts. Other callers
     * retain the existing resource-clamped profile and layout contract. */
    static EntryTarget completeTextGlyph(Activity a,TextView text,ScreenProfile.Profile physical) {
        Rect shown=new Rect();
        if(physical==null||!a.hasWindowFocus()||!screenBounds(text,shown))return null;
        return glyph(a,text,shown,shown,shown,true,physical);
    }

    private static void drawGlyphTile(Bitmap tile,int left,int top,TextView title,android.text.Layout layout,
                                      float sx,float sy) {
        Canvas canvas=new Canvas(tile);
        canvas.translate(-left,-top);canvas.scale(sx,sy);
        canvas.translate(title.getCompoundPaddingLeft()-title.getScrollX(),title.getTotalPaddingTop()-title.getScrollY());
        layout.draw(canvas);
    }

    /** Measure actual layout ink even when clipped, ONLY for choosing a physical scroll.
     * Never use this result for visual/touch acceptance; all pixels of a fresh real frame
     * still go through completeTextGlyph and score. */
    static final class InkShift {
        final Rect ink;
        final int minimum,maximum;
        InkShift(Rect ink,int minimum,int maximum){this.ink=ink;this.minimum=minimum;this.maximum=maximum;}
    }
    static InkShift scrollTargetInk(TextView title,Rect viewport,ScreenProfile.Profile profile) {
        android.text.Layout layout=title.getLayout();
        if(layout==null||layout.getLineCount()<1||layout.getLineEnd(layout.getLineCount()-1)<layout.getText().length())return null;
        for(int line=0;line<layout.getLineCount();line++)if(layout.getEllipsisCount(line)!=0)return null;
        float sx=1,sy=1;
        for(View v=title;v!=null;v=v.getParent() instanceof View?(View)v.getParent():null){
            if(v.getRotation()!=0||v.getRotationX()!=0||v.getRotationY()!=0)return null;
            sx*=v.getScaleX();sy*=v.getScaleY();
        }
        int w=Math.round(title.getWidth()*sx),h=Math.round(title.getHeight()*sy);
        if(w<8||h<8||(long)w*h>200000)return null;
        int[] origin=new int[2];title.getLocationOnScreen(origin);
        Bitmap template=Bitmap.createBitmap(w,h,Bitmap.Config.ARGB_8888);
        try {
            drawGlyphTile(template,0,0,title,layout,sx,sy);
            int[] pixels=new int[w*h];template.getPixels(pixels,0,w,0,0,w,h);
            Rect ink=new Rect();
            int minimum=Integer.MIN_VALUE,maximum=Integer.MAX_VALUE;
            int cx=profile.widthPx/2,cy=profile.heightPx/2,radius=Math.max(1,profile.radius-2);
            boolean possible=true;
            for(int y=0;y<h;y++)for(int x=0;x<w;x++)if((pixels[y*w+x]>>>24)>=96){
                int px=origin[0]+x,py=origin[1]+y;
                ink.union(px,py,px+1,py+1);
                if(px<viewport.left||px>=viewport.right){possible=false;continue;}
                int top=viewport.top,bottom=viewport.bottom-1;
                if(profile.roundUi){
                    int dx=px-cx;
                    if(Math.abs(dx)>radius){possible=false;continue;}
                    int chord=(int)Math.floor(Math.sqrt((long)radius*radius-(long)dx*dx));
                    top=Math.max(top,cy-chord);bottom=Math.min(bottom,cy+chord);
                }
                if(top>bottom){possible=false;continue;}
                // Exact permissible integer upward shifts for this ink pixel.
                // No box approximation with unrelated maximum x and y extrema.
                minimum=Math.max(minimum,py-bottom);
                maximum=Math.min(maximum,py-top);
            }
            if(ink.isEmpty())return null;
            return possible?new InkShift(ink,minimum,maximum):new InkShift(ink,1,0);
        }finally{template.recycle();}
    }

    /** A phone at 1.8x can fit both sort labels, yet its full-width MaterialButton is >200k
     * pixels. Scan the complete original Layout in small strips; never approximate it by
     * a text bounding box, crop an obscured glyph to fit, or allocate the whole large row. */
    private static EntryTarget tiledCompleteGlyph(TextView title,android.text.Layout layout,
            Rect card,Rect shown,Rect list,int[] origin,int w,int h,float sx,float sy,ScreenProfile.Profile profile) {
        if(w>65536||(long)w*h>4000000)return null;
        int stripHeight=Math.min(h,Math.max(1,65536/w));
        Bitmap strip=Bitmap.createBitmap(w,stripHeight,Bitmap.Config.ARGB_8888);
        int[] rgba=new int[w*stripHeight];Rect ink=new Rect();
        try{
            for(int top=0;top<h;top+=stripHeight){
                int rows=Math.min(h-top,stripHeight);
                strip.eraseColor(0);
                drawGlyphTile(strip,0,top,title,layout,sx,sy);
                strip.getPixels(rgba,0,w,0,0,w,rows);
                for(int j=0;j<rows;j++)for(int x=0;x<w;x++)if((rgba[j*w+x]>>>24)>=96){
                    int px=origin[0]+x,py=origin[1]+top+j;
                    if(!shown.contains(px,py)||!card.contains(px,py)||!list.contains(px,py)||!inside(profile,px,py))return null;
                    ink.union(px,py,px+1,py+1);
                }
            }
        }finally{strip.recycle();}
        if(ink.isEmpty()||!inside(profile,ink.centerX(),ink.centerY()))return null;
        Rect crop=new Rect(ink);crop.inset(-3,-3);
        if(!crop.intersect(origin[0],origin[1],origin[0]+w,origin[1]+h)||!crop.intersect(shown)
                ||(long)crop.width()*crop.height()>200000)return null;
        int[] mask=new int[crop.width()*crop.height()];
        Bitmap tile=Bitmap.createBitmap(crop.width(),crop.height(),Bitmap.Config.ARGB_8888);
        try{
            drawGlyphTile(tile,crop.left-origin[0],crop.top-origin[1],title,layout,sx,sy);
            tile.getPixels(mask,0,crop.width(),0,0,crop.width(),crop.height());
            for(int i=0;i<mask.length;i++)mask[i]>>>=24;
            return new EntryTarget(card,shown,ink,crop,mask);
        }finally{tile.recycle();}
    }

    private static EntryTarget glyph(Activity a,TextView title,Rect cardRect,Rect titleRect,Rect listRect,boolean requireAll){
        return glyph(a,title,cardRect,titleRect,listRect,requireAll,ScreenProfile.current(a));
    }
    private static EntryTarget glyph(Activity a,TextView title,Rect cardRect,Rect titleRect,Rect listRect,boolean requireAll,ScreenProfile.Profile profile){
        android.text.Layout layout=title.getLayout();
        if(layout==null||layout.getLineCount()<1)return null;
        if(requireAll&&layout.getLineEnd(layout.getLineCount()-1)<layout.getText().length())return null;
        for(int line=0;line<layout.getLineCount();line++)if(layout.getEllipsisCount(line)!=0)return null;
        float sx=1,sy=1,alpha=1;
        for(View v=title;v!=null;v=v.getParent() instanceof View?(View)v.getParent():null){
            if(v.getRotation()!=0||v.getRotationX()!=0||v.getRotationY()!=0)return null;
            sx*=v.getScaleX();sy*=v.getScaleY();alpha*=v.getAlpha();
        }
        int w=Math.round(title.getWidth()*sx),h=Math.round(title.getHeight()*sy);
        if(w<8||h<8||alpha<.55f)return null;
        int[] origin=new int[2];title.getLocationOnScreen(origin);
        if((long)w*h>200000)return requireAll?tiledCompleteGlyph(title,layout,cardRect,titleRect,listRect,origin,w,h,sx,sy,profile):null;
        Bitmap template=Bitmap.createBitmap(w,h,Bitmap.Config.ARGB_8888);
        try{
            // TEST-ONLY transparent glyph template from actual scaled Layout; never exported as a screenshot.
            drawGlyphTile(template,0,0,title,layout,sx,sy);
            int[] raw=new int[w*h];template.getPixels(raw,0,w,0,0,w,h);
            Rect ink=new Rect();boolean any=false;int allInk=0,visibleInk=0;
            // Geometry is frozen in this main-thread layout snapshot.
            for(int y=0;y<h;y++)for(int x=0;x<w;x++)if((raw[y*w+x]>>>24)>=96){
                int px=origin[0]+x,py=origin[1]+y;
                allInk++;
                if(!titleRect.contains(px,py)||!cardRect.contains(px,py)||!listRect.contains(px,py)||!inside(profile,px,py)){
                    if(requireAll)return null;raw[y*w+x]=0;continue;
                }
                visibleInk++;
                if(!any){ink.set(px,py,px+1,py+1);any=true;}else ink.union(px,py,px+1,py+1);
            }
            if(!any||(!requireAll&&visibleInk<Math.max(16,allInk/3))||!inside(profile,ink.centerX(),ink.centerY()))return null;
            Rect crop=new Rect(ink);crop.inset(-3,-3);
            if(!crop.intersect(origin[0],origin[1],origin[0]+w,origin[1]+h)||!crop.intersect(titleRect))return null;
            int[] mask=new int[crop.width()*crop.height()];
            for(int y=0;y<crop.height();y++)for(int x=0;x<crop.width();x++)mask[y*crop.width()+x]=raw[(crop.top-origin[1]+y)*w+crop.left-origin[0]+x]>>>24;
            return new EntryTarget(cardRect,titleRect,ink,crop,mask);
        }finally{template.recycle();}
    }
    // BEGIN SQUARE DOWN POST-FAILURE DIAGNOSTIC.
    static boolean squareDownScope(int api,boolean physicalRound,int width,int height,int uiMode) {
        return api==30&&!physicalRound&&width==360&&height==360
                &&(uiMode&android.content.res.Configuration.UI_MODE_TYPE_MASK)
                ==android.content.res.Configuration.UI_MODE_TYPE_WATCH;
    }

    private static final class SquareDownWitness {
        android.app.UiAutomation automation;
        int rootId=-1;
        void remember(android.app.UiAutomation ui,android.view.accessibility.AccessibilityNodeInfo root) {
            try{rootId=root.getWindowId();automation=ui;}
            catch(Throwable unavailable){rootId=-1;automation=null;}
        }
    }

    // This is an accessibility-registry observation AFTER the original rejected
    // DOWN, never a claim about the input dispatcher's actual touch target.
    // Do not enable tracking, refresh the observer, poll, or inject additional input.
    @androidx.annotation.RequiresApi(30)
    private static final class SquareDownPost30 {
        private static final String PREFIX="OFFLINE_SQUARE_DOWN_POST_V2 ";
        private static final AtomicBoolean OBSERVER_USED=new AtomicBoolean();
        private static String unknown(String state) {
            return PREFIX+"state="+state+" post-owner-region-at-original-point=unknown"
                    +" post-above-system=unknown post-above-application=unknown post-above-other=unknown post-equal-hit=unknown";
        }
        static String sample(SquareDownWitness before,String expectedPackage,int x,int y) {
            if(before.automation==null||before.rootId<0||x<0||x>=360||y<0||y>=360)
                return unknown("pre-root-unavailable");
            AtomicBoolean cancelled=new AtomicBoolean();
            android.app.UiAutomation ui=before.automation;
            int beforeId=before.rootId;
            // Capture no Activity, exception, or instrumentation receipt in the worker.
            return bounded(()->observe(ui,expectedPackage,beforeId,x,y,cancelled),cancelled,OBSERVER_USED);
        }
        private static String bounded(java.util.concurrent.Callable<String> observation,
                                      AtomicBoolean cancelled,AtomicBoolean used) {
            // A Binder call may ignore interruption. At most one read-only daemon
            // may remain in flight in this process; cancellation bars subsequent reads
            // and only this waiting test thread can attach the returned fixed label.
            if(!used.compareAndSet(false,true))return unknown("observer-already-used");
            FutureTask<String> work=new FutureTask<>(observation);
            Thread worker=new Thread(work,"offline-square-post-down");worker.setDaemon(true);
            try {
                worker.start();
                String label=work.get(250,TimeUnit.MILLISECONDS);
                return label==null?unknown("observation-unavailable"):label;
            } catch(TimeoutException timeout) {
                return unknown("observation-timeout");
            } catch(InterruptedException interrupted) {
                Thread.currentThread().interrupt();
                return unknown("observation-interrupted");
            } catch(ExecutionException|RuntimeException unavailable) {
                return unknown("observation-unavailable");
            } finally {
                cancelled.set(true);work.cancel(true);
            }
        }
        static String observe(android.app.UiAutomation ui,String expectedPackage,int beforeId,int x,int y,
                              AtomicBoolean cancelled) {
            if(beforeId<0||x<0||x>=360||y<0||y>=360||expectedPackage==null)
                return unknown("pre-root-unavailable");
            try {
                if(cancelled.get())return unknown("observation-cancelled");
                android.view.accessibility.AccessibilityNodeInfo root=ui.getRootInActiveWindow();
                if(root==null)return unknown("post-root-unavailable");
                try {
                    if(cancelled.get())return unknown("observation-cancelled");
                    if(!root.isVisibleToUser()||root.getPackageName()==null
                            ||!expectedPackage.contentEquals(root.getPackageName())
                            ||root.getWindowId()!=beforeId)return unknown("post-root-mismatch");
                } finally {root.recycle();}
                if(cancelled.get())return unknown("observation-cancelled");
                android.accessibilityservice.AccessibilityServiceInfo info=ui.getServiceInfo();
                if(cancelled.get())return unknown("observation-cancelled");
                if(info==null)return unknown("tracking-unavailable");
                if((info.flags&android.accessibilityservice.AccessibilityServiceInfo.FLAG_RETRIEVE_INTERACTIVE_WINDOWS)==0)
                    return unknown("tracking-off");
                if(cancelled.get())return unknown("observation-cancelled");
                java.util.List<android.view.accessibility.AccessibilityWindowInfo> windows=ui.getWindows();
                if(windows==null)return unknown("windows-unavailable");
                try {
                    if(cancelled.get())return unknown("observation-cancelled");
                    if(windows.isEmpty()||windows.size()>64)return unknown("windows-unavailable");
                    return describe(windows,beforeId,x,y);
                } finally {
                    for(android.view.accessibility.AccessibilityWindowInfo w:windows)if(w!=null)
                        try{w.recycle();}catch(Throwable unavailable){/* preserve original failure */}
                }
            } catch(Throwable unavailable){return unknown("observation-unavailable");}
        }
        private static String describe(java.util.List<android.view.accessibility.AccessibilityWindowInfo> windows,
                                       int beforeId,int x,int y) {
            android.view.accessibility.AccessibilityWindowInfo owner=null;
            java.util.Set<Integer> ids=new java.util.HashSet<>();
            for(android.view.accessibility.AccessibilityWindowInfo w:windows){
                if(w==null||w.getId()<0||!ids.add(w.getId()))return unknown("ambiguous-registry");
                if(w.getId()==beforeId)owner=w;
            }
            if(owner==null||owner.getType()!=android.view.accessibility.AccessibilityWindowInfo.TYPE_APPLICATION
                    ||!owner.isActive()||!owner.isFocused()||owner.getDisplayId()<0)
                return unknown("owner-unverified");
            android.graphics.Region ownerRegion=region(owner);
            if(ownerRegion==null)return unknown("region-unavailable");
            int aboveSystem=0,aboveApplication=0,aboveOther=0,equalHit=0;
            for(android.view.accessibility.AccessibilityWindowInfo w:windows){
                if(w==owner||w.getLayer()<owner.getLayer())continue;
                int display=w.getDisplayId();
                if(display<0)return unknown("display-unavailable");
                if(display!=owner.getDisplayId())continue;
                android.graphics.Region peer=region(w);
                if(peer==null)return unknown("region-unavailable");
                if(!peer.contains(x,y))continue;
                if(w.getLayer()==owner.getLayer())equalHit++;
                else if(w.getType()==android.view.accessibility.AccessibilityWindowInfo.TYPE_SYSTEM)aboveSystem++;
                else if(w.getType()==android.view.accessibility.AccessibilityWindowInfo.TYPE_APPLICATION)aboveApplication++;
                else aboveOther++;
            }
            return PREFIX+"state=post-registry-same-root post-owner-region-at-original-point="+(ownerRegion.contains(x,y)?"hit":"miss")
                    +" post-above-system="+aboveSystem+" post-above-application="+aboveApplication
                    +" post-above-other="+aboveOther+" post-equal-hit="+equalHit;
        }
        private static android.graphics.Region region(android.view.accessibility.AccessibilityWindowInfo w) {
            Rect bounds=new Rect();w.getBoundsInScreen(bounds);
            android.graphics.Region r=new android.graphics.Region();w.getRegionInScreen(r);
            return !r.isEmpty()&&bounds.equals(r.getBounds())?r:null;
        }
    }
    // END SQUARE DOWN POST-FAILURE DIAGNOSTIC.

    static EntryTarget reach(Instrumentation inst,LocalListActivity a,Save save){
        for(int drag=0;drag<=9;drag++){
            AtomicReference<EntryTarget> stable=new AtomicReference<>();
            if(await(1400,()->{EntryTarget now=target(a),prior=stable.getAndSet(now);return now!=null&&now.same(prior);})){
                EntryTarget t=stable.get();int successive=0;long end=SystemClock.uptimeMillis()+6000;
                do {
                    Bitmap screen=capture(inst,a);
                    if(screen!=null)try{
                        AtomicReference<EntryTarget> now=new AtomicReference<>();main(()->now.set(target(a)));
                        double[] score=t.score(screen);boolean match=t.same(now.get())&&score[0]>=.45&&score[1]>=20;
                        successive=match?successive+1:0;
                        receipt(inst,"OFFLINE_ENTRY_COMPOSITOR score="+score[0]+" contrast="+score[1]+" stable="+successive+" ink="+t.ink);
                        if(successive>=2){save.proof(screen,"entry-before-touch");return t;}
                        if(!match)save.proof(screen,"entry-unmatched");
                    }finally{screen.recycle();}else successive=0;
                    SystemClock.sleep(90);
                }while(SystemClock.uptimeMillis()<end);
            }
            if(drag==9)break;
            requireOwnedWindow(inst,a);
            assertTrue("cache list is settling before actual drag",await(3000,()->a.hasWindowFocus()
                    && a.<RecyclerView>findViewById(R.id.recyclerView).getScrollState()==RecyclerView.SCROLL_STATE_IDLE));
            final boolean[] up={true};final int[] distance={Integer.MAX_VALUE};Rect area=new Rect();
            main(()->{
                RecyclerView rv=a.findViewById(R.id.recyclerView);View card=a.findViewById(R.id.local_feed_entry);
                area.set(gestureArea(a,R.id.recyclerView));
                assertTrue("no same-app physical scroll region",!area.isEmpty());
                if(card==null){up[0]=rv.canScrollVertically(1)&&rv.findViewHolderForAdapterPosition(0)!=null;return;}
                View title=card.findViewById(R.id.audioEntryTitle);if(title==null)title=card;
                int[] xy=new int[2];title.getLocationOnScreen(xy);int y=xy[1]+title.getHeight()/2;
                up[0]=y>area.centerY();distance[0]=Math.abs(y-area.centerY());
            });
            int slop=android.view.ViewConfiguration.get(a).getScaledTouchSlop();
            // Keep the established real modern circular display guard and all
            // square/legacy/forced-shape coordinates exactly as before. The
            // square-watch failure-only observation below is not a new input guard.
            boolean guardedRound=Build.VERSION.SDK_INT>=29&&a.getResources().getConfiguration().isScreenRound();
            Rect safe=new Rect(area);
            if(guardedRound)main(()->safe.set(Insets29.roundEntryInterior(a,area,slop)));
            int x=safe.centerX(),top=safe.top+4,bottom=safe.bottom-5;
            while(top<bottom&&!inside(a,x,top))top++;
            while(bottom>top&&!inside(a,x,bottom))bottom--;
            int span=bottom-top;
            // The 240px round list may have only ~95px after its fixed header. A real
            // 44%-height gesture leaves little motion after slop. Use the available chord.
            int travel=(int)Math.min(span,Math.max(span*2L/3,(long)distance[0]+slop+4));
            assertTrue("visible list lacks effective physical swipe span",travel>slop+6);
            int lo=top+(span-travel)/2,hi=lo+travel,from=up[0]?hi:lo,to=up[0]?lo:hi;
            assertTrue("real scroll endpoints must be physically inside screen",inside(a,x,from)&&inside(a,x,to));
            Bitmap preDrag=capture(inst,a);
            assertNotNull("real pre-drag app frame",preDrag);
            SquareDownWitness squareRoot=Build.VERSION.SDK_INT==30&&!guardedRound
                    &&squareDownScope(Build.VERSION.SDK_INT,guardedRound,
                    preDrag.getWidth(),preDrag.getHeight(),a.getResources().getConfiguration().uiMode)
                    ?new SquareDownWitness():null;
            try{save.proof(preDrag,"entry-last-drag");}finally{preDrag.recycle();}
            requireOwnedWindow(inst,a,squareRoot);
            AtomicReference<Rect> current=new AtomicReference<>();
            main(()->current.set(gestureArea(a,R.id.recyclerView)));
            assertEquals("actual app gesture region changed before injection",area,current.get());
            try(RoundEntryWindows windows=guardedRound?new RoundEntryWindows(inst):null;
                EntryScrollWitness scroll=guardedRound?new EntryScrollWitness(a):null) {
                if(guardedRound) {
                    AtomicReference<Rect> nowSafe=new AtomicReference<>();
                    main(()->nowSafe.set(Insets29.roundEntryInterior(a,gestureArea(a,R.id.recyclerView),slop)));
                    assertEquals("actual system-safe entry path changed before drag",safe,nowSafe.get());
                    assertTrue("entry path not within measured safe viewport",safe.contains(x,from)&&safe.contains(x,to));
                    windows.requirePath(a,x,from,to);
                    receipt(inst,"OFFLINE_ENTRY_SAFE_DRAG rect="+safe+" from="+x+","+from+" to="+x+","+to+" sameAppPath=true");
                }
                receipt(inst,"OFFLINE_ENTRY_PRE_DRAG rect="+area+" from="+x+","+from+" to="+x+","+to+" sameAppFocused=true");
                if(guardedRound)windows.requirePath(a,x,from,to); // Recheck after binder receipts, immediately before DOWN.
                if(guardedRound)scroll.arm();
                long now=SystemClock.uptimeMillis();
                try{pointer(inst,now,MotionEvent.ACTION_DOWN,x,from);}
                catch(SecurityException rejected){
                    if(squareRoot!=null)try{
                        // A sendStatus receipt would add an unbounded Binder write.
                        // Attach only the bounded fixed label to the original trace.
                        AssertionError label=new AssertionError(SquareDownPost30.sample(squareRoot,a.getPackageName(),x,from));
                        label.setStackTrace(new StackTraceElement[0]);
                        rejected.addSuppressed(label);
                    }catch(Throwable unavailable){/* diagnostics must never replace the original exception */}
                    throw rejected;
                }
                for(int n=1;n<=7;n++){SystemClock.sleep(45);pointer(inst,now,MotionEvent.ACTION_MOVE,x,from+(to-from)*n/7);}
                pointer(inst,now,MotionEvent.ACTION_UP,x,to);
                assertTrue("cache RecyclerView did not settle after real drag",await(4000,()->a.hasWindowFocus()&&a.<RecyclerView>findViewById(R.id.recyclerView).getScrollState()==RecyclerView.SCROLL_STATE_IDLE));
                if(guardedRound)receipt(inst,"OFFLINE_ENTRY_SCROLL_WITNESS dy="+scroll.requireMovement(a,up[0])+" actualSameList=true");
                receipt(inst,"OFFLINE_ENTRY_DRAG direction="+(up[0]?"up":"down")+" count="+(drag+1)+" physicalTravel="+travel+" slop="+slop);
            }
        }
        throw new AssertionError("complete composited 刷视频 glyph was not touchable after nine actual drags");
    }
    static void pointer(Instrumentation i,long down,int action,int x,int y){
        MotionEvent e=MotionEvent.obtain(down,SystemClock.uptimeMillis(),action,x,y,0);
        e.setSource(InputDevice.SOURCE_TOUCHSCREEN);try{i.sendPointerSync(e);}finally{e.recycle();}
    }
}
