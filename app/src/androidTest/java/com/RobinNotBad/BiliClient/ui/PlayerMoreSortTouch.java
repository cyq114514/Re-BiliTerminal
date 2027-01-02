package com.RobinNotBad.BiliClient.ui;

import android.app.Activity;
import android.app.Application;
import android.app.Instrumentation;
import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;
import android.graphics.Bitmap;
import android.graphics.Rect;
import android.os.Build;
import android.os.Bundle;
import android.os.SystemClock;
import android.view.InputDevice;
import android.view.KeyEvent;
import android.view.MotionEvent;
import android.view.View;
import android.view.ViewConfiguration;
import android.view.ViewGroup;
import android.view.accessibility.AccessibilityNodeInfo;
import android.widget.TextView;

import androidx.recyclerview.widget.RecyclerView;

import com.RobinNotBad.BiliClient.BuildConfig;
import com.RobinNotBad.BiliClient.BiliTerminal;
import com.RobinNotBad.BiliClient.R;
import com.RobinNotBad.BiliClient.activity.settings.AudioPlayerMoreSortActivity;
import com.RobinNotBad.BiliClient.activity.settings.MusicPlayerMoreSortActivity;
import com.RobinNotBad.BiliClient.activity.settings.SettingSearchActivity;
import com.RobinNotBad.BiliClient.activity.settings.SettingMainActivity;
import com.RobinNotBad.BiliClient.activity.settings.SettingTerminalPlayerActivity;
import com.RobinNotBad.BiliClient.util.PlayerMoreOrder;
import com.RobinNotBad.BiliClient.util.SharedPreferencesUtil;

import java.io.File;
import java.io.FileOutputStream;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Map;
import java.util.concurrent.atomic.AtomicReference;

/** Real settings entry, long-press/drag, continued persistence and original focused app frames. */
public final class PlayerMoreSortTouch {
    public interface Capture { void save(Activity activity, String stage, Bitmap actualFrame) throws Exception; }
    public interface Check { boolean test() throws Exception; }

    public static void require(boolean pass, String message) { if (!pass) throw new AssertionError(message); }

    public static void await(Check check, long millis, String message) throws Exception {
        long end = SystemClock.uptimeMillis() + millis;
        do {
            if (check.test()) return;
            SystemClock.sleep(65);
        } while (SystemClock.uptimeMillis() < end);
        throw new AssertionError(message);
    }

    public static final class Pages implements Application.ActivityLifecycleCallbacks, AutoCloseable {
        private final Application app;
        private final Instrumentation inst;
        public final AtomicReference<Activity> resumed = new AtomicReference<>();
        private final List<Activity> created = Collections.synchronizedList(new ArrayList<>());
        private final StringBuffer history = new StringBuffer();
        private void event(Activity a,String event) { history.append(a.getClass().getSimpleName()).append('@').append(System.identityHashCode(a)).append(':').append(event).append(';'); }
        public Pages(Instrumentation inst) {
            this.inst=inst;
            app = (Application)inst.getTargetContext().getApplicationContext();
            app.registerActivityLifecycleCallbacks(this);
        }
        @Override public void onActivityCreated(Activity a, Bundle state) { created.add(a); event(a,"created"); }
        @Override public void onActivityResumed(Activity a) { resumed.set(a); event(a,"resumed"); }
        @Override public void onActivityPaused(Activity a) { resumed.compareAndSet(a, null); event(a,"paused"); }
        @Override public void onActivityStarted(Activity a) { }
        @Override public void onActivityStopped(Activity a) { }
        @Override public void onActivityDestroyed(Activity a) { resumed.compareAndSet(a, null); event(a,"destroyed"); }
        @Override public void onActivitySaveInstanceState(Activity a, Bundle state) { }

        public Activity await(Instrumentation inst, Class<?> type, Activity notThis) throws Exception {
            AtomicReference<Activity> found = new AtomicReference<>();
            boolean[] warning = {false};
            int[] priorWindow={-1}; Activity[] prior={null};StringBuilder last=new StringBuilder();
            try {
                PlayerMoreSortTouch.await(() -> {
                    Activity a = resumed.get();
                    int window = a != null && a != notThis && type.isInstance(a) ? observeWindow(inst,a,last) : -1;
                    if (window >= 0 && prior[0] == a && priorWindow[0] == window) {
                        found.set(a); return true;
                    }
                    prior[0]=window>=0?a:null; priorWindow[0]=window;
                    // Same explicitly identified Android 9 debug warning, no arbitrary system-dialog dismiss.
                    if (window < 0 && !warning[0] && Build.VERSION.SDK_INT == 28)
                        warning[0] = Api28DebugWarning.acknowledge(inst);
                    return false;
                }, 7000, "did not reach a stable new focused " + type.getSimpleName());
            } catch (AssertionError absent) {
                throw new AssertionError(absent.getMessage()+" "+last+" lifecycle="+history,absent);
            }
            return found.get();
        }
        public int createdCount(Class<?> type) {
            synchronized (created) {
                int count = 0;
                for (Activity a : created) if (type.isInstance(a)) count++;
                return count;
            }
        }
        @Override public void close() throws Exception {
            // These are only the fixture-created setting pages, never the originally opened player.
            List<Activity> owned=new ArrayList<>();
            synchronized(created){
                for(Activity page:created)if(page instanceof SettingMainActivity
                        ||page instanceof SettingTerminalPlayerActivity||page instanceof AudioPlayerMoreSortActivity
                        ||page instanceof MusicPlayerMoreSortActivity)owned.add(page);
            }
            try{
                inst.runOnMainSync(()->{for(Activity page:owned)if(!page.isDestroyed()&&!page.isFinishing())page.finish();});
                PlayerMoreSortTouch.await(()->{
                    boolean[] complete={true};
                    inst.runOnMainSync(()->{for(Activity page:owned)complete[0]&=page.isDestroyed()&&!page.getWindow().getDecorView().isAttachedToWindow();});
                    return complete[0];
                },7000,"fixture-owned setting pages did not retire");
            }finally{app.unregisterActivityLifecycleCallbacks(this);}
        }
    }

    private static Class<?> type(PlayerMoreOrder.Target target) {
        return target == PlayerMoreOrder.Target.AUDIO ? AudioPlayerMoreSortActivity.class : MusicPlayerMoreSortActivity.class;
    }

    private static Rect screen(Activity a) {
        android.util.DisplayMetrics m = new android.util.DisplayMetrics();
        a.getWindowManager().getDefaultDisplay().getRealMetrics(m);
        return new Rect(0, 0, m.widthPixels, m.heightPixels);
    }

    private static Rect visible(Activity a, View v) {
        if (v == null || !v.isShown() || !v.hasWindowFocus() || v.getWidth() == 0) return null;
        Rect r = new Rect();
        if (!v.getGlobalVisibleRect(r)) return null;
        int[] root = new int[2]; v.getRootView().getLocationOnScreen(root);
        r.offset(root[0], root[1]);
        Rect s = screen(a);
        if (!r.intersect(s) || r.width() < 12 || r.height() < 12) return null;
        if (Build.VERSION.SDK_INT >= 23 && a.getResources().getConfiguration().isScreenRound()) {
            double x = r.exactCenterX() - s.exactCenterX(), y = r.exactCenterY() - s.exactCenterY();
            double radius = Math.min(s.width(), s.height()) / 2d - 4;
            if (x*x + y*y >= radius*radius) return null;
        }
        return r;
    }

    public static Rect visible(Instrumentation inst, Activity a, View v) {
        AtomicReference<Rect> result = new AtomicReference<>();
        inst.runOnMainSync(() -> result.set(visible(a, v)));
        return result.get();
    }

    public static Rect reachable(Instrumentation inst, Activity a, View v, View viewport) throws Exception {
        for (int i = 0; i <= 8; i++) {
            Rect hit = visible(inst, a, v);
            if (hit != null && hit.height() >= Math.min(24, v.getHeight())) return hit;
            Rect scroll = visible(inst, a, viewport);
            require(scroll != null, "missing focused scroll viewport");
            int[] pos=new int[2];
            inst.runOnMainSync(()->v.getLocationOnScreen(pos));
            int x=scroll.centerX(), start=scroll.top+scroll.height()*3/4, end=scroll.top+scroll.height()/4;
            // A previously revealed control may now be above the viewport. Use the actual
            // screen coordinates to perform the opposite real gesture instead of scrolling blindly.
            if(pos[1]+v.getHeight()/2<scroll.centerY()){int swap=start;start=end;end=swap;}
            drag(inst,x,start,x,end,0);
        }
        throw new AssertionError("control not reachable by real scroll: " + v.getId());
    }

    public static void event(Instrumentation inst, long down, int action, float x, float y) {
        MotionEvent ev = MotionEvent.obtain(down, SystemClock.uptimeMillis(), action, x, y, 0);
        ev.setSource(InputDevice.SOURCE_TOUCHSCREEN);
        try { inst.sendPointerSync(ev); } finally { ev.recycle(); }
    }

    public static void tap(Instrumentation inst, Rect r) {
        long down = SystemClock.uptimeMillis();
        event(inst, down, MotionEvent.ACTION_DOWN, r.centerX(), r.centerY());
        event(inst, down, MotionEvent.ACTION_UP, r.centerX(), r.centerY());
        inst.waitForIdleSync();
    }

    public static void drag(Instrumentation inst, int x1, int y1, int x2, int y2, long hold) {
        long down = SystemClock.uptimeMillis();
        event(inst, down, MotionEvent.ACTION_DOWN, x1, y1);
        if (hold > 0) SystemClock.sleep(hold);
        for (int step = 1; step <= 20; step++) {
            float f = step / 20f;
            event(inst, down, MotionEvent.ACTION_MOVE, x1 + (x2-x1)*f, y1 + (y2-y1)*f);
            SystemClock.sleep(25);
        }
        SystemClock.sleep(80);
        event(inst, down, MotionEvent.ACTION_UP, x2, y2);
        inst.waitForIdleSync();
    }

    static View findText(View v, String text) {
        return findText(v, View.NO_ID, text);
    }

    static View findText(View v, int id, String text) {
        if (v instanceof TextView && (id == View.NO_ID || v.getId() == id)
                && text.contentEquals(((TextView)v).getText())) return v;
        if (v instanceof ViewGroup) {
            ViewGroup group = (ViewGroup)v;
            for (int i=0; i<group.getChildCount(); i++) {
                View found = findText(group.getChildAt(i), id, text);
                if (found != null) return found;
            }
        }
        return null;
    }

    interface Glyphs { List<OfflineFeedDeviceEvidence.EntryTarget> read(); }

    private static final class Proof implements AutoCloseable {
        final Bitmap frame;
        final List<OfflineFeedDeviceEvidence.EntryTarget> targets;
        final int window;
        Proof(Bitmap frame,List<OfflineFeedDeviceEvidence.EntryTarget> targets,int window) {
            this.frame=frame;this.targets=targets;this.window=window;
        }
        Rect rect(int which) { return new Rect(targets.get(which).title); }
        @Override public void close() { frame.recycle(); }
    }

    private static List<OfflineFeedDeviceEvidence.EntryTarget> labels(Activity a,String... labels) {
        return labels(a, android.R.id.content, View.NO_ID, null, labels);
    }
    private static List<OfflineFeedDeviceEvidence.EntryTarget> labels(Activity a,EntryGlyphProbe probe,String... labels) {
        return labels(a, android.R.id.content, View.NO_ID, probe, labels);
    }
    private static List<OfflineFeedDeviceEvidence.EntryTarget> labels(Activity a, int container, int id, String... labels) {
        return labels(a, container, id, null, labels);
    }
    private static List<OfflineFeedDeviceEvidence.EntryTarget> labels(Activity a, int container, int id,
                                                                      EntryGlyphProbe probe, String... labels) {
        List<OfflineFeedDeviceEvidence.EntryTarget> result=new ArrayList<>();
        for(String label:labels) {
            View v=findText(a.findViewById(container),id,label);
            OfflineFeedDeviceEvidence.EntryTarget t=v instanceof TextView
                    ? OfflineFeedDeviceEvidence.completeTextGlyph(a,(TextView)v):null;
            if(probe!=null)probe.sample(v,t);
            if(t==null)return null;
            result.add(t);
        }
        return result;
    }

    private static List<OfflineFeedDeviceEvidence.EntryTarget> rows(Activity a,PlayerMoreOrder.Target target,List<String> order) {
        RecyclerView list=a.findViewById(R.id.recyclerView);
        if(list==null||list.isComputingLayout()||list.getScrollState()!=RecyclerView.SCROLL_STATE_IDLE)return null;
        List<OfflineFeedDeviceEvidence.EntryTarget> result=new ArrayList<>();
        for(int i=0;i<2;i++){
            RecyclerView.ViewHolder holder=list.findViewHolderForAdapterPosition(i);
            if(holder==null||holder.itemView.getScaleX()!=1f||holder.itemView.getScaleY()!=1f)return null;
            TextView text=holder.itemView.findViewById(R.id.item);
            if(text==null||!target.label(order.get(i)).contentEquals(text.getText()))return null;
            OfflineFeedDeviceEvidence.EntryTarget t=OfflineFeedDeviceEvidence.completeTextGlyph(a,text);
            if(t==null)return null;
            result.add(t);
        }
        return result;
    }

    private static List<OfflineFeedDeviceEvidence.EntryTarget> read(Instrumentation inst,Glyphs provider) {
        AtomicReference<List<OfflineFeedDeviceEvidence.EntryTarget>> result=new AtomicReference<>();
        inst.runOnMainSync(()->result.set(provider.read()));
        return result.get();
    }

    private static boolean same(List<OfflineFeedDeviceEvidence.EntryTarget> a,List<OfflineFeedDeviceEvidence.EntryTarget> b) {
        if(a==null||b==null||a.size()!=b.size())return false;
        for(int i=0;i<a.size();i++)if(!a.get(i).same(b.get(i)))return false;
        return true;
    }

    /** Check actual consecutive full frames, not just focus/layout or the expected label.
     *  A paused activity-transition thumbnail or two overlapping pages must not be a success image.
     *  A small clock digit update may differ; no body region is excluded. */
    private static boolean sameFrame(Bitmap previous,Bitmap frame) {
        if(previous.getWidth()!=frame.getWidth()||previous.getHeight()!=frame.getHeight())return false;
        int w=frame.getWidth(),h=frame.getHeight(),step=Math.max(1,Math.min(w,h)/180);
        long altered=0,all=0,totalDelta=0;
        int[] first=new int[w],second=new int[w];
        for(int y=0;y<h;y+=step){
            previous.getPixels(first,0,w,0,y,w,1);frame.getPixels(second,0,w,0,y,w,1);
            for(int x=0;x<w;x+=step){
            int a=first[x],b=second[x];
            int delta=Math.max(Math.abs(((a>>16)&255)-((b>>16)&255)),
                    Math.max(Math.abs(((a>>8)&255)-((b>>8)&255)),Math.abs((a&255)-(b&255))));
            if(delta>18)altered++;
            totalDelta+=delta; all++;
            }
        }
        return altered*100<all && totalDelta*2<all;
    }

    private static void saveOwnedFailure(Instrumentation inst,Activity a,Capture failure) {
        if(failure==null)return;
        try {
            int window=currentWindow(inst,a);
            if(window<0)return;
            Bitmap frame=OfflineFeedDeviceEvidence.capture(inst,a);
            if(frame!=null)try{if(currentWindow(inst,a)==window)failure.save(a,"readiness-failure",frame);}
            finally{frame.recycle();}
        }catch(Exception|AssertionError failed){android.util.Log.w("AU-QA","sort diagnostic unavailable: "+failed.getClass().getSimpleName());}
    }

    // Additional passive getters piggyback on the original provider's main-thread
    // callback. No added main-thread posts, input, callbacks, retries or waits.
    private static final class EntryGlyphProbe implements Glyphs {
        final Activity a;
        final SortEntryTrace trace=new SortEntryTrace();
        SortEntryTrace.Sample last=SortEntryTrace.NOT_READ;
        EntryGlyphProbe(Activity a){this.a=a;}
        @Override public List<OfflineFeedDeviceEvidence.EntryTarget> read(){
            last=SortEntryTrace.UNAVAILABLE;
            return labels(a,this,"内置播放器设置");
        }
        void sample(View v,OfflineFeedDeviceEvidence.EntryTarget t){
            try {
                Rect shown=new Rect();boolean visible=v!=null&&OfflineFeedDeviceEvidence.screenBounds(v,shown);
                int[] xy={Integer.MIN_VALUE,Integer.MIN_VALUE};if(v!=null)v.getLocationOnScreen(xy);
                View scroll=a.findViewById(R.id.recyclerView);
                if(scroll==null)scroll=a.findViewById(R.id.scrollView);
                int state=scroll instanceof RecyclerView?((RecyclerView)scroll).getScrollState():-1;
                int offset=scroll instanceof RecyclerView?((RecyclerView)scroll).computeVerticalScrollOffset():
                        scroll==null?Integer.MIN_VALUE:scroll.getScrollY();
                SortEntryTrace.Missing reason=t!=null?SortEntryTrace.Missing.PRESENT:
                        v==null?SortEntryTrace.Missing.NO_VIEW:!a.hasWindowFocus()?SortEntryTrace.Missing.FOCUS_LOST:
                        !visible?SortEntryTrace.Missing.NO_VISIBLE_BOUNDS:SortEntryTrace.Missing.GLYPH_REJECTED;
                // Read-only geometry/focus observed after completeTextGlyph in this same
                // provider call. Missing labels describe that observation, not why the
                // earlier glyph decision failed, a terminal state, or a proven root.
                last=new SortEntryTrace.Sample(reason,v,xy[0],xy[1],v==null?-1:v.getWidth(),v==null?-1:v.getHeight(),
                        shown.left,shown.top,shown.right,shown.bottom,state,offset,
                        t==null?-1:t.ink.left,t==null?-1:t.ink.top,t==null?-1:t.ink.right,t==null?-1:t.ink.bottom,
                        v!=null&&v.isAttachedToWindow()?1:0,a.hasWindowFocus()?1:0);
            }catch(RuntimeException|AssertionError|LinkageError|OutOfMemoryError unavailable){trace.unavailable();}
        }
        SortEntryTrace.Observation record(List<OfflineFeedDeviceEvidence.EntryTarget> before,List<OfflineFeedDeviceEvidence.EntryTarget> after,
                boolean frame,int window,int next,SortEntryTrace.Sample b,SortEntryTrace.Sample n,
                boolean sameGlyph,boolean match,boolean stable){
            try{
                boolean geometry=false;
                if(before!=null&&after!=null&&before.size()==1&&after.size()==1){
                    OfflineFeedDeviceEvidence.EntryTarget x=before.get(0),y=after.get(0);
                    geometry=x.card.equals(y.card)&&x.title.equals(y.title)&&x.ink.equals(y.ink)&&x.crop.equals(y.crop);
                }
                return trace.observe(SortEntryTrace.outcome(before!=null,frame,window==next,after!=null,
                        geometry,sameGlyph,match,stable),window,next,b,n);
            }catch(RuntimeException|AssertionError|LinkageError|OutOfMemoryError unavailable){trace.unavailable();return null;}
        }
        void failure(SortEntryTrace.FrameSource source,SortEntryTrace.Observation retained){
            try{for(String line:trace.report(source,retained))android.util.Log.i("AU-QA","SORT_ENTRY "+line);}
            catch(RuntimeException|AssertionError|LinkageError|OutOfMemoryError unavailable){/* original red remains */}
        }
    }
    private static EntryGlyphProbe firstAudioEntryProbe(Activity a,float scale,boolean legacy){
        try{
            if(Build.VERSION.SDK_INT!=30||scale!=1f||legacy||a.getClass()!=SettingMainActivity.class)return null;
            android.util.DisplayMetrics m=new android.util.DisplayMetrics();
            a.getWindowManager().getDefaultDisplay().getRealMetrics(m);
            return SortEntryTrace.admitted(Build.VERSION.SDK_INT,
                    a.getPackageManager().hasSystemFeature("android.hardware.type.watch"),
                    a.getResources().getConfiguration().isScreenRound(),m.widthPixels,m.heightPixels,m.densityDpi,
                    scale,legacy)?new EntryGlyphProbe(a):null;
        }catch(RuntimeException|AssertionError|LinkageError|OutOfMemoryError unavailable){return null;}
    }
    private static Proof settled(Instrumentation inst,Activity a,Glyphs provider,String name,Capture failure) throws Exception {
        EntryGlyphProbe probe=provider instanceof EntryGlyphProbe?(EntryGlyphProbe)provider:null;
        long end=SystemClock.uptimeMillis()+7000;
        Proof prior=null; Bitmap diagnostic=null; String message="no actual focused target";
        SortEntryTrace.Observation retainedObservation=null;
        try {
            do {
                int window=currentWindow(inst,a);
                List<OfflineFeedDeviceEvidence.EntryTarget> before=window>=0?read(inst,provider):null;
                SortEntryTrace.Sample beforeSample=probe==null||window<0?SortEntryTrace.NOT_READ:probe.last;
                if(before==null){
                    if(probe!=null)probe.record(null,null,false,window,-1,beforeSample,SortEntryTrace.NOT_READ,false,false,false);
                    message="window="+window+" complete target glyph not available";
                    if(prior!=null){prior.close();prior=null;}
                    SystemClock.sleep(80);continue;
                }
                Bitmap frame=OfflineFeedDeviceEvidence.capture(inst,a);
                if(frame==null){
                    if(probe!=null)probe.record(before,null,false,window,-1,beforeSample,SortEntryTrace.NOT_READ,false,false,false);
                    if(prior!=null){prior.close();prior=null;}message="null physical frame";continue;}
                int after=currentWindow(inst,a);
                // Preserve the original short-circuit: no extra provider read on window mismatch.
                List<OfflineFeedDeviceEvidence.EntryTarget> afterTargets=window==after?read(inst,provider):null;
                boolean sameGlyph=window==after&&same(before,afterTargets);
                boolean match=sameGlyph;
                StringBuilder scores=new StringBuilder();
                for(OfflineFeedDeviceEvidence.EntryTarget target:before){
                    double[] score=target.score(frame);
                    scores.append(target.ink).append('=').append(score[0]).append('/').append(score[1]).append(' ');
                    match&=score[0]>=.45&&score[1]>=20;
                }
                boolean stable=match&&prior!=null&&prior.window==window&&same(prior.targets,before)&&sameFrame(prior.frame,frame);
                message="window="+window+" after="+after+" glyphs="+scores+" match="+match+" stable="+stable;
                android.util.Log.i("AU-QA","PLAYER_MORE_COMPOSITOR "+name+" "+message);
                SortEntryTrace.Observation frameObservation=probe==null?null:
                        probe.record(before,afterTargets,true,window,after,beforeSample,
                                window==after?probe.last:SortEntryTrace.NOT_READ,sameGlyph,match,stable);
                if(stable){if(prior!=null){prior.close();prior=null;}return new Proof(frame,before,window);}
                if(prior!=null){prior.close();prior=null;}
                if(after==window){
                    if(diagnostic!=null)diagnostic.recycle();
                    diagnostic=frame.copy(Bitmap.Config.ARGB_8888,false);
                    retainedObservation=diagnostic==null?null:frameObservation;
                }
                if(match)prior=new Proof(frame,before,window);else frame.recycle();
                SystemClock.sleep(90);
            }while(SystemClock.uptimeMillis()<end);
            SortEntryTrace.FrameSource frameSource=SortEntryTrace.FrameSource.NONE;
            if(diagnostic!=null&&failure!=null)try{
                failure.save(a,"readiness-failure",diagnostic);
                frameSource=retainedObservation==null?SortEntryTrace.FrameSource.UNBOUND_RETAINED:
                        SortEntryTrace.FrameSource.RETAINED_SAMPLE;
            }catch(Exception|AssertionError failed){
                message+=" diagnostic="+failed.getClass().getSimpleName();
                frameSource=SortEntryTrace.FrameSource.UNBOUND_SAVE_FAILED;
            }
            else {
                saveOwnedFailure(inst,a,failure);
                if(failure!=null)frameSource=SortEntryTrace.FrameSource.UNBOUND_FALLBACK;
            }
            if(probe!=null)probe.failure(frameSource,retainedObservation);
            throw new AssertionError("compositor not settled for "+name+": "+message);
        } finally {if(prior!=null)prior.close();if(diagnostic!=null)diagnostic.recycle();}
    }

    private static void recheck(Instrumentation inst,Activity a,Glyphs provider,Proof proof,String name) {
        require(currentWindow(inst,a)==proof.window&&same(proof.targets,read(inst,provider)),
                "actual settled target changed before physical input "+name);
        android.util.Log.i("AU-QA","PLAYER_MORE_PRE_TOUCH "+name+" window="+proof.window+" glyphs="+proof.targets.get(0).ink);
    }

    private static Proof labelWithScroll(Instrumentation inst, Activity a, String text,Capture failure) throws Exception {
        return labelWithScroll(inst, a, android.R.id.content, View.NO_ID, text, failure, null);
    }

    private static Proof labelWithScroll(Instrumentation inst, Activity a, int container, int id,
                                         String text, Capture failure) throws Exception {
        return labelWithScroll(inst, a, container, id, text, failure, null);
    }

    private static Proof labelWithScroll(Instrumentation inst, Activity a, String text, Capture failure,
                                         EntryGlyphProbe probe) throws Exception {
        return labelWithScroll(inst, a, android.R.id.content, View.NO_ID, text, failure, probe);
    }

    private static Proof labelWithScroll(Instrumentation inst, Activity a, int container, int id,
                                         String text, Capture failure, EntryGlyphProbe probe) throws Exception {
        Glyphs provider=probe==null?()->labels(a,container,id,text):probe;
        for (int i=0; i<=36; i++) {
            if(read(inst,provider)!=null)return settled(inst,a,provider,text,failure);
            View scroll = a.findViewById(R.id.recyclerView);
            if (scroll == null) scroll = a.findViewById(R.id.scrollView);
            if (scroll == null) { SystemClock.sleep(100); continue; }
            Rect viewport = visible(inst, a, scroll);
            if (viewport == null) { SystemClock.sleep(100); continue; }
            ownedWindow(inst,a);
            final View scrollOwner=scroll;
            Rect[] prior={null};
            await(()->{
                Rect now=visible(inst,a,scrollOwner);
                boolean[] idle={true};
                inst.runOnMainSync(()->{if(scrollOwner instanceof RecyclerView)idle[0]=((RecyclerView)scrollOwner).getScrollState()==RecyclerView.SCROLL_STATE_IDLE;});
                boolean stable=idle[0]&&now!=null&&now.equals(prior[0]);
                prior[0]=idle[0]?now:null;return stable;
            },2500,"settings actual scrolling viewport did not settle");
            viewport=prior[0];
            // The hierarchy may have become fully laid out while observing the open transition.
            if(read(inst,provider)!=null)return settled(inst,a,provider,text,failure);
            int[] targetY={Integer.MAX_VALUE};
            inst.runOnMainSync(()->{
                View v=findText(a.findViewById(container),id,text);
                if(v!=null){int[] xy=new int[2];v.getLocationOnScreen(xy);targetY[0]=xy[1]+v.getHeight()/2;}
            });
            int x=viewport.centerX(),top=viewport.top+8,bottom=viewport.bottom-9;
            while(top<bottom&&!OfflineFeedDeviceEvidence.inside(a,x,top))top++;
            while(bottom>top&&!OfflineFeedDeviceEvidence.inside(a,x,bottom))bottom--;
            require(bottom-top>ViewConfiguration.get(a).getScaledTouchSlop(),"no safe real settings scroll span");
            int center=top+(bottom-top)/2,slop=ViewConfiguration.get(a).getScaledTouchSlop();
            // A full-height fling overshoots a partially visible row at 1.8x, then
            // overshoots it in the opposite direction. Advance by the actual residual.
            int dy=targetY[0]==Integer.MAX_VALUE?(bottom-top)/2:targetY[0]-center;
            int span=Math.min(bottom-top,Math.max(2*slop+1,Math.abs(dy)+slop));
            boolean down=dy<0;
            android.util.Log.i("AU-QA","PLAYER_MORE_SCROLL "+text+" viewport="+viewport+" targetY="+targetY[0]+" direction="+(down?"down":"up"));
            drag(inst,x,down?top:bottom,x,down?top+span:bottom-span,0);
        }
        saveOwnedFailure(inst,a,failure);
        throw new AssertionError("setting complete glyph not naturally touch-reachable: " + text);
    }

    // Also used by the real download/storage setting acceptance on the legacy runner.
    public static void tapLabel(Instrumentation inst,Activity a,String text,Capture capture,String stage) throws Exception {
        tapLabel(inst,a,text,capture,stage,null);
    }
    private static void tapLabel(Instrumentation inst,Activity a,String text,Capture capture,String stage,EntryGlyphProbe probe) throws Exception {
        try(Proof proof=labelWithScroll(inst,a,text,capture,probe)) {
            if(capture!=null&&stage!=null)capture.save(a,stage,proof.frame);
            recheck(inst,a,()->labels(a,text),proof,text);
            tap(inst,proof.targets.get(0).ink);
        }
    }

    /** For a screen with repeated text (e.g. search input and result), require the actual result
     * resource in its list throughout reveal, frame proof, pre-touch recheck and physical touch. */
    static void tapScopedLabel(Instrumentation inst, Activity a, int container, int id, String text,
                               Capture capture, String stage) throws Exception {
        require(container != View.NO_ID && id != View.NO_ID, "exact label scope required");
        try (Proof proof = labelWithScroll(inst,a,container,id,text,capture)) {
            if(capture!=null&&stage!=null)capture.save(a,stage,proof.frame);
            recheck(inst,a,()->labels(a,container,id,text),proof,text);
            tap(inst,proof.targets.get(0).ink);
        }
    }

    private static Rect row(Instrumentation inst, Activity a, int position, String expected) {
        AtomicReference<Rect> result = new AtomicReference<>();
        inst.runOnMainSync(() -> {
            RecyclerView list = a.findViewById(R.id.recyclerView);
            if (list == null || list.isComputingLayout()) return;
            RecyclerView.ViewHolder holder = list.findViewHolderForAdapterPosition(position);
            if (holder == null) return;
            TextView text = holder.itemView.findViewById(R.id.item);
            if (text != null && expected.contentEquals(text.getText())
                    && holder.itemView.getScaleX() == 1f && holder.itemView.getScaleY() == 1f)
                result.set(visible(a, text));
        });
        return result.get();
    }

    public static void firstTwo(Instrumentation inst, Activity activity, PlayerMoreOrder.Target target,
                                List<String> order) throws Exception {
        await(() -> row(inst, activity, 0, target.label(order.get(0))) != null
                        && row(inst, activity, 1, target.label(order.get(1))) != null,
                7000, "actual first two rows not visible in saved order: " + order);
        inst.runOnMainSync(() -> {
            com.RobinNotBad.BiliClient.util.ScreenProfile.Profile profile =
                    com.RobinNotBad.BiliClient.util.ScreenProfile.current(activity);
            float sideDp = Math.min(profile.widthPx, profile.heightPx) / profile.density;
            if (!profile.roundUi || SharedPreferencesUtil.getFloat("dpi", 1f) < 1.5f
                    || !(sideDp > 0f && sideDp <= 128f)) return;
            android.util.DisplayMetrics physical = new android.util.DisplayMetrics();
            activity.getWindowManager().getDefaultDisplay().getRealMetrics(physical);
            int touchFloor = Math.round(48f * physical.density);
            float labelPixels = android.util.TypedValue.applyDimension(android.util.TypedValue.COMPLEX_UNIT_SP,
                    14f, activity.getResources().getDisplayMetrics());
            RecyclerView rv = activity.findViewById(R.id.recyclerView);
            for (int i = 0; i < 2; i++) {
                RecyclerView.ViewHolder holder = rv.findViewHolderForAdapterPosition(i);
                require(holder != null, "compact sort row detached " + i);
                TextView text = holder.itemView.findViewById(R.id.item);
                require(text.getHeight() >= touchFloor
                                && Math.abs(text.getTextSize() - labelPixels) <= 1f,
                        "compact round row reduced touch area or font " + i + " height="
                                + text.getHeight() + "/" + touchFloor + " text="
                                + text.getTextSize() + "/" + labelPixels);
            }
        });
    }

    // This is an ordinary scroll, not the held drag used for reordering. Cross
    // the actual platform touch-slop on the very first MOVE, before any long-press
    // recognition can own a small 1.8x scroll. The rest is a real slow stroke.
    private static void scrollPairStroke(Instrumentation inst,int x,int y1,int y2,int slop) {
        long down=SystemClock.uptimeMillis();
        int direction=y2>y1?1:-1;
        int crossing=y1+direction*(slop+1);
        require(Math.abs(y2-y1)>slop+1,"pair scroll has no movement beyond touch slop");
        event(inst,down,MotionEvent.ACTION_DOWN,x,y1);
        event(inst,down,MotionEvent.ACTION_MOVE,x,crossing);
        for(int step=1;step<=20;step++){
            event(inst,down,MotionEvent.ACTION_MOVE,x,crossing+(y2-crossing)*step/20f);
            SystemClock.sleep(25);
        }
        // Avoid a fling without any programmatic scroll or fake layout callback.
        SystemClock.sleep(80);
        event(inst,down,MotionEvent.ACTION_UP,x,y2);
        inst.waitForIdleSync();
    }

    private static int[] pairScrollState(Instrumentation inst,Activity a) {
        int[] state={Integer.MIN_VALUE,Integer.MIN_VALUE,-1,-1};
        inst.runOnMainSync(()->{
            RecyclerView list=a.findViewById(R.id.recyclerView);
            if(list==null)return;
            state[2]=list.computeVerticalScrollOffset();state[3]=list.getScrollState();
            for(int i=0;i<2;i++){
                RecyclerView.ViewHolder h=list.findViewHolderForAdapterPosition(i);
                if(h==null)continue;
                int[] pos=new int[2];h.itemView.getLocationOnScreen(pos);state[i]=pos[1];
            }
        });
        return state;
    }

    /** Center the actual two text rows by a short normal scroll if the next row is cut by
     * the physical bottom edge at 1.8x. Do not drag/drop until both original glyphs fit. */
    private static void revealPair(Instrumentation inst,Activity a,PlayerMoreOrder.Target target,
                                   List<String> order) throws Exception {
        for(int attempt=0;attempt<2;attempt++){
            if(read(inst,()->rows(a,target,order))!=null)return;
            final OfflineFeedDeviceEvidence.InkShift[] ink={null,null};
            final Rect bounds=visible(inst,a,a.findViewById(R.id.recyclerView));
            if(bounds==null)return;
            inst.runOnMainSync(()->{
                RecyclerView rv=a.findViewById(R.id.recyclerView);
                Rect now=visible(a,rv);
                if(!bounds.equals(now))return;
                com.RobinNotBad.BiliClient.util.ScreenProfile.Profile profile=com.RobinNotBad.BiliClient.util.ScreenProfile.current(a);
                for(int i=0;i<2;i++){
                    RecyclerView.ViewHolder h=rv.findViewHolderForAdapterPosition(i);
                    if(h==null||h.itemView.getScaleX()!=1f||h.itemView.getScaleY()!=1f)return;
                    TextView v=h.itemView.findViewById(R.id.item);
                    if(!target.label(order.get(i)).contentEquals(v.getText()))return;
                    ink[i]=OfflineFeedDeviceEvidence.scrollTargetInk(v,bounds,profile);
                }
            });
            if(ink[0]==null||ink[1]==null){diagnostic(inst,"PLAYER_MORE_PAIR_MEASURE_UNAVAILABLE attempt="+attempt+" first="+(ink[0]!=null)+" second="+(ink[1]!=null)+" viewport="+bounds);return;}
            int x=bounds.centerX(),top=bounds.top+8,bottom=bounds.bottom-9;
            while(top<bottom&&!OfflineFeedDeviceEvidence.inside(a,x,top))top++;
            while(bottom>top&&!OfflineFeedDeviceEvidence.inside(a,x,bottom))bottom--;
            int slop=ViewConfiguration.get(a).getScaledTouchSlop();
            // Intersection of the legal upward shifts of every original ink pixel on both
            // fully drawn rows. The helper does NOT crop the template to the current viewport.
            int minShift=Math.max(ink[0].minimum,ink[1].minimum);
            int maxShift=Math.min(ink[0].maximum,ink[1].maximum);
            diagnostic(inst,"PLAYER_MORE_PAIR_GEOMETRY attempt="+attempt+" viewport="+bounds+" ink="+ink[0].ink+","+ink[1].ink
                    +" possible="+(minShift<=maxShift)+" shifts="+minShift+".."+maxShift);
            if(minShift>maxShift)return; // actual geometry cannot fit both; let unchanged visual gate fail
            int delta=minShift+(maxShift-minShift)/2;
            if(delta==0||bottom-top<2*slop+1)return;
            int span=Math.min(bottom-top,Math.max(slop+2,Math.abs(delta)+slop+1));
            if(span<=slop+1)return;
            int window=ownedWindow(inst,a);
            int[] before=pairScrollState(inst,a);
            require(currentWindow(inst,a)==window,"pair scroll owner changed before physical input");
            diagnostic(inst,"PLAYER_MORE_PAIR phase=before direction="+(delta>0?"up":"down")+" dy="+delta
                    +" actualStroke="+span+" firstMove="+(slop+1)+" rowY0,rowY1,offset,scrollState="+java.util.Arrays.toString(before));
            long started=SystemClock.uptimeMillis();
            scrollPairStroke(inst,x,delta>0?bottom:top,delta>0?bottom-span:top+span,slop);
            int[] after=pairScrollState(inst,a);
            diagnostic(inst,"PLAYER_MORE_PAIR phase=after elapsedMs="+(SystemClock.uptimeMillis()-started)
                    +" rowY0,rowY1,offset,scrollState="+java.util.Arrays.toString(after)+" window="+currentWindow(inst,a));
            require(currentWindow(inst,a)==window,"pair scroll owner changed after physical input");
        }
    }

    private static void cancelDrag(Instrumentation inst, Activity a, PlayerMoreOrder.Target target,Capture capture) throws Exception {
        List<String> original=PlayerMoreOrder.ids(target,PlayerMoreOrder.stored(target));
        Object stored=SharedPreferencesUtil.getSharedPreferences().getAll().get(target.key);
        firstTwo(inst,a,target,original);
        revealPair(inst,a,target,original);
        Rect one,two;
        try(Proof proof=settled(inst,a,()->rows(a,target,original),"cancel-before",capture)){
            recheck(inst,a,()->rows(a,target,original),proof,"cancel-before");
            one=proof.rect(0);two=proof.rect(1);
        }
        require(one!=null && two!=null,"cancel gesture rows unavailable");
        long down=SystemClock.uptimeMillis();
        event(inst,down,MotionEvent.ACTION_DOWN,one.centerX(),one.centerY());
        SystemClock.sleep(ViewConfiguration.getLongPressTimeout()+180L);
        int endY=two.centerY()+two.height()/5;
        for(int step=1;step<=20;step++) {
            event(inst,down,MotionEvent.ACTION_MOVE,one.centerX()+(two.centerX()-one.centerX())*step/20f,
                    one.centerY()+(endY-one.centerY())*step/20f);
            SystemClock.sleep(25);
        }
        // Prove the actual drag changed the displayed adapter position before cancelling;
        // simply cancelling an untouched press would not exercise rollback.
        require(SharedPreferencesUtil.getSharedPreferences().getAll().get(target.key)==stored
                || java.util.Objects.equals(stored,SharedPreferencesUtil.getSharedPreferences().getAll().get(target.key)),
                "active drag persisted before release");
        boolean[] moved={false};
        inst.runOnMainSync(()->{
            RecyclerView list=a.findViewById(R.id.recyclerView);
            RecyclerView.ViewHolder first=list.findViewHolderForAdapterPosition(0);
            if(first!=null){
                TextView label=first.itemView.findViewById(R.id.item);
                moved[0]=target.label(original.get(1)).contentEquals(label.getText());
            }
        });
        event(inst,down,MotionEvent.ACTION_CANCEL,two.centerX(),endY);
        require(moved[0],"cancel test did not actually reorder the dragged rows");
        firstTwo(inst,a,target,original);
        require(java.util.Objects.equals(stored,SharedPreferencesUtil.getSharedPreferences().getAll().get(target.key)),
                "cancelled drag persisted a partial edit");
    }

    /** One genuine ItemTouchHelper long press and drag; check persistence and real reordered rows. */
    public static List<String> swapFirstTwo(Instrumentation inst, Activity a, PlayerMoreOrder.Target target,
                                             Capture capture) throws Exception {
        List<String> expected = PlayerMoreOrder.ids(target, PlayerMoreOrder.stored(target));
        firstTwo(inst, a, target, expected);
        revealPair(inst,a,target,expected);
        Rect first,second;
        try(Proof proof=settled(inst,a,()->rows(a,target,expected),"sort-before",capture)){
            if(capture!=null)capture.save(a,"before",proof.frame);
            recheck(inst,a,()->rows(a,target,expected),proof,"sort-before");
            first=proof.rect(0);second=proof.rect(1);
        }
        require(first != null && second != null && second.centerY() > first.centerY(), "invalid drag geometry");
        // Drag past the target row center, still inside its actual visible/hittable region.
        int toY = second.centerY() + Math.max(0, second.height()/5);
        drag(inst, first.centerX(), first.centerY(), second.centerX(), toY,
                ViewConfiguration.getLongPressTimeout()+180L);
        Collections.swap(expected, 0, 1);
        String serialized = PlayerMoreOrder.serialize(expected);
        await(() -> serialized.equals(PlayerMoreOrder.stored(target)), 7000,
                "actual released drag did not persist " + target + " expected=" + serialized
                        + " actual=" + PlayerMoreOrder.stored(target));
        firstTwo(inst, a, target, expected);
        revealPair(inst,a,target,expected);
        try(Proof proof=settled(inst,a,()->rows(a,target,expected),"sort-after",capture)){
            if(capture!=null)capture.save(a,"after",proof.frame);
        }
        return expected;
    }

    private static String entry(PlayerMoreOrder.Target target) {
        return target == PlayerMoreOrder.Target.AUDIO ? "圆屏音频「更多」排序" : "圆屏音乐「更多」排序";
    }

    private static final java.util.concurrent.atomic.AtomicInteger diagnosticSequence=
            new java.util.concurrent.atomic.AtomicInteger();
    private static void diagnostic(Instrumentation inst,String message){
        android.util.Log.i("AU-QA",message);
        int delimiter=message.indexOf(' ');
        require(delimiter>0,"unnamed sorting diagnostic");
        String receipt=message.substring(0,delimiter)+" diagSeq="+diagnosticSequence.incrementAndGet()
                +message.substring(delimiter);
        Bundle status=new Bundle();status.putString("stream","\n"+receipt+"\n");inst.sendStatus(2,status);
    }

    private static final class SortWindow {
        final Activity activity; final View decor; final int id;
        final android.os.IBinder token;
        final Rect bounds;
        SortRetirementPolicy.Navigation navigation;
        SortWindow(Activity a,int window){
            activity=a;decor=a.getWindow().getDecorView();id=window;token=decor.getWindowToken();bounds=visible(a,decor);
        }
    }

    private static SortWindow captureSortWindow(Instrumentation inst,Activity old) throws Exception {
        int id=ownedWindow(inst,old);
        AtomicReference<SortWindow> taken=new AtomicReference<>();
        inst.runOnMainSync(()->taken.set(new SortWindow(old,id)));
        SortWindow result=taken.get();
        require(result.token!=null&&id==currentWindow(inst,old),"known sort window changed before Back/recreation");
        return result;
    }

    public static void backFromSort(Instrumentation inst,Activity old,Activity returning,Pages pages) throws Exception {
        SortWindow prior=captureSortWindow(inst,old);
        if(Build.VERSION.SDK_INT==29){
            prior.navigation=InteractiveWindows21.captureNavigation(inst,old,prior.id);
            boolean[] stillOwner={false};
            inst.runOnMainSync(()->stillOwner[0]=old.getWindow().getDecorView()==prior.decor
                    &&prior.decor.getWindowToken()==prior.token&&prior.decor.isAttachedToWindow()
                    &&prior.decor.hasWindowFocus()&&pages.resumed.get()==old);
            require(stillOwner[0]&&currentWindow(inst,old)==prior.id,"pre-Back navigation observation lost actual sort owner");
        }
        inst.sendKeyDownUpSync(KeyEvent.KEYCODE_BACK);inst.waitForIdleSync();
        awaitSortRetired(inst,prior,returning,pages);
    }

    // API 30 recreation only. Observe existing reads, never query a window here.
    // The two bounds reads are from the SAME cached AccessibilityWindowInfo.
    private static final class EmptySortSamples {
        private int polls, hits, lastHit, streak, previousId=-1;
        private Activity previous;
        private boolean resumed, decor, secondEmpty;

        void begin(){polls++;}

        void record(Activity host,int id,boolean resumedHere,boolean decorHere,boolean emptyAgain){
            hits++;
            resumed=resumedHere;
            decor=decorHere;
            secondEmpty=emptyAgain;
            boolean consecutive=lastHit==polls-1&&host==previous&&id==previousId;
            streak=resumed&&decor&&secondEmpty?(consecutive?streak+1:1):0;
            previous=host;
            previousId=id;
            lastHit=polls;
        }

        String failure(){
            if(polls==0||lastHit!=polls)return "";
            return " [sort-empty-v1 polls="+polls+" hits="+hits+" streak="+streak
                    +" resumed="+resumed+" decorRecheck="+decor+" secondEmpty="+secondEmpty+"]";
        }
    }

    /** Back must retire the independent old window. Activity.recreate may legitimately retain
     * its actual Decor/Window ID; prove the distinct NEW Activity/resumed owner and only allow
     * an attached old Decor if it is that actual new Activity's own Decor. */
    private static void awaitSortRetired(Instrumentation inst,SortWindow old,Activity returning,Pages pages) throws Exception {
        require(old.id>=0&&(old.activity instanceof MusicPlayerMoreSortActivity||old.activity instanceof AudioPlayerMoreSortActivity),
                "unexpected retired sort window");
        StringBuilder detail=new StringBuilder();
        String[] previousStale={null};boolean[] rebound={false};
        View[] previousHostDecor={null};android.os.IBinder[] previousHostToken={null};
        Activity[] authorizedActivity={null};View[] authorizedDecor={null};
        android.os.IBinder[] authorizedToken={null};int[] authorizedWindow={-1};
        final boolean navRecovery=Build.VERSION.SDK_INT==29&&returning!=null&&old.navigation!=null;
        final long deadline=SystemClock.uptimeMillis()+7000;
        final EmptySortSamples samples=Build.VERSION.SDK_INT==30&&returning==null?new EmptySortSamples():null;
        // A missing final sample invalidates any earlier observation.
        int[] hiddenWindow={-1};Activity[] hiddenHost={null};
        try {
            await(()->{
                if(samples!=null)samples.begin();
                hiddenWindow[0]=-1;hiddenHost[0]=null;
                Activity next=returning==null?pages.resumed.get():returning;
                boolean correct=next!=null&&next!=old.activity&&pages.resumed.get()==next
                        &&(returning!=null||old.activity.getClass().equals(next.getClass()));
                boolean[] state={false,false,false,false};
                View[] hostDecor={null};android.os.IBinder[] hostToken={null};Activity[] seenResumed={null};
                inst.runOnMainSync(()->{
                    seenResumed[0]=pages.resumed.get();
                    state[0]=old.activity.isDestroyed();
                    state[1]=!old.decor.isAttachedToWindow()&&old.decor.getWindowToken()==null;
                    state[2]=correct&&next.getWindow().getDecorView()==old.decor&&old.decor.isAttachedToWindow()
                            &&old.decor.getWindowToken()!=null;
                    if(navRecovery&&correct&&seenResumed[0]==next){
                        View host=next.getWindow().getDecorView();
                        hostDecor[0]=host;hostToken[0]=host.getWindowToken();
                        state[3]=host!=old.decor&&host.isAttachedToWindow()&&host.hasWindowFocus()&&host.isShown()
                                &&hostToken[0]!=null&&hostToken[0]!=old.token;
                    }
                });
                int expected=correct?decorWindow(inst,next):-1;
                String lifecycle="old="+old.id+" destroyed="+state[0]+" detached="+state[1]+" sameActualDecor="+state[2]
                        +" oldActivity="+System.identityHashCode(old.activity)+" nextActivity="+System.identityHashCode(next)
                        +" correctOwner="+correct+" nextId="+expected;
                detail.setLength(0);detail.append(lifecycle);
                if(navRecovery&&rebound[0]&&SortRetirementPolicy.observedReplacement(authorizedActivity[0],
                        authorizedDecor[0],authorizedToken[0],authorizedWindow[0],seenResumed[0],
                        hostDecor[0],hostToken[0],expected))
                    throw new AssertionError("authorized sort-return host replaced after observer rebind");
                if(!state[0]||!correct||expected<0){if(navRecovery)previousStale[0]=null;return false;}
                boolean reused=returning==null&&expected==old.id;
                if(returning!=null&&(!state[1]||state[2]||expected==old.id)){if(navRecovery)previousStale[0]=null;return false;}
                if(returning==null&&!state[1]&&!state[2])return false;
                boolean exact29=navRecovery&&state[3]&&SortRetirementPolicy.defined(old.id)
                        &&SortRetirementPolicy.defined(expected);
                if(navRecovery&&!exact29){previousStale[0]=null;if(rebound[0])return false;}
                if(navRecovery&&rebound[0]&&!SortRetirementPolicy.sameAuthorizedHost(authorizedActivity[0],
                        authorizedDecor[0],authorizedToken[0],authorizedWindow[0],next,hostDecor[0],hostToken[0],expected))
                    return false;
                if(Build.VERSION.SDK_INT<21){
                    if(currentWindow(inst,next)!=expected)return false;
                    diagnostic(inst,"PLAYER_MORE_RETIRE "+lifecycle+" reused="+reused);
                    return true;
                }
                StringBuilder observation=new StringBuilder();String[] stale={null};
                int visible=InteractiveWindows21.observe(inst,next,expected,reused?-1:old.id,observation,stale,
                        exact29?old.navigation:null,navRecovery&&rebound[0],hiddenWindow,
                        !reused&&state[1]&&!state[2]?samples:null,seenResumed[0]==next);
                if(returning==null&&!reused&&state[0]&&state[1]&&!state[2]&&visible<0
                        &&hiddenWindow[0]==expected)hiddenHost[0]=next;
                detail.append(' ').append(observation);
                if(visible==expected){
                    if(navRecovery&&rebound[0]){
                        boolean[] stable={false};Activity[] postActivity={null};
                        View[] postDecor={null};android.os.IBinder[] postToken={null};
                        inst.runOnMainSync(()->{
                            postActivity[0]=pages.resumed.get();postDecor[0]=next.getWindow().getDecorView();
                            postToken[0]=postDecor[0].getWindowToken();
                            stable[0]=postActivity[0]==next&&old.activity.isDestroyed()
                                    &&!old.decor.isAttachedToWindow()&&old.decor.getWindowToken()==null
                                    &&SortRetirementPolicy.sameAuthorizedHost(authorizedActivity[0],authorizedDecor[0],
                                    authorizedToken[0],authorizedWindow[0],postActivity[0],postDecor[0],postToken[0],expected)
                                    &&postDecor[0].isAttachedToWindow()&&postDecor[0].hasWindowFocus()&&postDecor[0].isShown();
                        });
                        int verifiedWindow=decorWindow(inst,next);
                        if(SortRetirementPolicy.observedReplacement(authorizedActivity[0],authorizedDecor[0],
                                authorizedToken[0],authorizedWindow[0],postActivity[0],postDecor[0],postToken[0],verifiedWindow))
                            throw new AssertionError("authorized sort-return host replaced during final observer proof");
                        if(!stable[0]||verifiedWindow!=authorizedWindow[0]||SystemClock.uptimeMillis()>=deadline)return false;
                    }
                    if(Build.VERSION.SDK_INT==30&&SystemClock.uptimeMillis()>=deadline)return false;
                    diagnostic(inst,"PLAYER_MORE_RETIRE "+detail+" reused="+reused+" rebound="+rebound[0]);
                    return true;
                }
                // The ONLY rebinding case is an actual known independent destroyed/detached
                // full-screen application window with no root, inactive/unfocused, above the
                // exact current host; two identical observations. API30 retains its two-window
                // rule; exact API29 additionally requires the SAME proven passive nav strip.
                // Never dismiss a window, accept invisible root or trust evidence with flags off.
                boolean refresh30=!reused&&!rebound[0]&&Build.VERSION.SDK_INT==30&&state[1]
                        &&stale[0]!=null&&stale[0].equals(previousStale[0]);
                boolean sameHost29=previousHostDecor[0]==hostDecor[0]&&previousHostToken[0]==hostToken[0];
                boolean refresh29=exact29&&state[1]&&sameHost29&&SortRetirementPolicy.canRefresh(previousStale[0],stale[0],
                        rebound[0],SystemClock.uptimeMillis(),deadline);
                if(refresh30||refresh29){
                    boolean[] stillRetired={false};
                    inst.runOnMainSync(()->stillRetired[0]=old.activity.isDestroyed()&&!old.decor.isAttachedToWindow()
                            &&old.decor.getWindowToken()==null&&old.bounds!=null&&old.bounds.equals(screen(next))
                            &&(!refresh29||pages.resumed.get()==next&&next.getWindow().getDecorView()==hostDecor[0]
                            &&hostDecor[0].getWindowToken()==hostToken[0]&&hostDecor[0].isAttachedToWindow()
                            &&hostDecor[0].hasWindowFocus()&&hostDecor[0].isShown()));
                    if(!stillRetired[0]||decorWindow(inst,next)!=expected){if(refresh29)previousStale[0]=null;return false;}
                    if(refresh29&&SystemClock.uptimeMillis()>=deadline)return false;
                    diagnostic(inst,"PLAYER_MORE_STALE_KNOWN_WINDOW "+detail);
                    if(refresh29){
                        if(SystemClock.uptimeMillis()>=deadline)return false;
                        // Freeze the exact host that authorizes the one rebind. A replacement
                        // decor/token/window in the same Activity cannot satisfy its recovery.
                        authorizedActivity[0]=next;authorizedDecor[0]=hostDecor[0];
                        authorizedToken[0]=hostToken[0];authorizedWindow[0]=expected;
                    }
                    InteractiveWindows21.refreshObserver(inst);
                    rebound[0]=true;
                    previousStale[0]=null;
                }else{
                    previousStale[0]=exact29||Build.VERSION.SDK_INT==30?stale[0]:null;
                    if(exact29&&stale[0]!=null){previousHostDecor[0]=hostDecor[0];previousHostToken[0]=hostToken[0];}
                    else{previousHostDecor[0]=null;previousHostToken[0]=null;}
                }
                return false;
            },7000,"known previous sort Activity/window did not fully retire");
        }catch(AssertionError missing){
            String visibility="";
            // Only after the original deadline failed, while the original outer
            // window observer is still open. Never recover or accept this result.
            if(Build.VERSION.SDK_INT==30&&returning==null&&hiddenHost[0]!=null
                    &&"known previous sort Activity/window did not fully retire".equals(missing.getMessage())){
                try{
                    String result=HiwearReturnProbe.readSort(inst.getUiAutomation(),hiddenHost[0],old.activity,
                            old.decor,hiddenWindow[0],old.id,pages.resumed);
                    if(result!=null)visibility=" sortVisibility="+result;
                }catch(Throwable unavailable){/* retain the original failure */}
            }
            if(samples!=null&&visibility.isEmpty()
                    &&"known previous sort Activity/window did not fully retire".equals(missing.getMessage()))
                visibility=samples.failure();
            AssertionError failure = new AssertionError(missing.getMessage()+" "+detail+visibility,missing);
            if(samples!=null&&visibility.startsWith(" [sort-empty-v1 "))try {
                SortRecreationBracket.capture(inst,samples.previous,old.activity,old.decor,
                        samples.previousId,pages.resumed,deadline);
            }catch(Throwable unavailable){/* The original rejection always wins. */}
            throw failure;
        }
    }

    private static Activity open(Instrumentation inst, Pages pages, Activity settings, PlayerMoreOrder.Target t,
                                 Activity previous,Capture capture,String stage) throws Exception {
        require(pages.resumed.get()==settings,"settings route no longer owns focus");
        int count=pages.createdCount(type(t));
        String text=entry(t);
        try(Proof proof=labelWithScroll(inst,settings,text,capture)){
            if(capture!=null&&stage!=null)capture.save(settings,stage,proof.frame);
            recheck(inst,settings,()->labels(settings,text),proof,text);
            Rect hit=proof.targets.get(0).ink;
            tap(inst,hit);
            try{
                Activity fresh=pages.await(inst,type(t),previous);
                require(pages.createdCount(type(t))==count+1,"real setting touch did not create exactly one sort page");
                return fresh;
            }catch(AssertionError failed){
                if(capture!=null)try{capture.save(settings,"readiness-failure",proof.frame);}
                catch(Exception|AssertionError ignored){/* retain original route failure */}
                throw new AssertionError(failed.getMessage()+" actual pre-touch window="+proof.window+" hit="+hit,failed);
            }
        }
    }

    private static void restore(SharedPreferences.Editor e, String key, Object value) {
        if (value == null) e.remove(key);
        else if (value instanceof String) e.putString(key, (String)value);
        else if (value instanceof Integer) e.putInt(key, (Integer)value);
        else if (value instanceof Float) e.putFloat(key, (Float)value);
        else if (value instanceof Long) e.putLong(key, (Long)value);
        else if (value instanceof Boolean) e.putBoolean(key, (Boolean)value);
        else throw new AssertionError("unexpected fixture preference type");
    }

    private static final class DensityWitness {
        final Activity activity;
        final int config,metrics,appConfig,appMetrics,globalConfig,globalMetrics;
        final float scaled,appScaled,globalScaled,titlePixels;
        DensityWitness(Activity a) {
            activity=a;
            android.content.res.Resources local=a.getResources(),app=a.getApplicationContext().getResources();
            require(BiliTerminal.context!=null,"missing live application context");
            android.content.res.Resources global=BiliTerminal.context.getResources();
            config=local.getConfiguration().densityDpi;metrics=local.getDisplayMetrics().densityDpi;
            appConfig=app.getConfiguration().densityDpi;appMetrics=app.getDisplayMetrics().densityDpi;
            globalConfig=global.getConfiguration().densityDpi;globalMetrics=global.getDisplayMetrics().densityDpi;
            scaled=local.getDisplayMetrics().scaledDensity;appScaled=app.getDisplayMetrics().scaledDensity;
            globalScaled=global.getDisplayMetrics().scaledDensity;
            titlePixels=((TextView)a.findViewById(R.id.pageName)).getTextSize();
        }
        String receipt(){
            return "activity="+System.identityHashCode(activity)+" config="+config+" metrics="+metrics
                    +" scaled="+scaled+" titlePx="+titlePixels+" appConfig="+appConfig+" appMetrics="+appMetrics
                    +" appScaled="+appScaled+" globalConfig="+globalConfig+" globalMetrics="+globalMetrics+" globalScaled="+globalScaled;
        }
        boolean matches(DensityWitness before){
            return activity!=before.activity&&config==before.config&&metrics==before.metrics
                    &&appConfig==before.appConfig&&appMetrics==before.appMetrics&&globalConfig==before.globalConfig
                    &&globalMetrics==before.globalMetrics&&Math.abs(scaled-before.scaled)<.001f
                    &&Math.abs(appScaled-before.appScaled)<.001f&&Math.abs(globalScaled-before.globalScaled)<.001f
                    &&Math.abs(titlePixels-before.titlePixels)<.001f;
        }
    }

    /** A real fresh page must rebuild its resources, not just report the restored target
     * Context. The two separate post-test page identities are also destroyed/detached by
     * Pages.close. No changes to the user settings behavior or old heading assertions. */
    private static DensityWitness probeDensity(Instrumentation inst,Context ctx,String stage) throws Exception {
        try(Pages probe=new Pages(inst)){
            Activity page=inst.startActivitySync(new Intent(ctx,SettingTerminalPlayerActivity.class)
                    .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK));
            AtomicReference<DensityWitness> found=new AtomicReference<>();
            await(()->{
                if(probe.resumed.get()!=page)return false;
                inst.runOnMainSync(()->{
                    View title=page.findViewById(R.id.pageName);
                    if(page.hasWindowFocus()&&!page.isDestroyed()&&!page.isFinishing()
                            &&page.getWindow().getDecorView().isAttachedToWindow()
                            &&title instanceof TextView&&title.isShown()&&title.getWidth()>0)
                        found.set(new DensityWitness(page));
                });
                return found.get()!=null;
            },7000,"fresh density probe did not actually resume/layout "+stage);
            require(probe.createdCount(SettingTerminalPlayerActivity.class)==1,"density probe did not create exactly one actual Activity");
            DensityWitness result=found.get();
            diagnostic(inst,"PLAYER_MORE_DENSITY_PROBE "+stage+" "+result.receipt());
            return result;
        }
    }

    public static void runSettings(Instrumentation inst, float scale, boolean legacy) throws Exception {
        diagnosticSequence.set(0); // One independent transcript per actual settings suite invocation.
        Context ctx = inst.getTargetContext();
        require(BuildConfig.DEBUG && "com.RobinNotBad.BiliClient.re.test".equals(ctx.getPackageName())
                && ("goldfish".equals(Build.HARDWARE) || "ranchu".equals(Build.HARDWARE)),
                "disposable debug emulator only");
        SharedPreferences prefs = SharedPreferencesUtil.getSharedPreferences();
        require(SharedPreferencesUtil.getLong(SharedPreferencesUtil.mid,0L)==0
                && SharedPreferencesUtil.getString(SharedPreferencesUtil.cookies,"").isEmpty(), "signed-out only");
        PlayerMoreOrder.Target audio = PlayerMoreOrder.Target.AUDIO, music = PlayerMoreOrder.Target.MUSIC;
        Map<String, ?> before = prefs.getAll();
        int originalConfig=ctx.getResources().getConfiguration().densityDpi;
        int originalMetrics=ctx.getResources().getDisplayMetrics().densityDpi;
        int physicalDpi=inst.getContext().getResources().getDisplayMetrics().densityDpi;
        float originalScale=prefs.getFloat("dpi",1f);
        boolean originalForce=BiliTerminal.DPI_FORCE_CHANGE;
        DensityWitness original=probeDensity(inst,ctx,"before");
        require(original.metrics==Math.round(physicalDpi*originalScale)&&original.config==original.metrics,
                "original fixture has unexpected real density "+original.receipt());
        Throwable primary=null;
        try (Pages pages = new Pages(inst)) {
            inst.runOnMainSync(()->{
                require(prefs.edit().putFloat("dpi",scale).remove(audio.key).remove(music.key).commit(),"seed sort defaults");
                BiliTerminal.DPI_FORCE_CHANGE=true;
            });
            for (PlayerMoreOrder.Target target : new PlayerMoreOrder.Target[]{audio,music}) {
                PlayerMoreOrder.Target other = target == audio ? music : audio;
                Object previousOther = prefs.getAll().get(other.key);
                String prefix = "player-more-" + target.name().toLowerCase(java.util.Locale.ROOT)
                        + "-" + Math.round(scale*100);
                Activity main=null,index=null;
                Activity settings;
                if (!legacy && target == audio) {
                    // Standard profiles follow the normal Settings → internal player → audio group,
                    // including real scrolling, rather than using the search title placement.
                    main=inst.startActivitySync(new Intent(ctx,SettingMainActivity.class)
                            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK));
                    pages.await(inst,SettingMainActivity.class,null);
                    tapLabel(inst,main,"内置播放器设置",(a,stage,frame)->save(inst,prefix+"-main-"+stage,false,frame),null,
                            firstAudioEntryProbe(main,scale,legacy));
                    index=pages.await(inst,SettingTerminalPlayerActivity.class,null);
                    tapLabel(inst,index,"音量与音频",(a,stage,frame)->save(inst,prefix+"-index-"+stage,false,frame),null);
                    settings=pages.await(inst,SettingTerminalPlayerActivity.class,index);
                } else {
                    // The existing settings-search user route; actual row touch/drag still required.
                    settings=inst.startActivitySync(new Intent(ctx, SettingTerminalPlayerActivity.class)
                            .putExtra(SettingSearchActivity.EXTRA_SCROLL_TITLE,entry(target))
                            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK));
                }
                final Activity settingsMain=main,settingsIndex=index;
                try {
                    require(pages.await(inst, SettingTerminalPlayerActivity.class, null)==settings,"wrong settings owner");
                    Capture capture=(a,stage,frame)->save(inst,prefix+"-"+stage,legacy,frame);
                    Activity untouched = open(inst,pages,settings,target,null,capture,"entry");
                    android.util.DisplayMetrics physical = new android.util.DisplayMetrics();
                    untouched.getWindowManager().getDefaultDisplay().getRealMetrics(physical);
                    int actualDensity = untouched.getResources().getDisplayMetrics().densityDpi;
                    require(Math.abs(actualDensity - Math.round(physical.densityDpi * scale)) <= 1,
                            "actual sort density " + actualDensity + " physical=" + physical.densityDpi + " scale=" + scale);
                    firstTwo(inst, untouched, target, target.defaultIds());
                    require(!prefs.contains(target.key), "opening sort persisted defaults");
                    cancelDrag(inst,untouched,target,capture);
                    backFromSort(inst,untouched,settings,pages);
                    require(pages.await(inst, SettingTerminalPlayerActivity.class, null)==settings,"untouched Back lost settings owner");
                    require(!prefs.contains(target.key), "leaving untouched sort persisted defaults");
                    Activity sorting = open(inst,pages,settings,target,untouched,capture,null);
                    List<String> order = swapFirstTwo(inst, sorting, target,capture);
                    int beforeRecreate=pages.createdCount(type(target));
                    Activity recreated;
                    // On API 30, dropping the last interactive-window subscription
                    // clears the system's records. Keep it through the transition,
                    // including the gaps between retirement polls. It proves nothing
                    // about the replacement window; all real owner checks still run.
                    boolean watch30=Build.VERSION.SDK_INT==30&&ctx.getPackageManager()
                            .hasSystemFeature("android.hardware.type.watch");
                    try(HiwearWindowObserver observer=watch30
                            ?HiwearWindowObserver.open(inst.getUiAutomation()):null){
                        SortWindow beforeWindow=captureSortWindow(inst,sorting);
                        inst.runOnMainSync(sorting::recreate);
                        awaitSortRetired(inst,beforeWindow,null,pages);
                        recreated=pages.await(inst,type(target),sorting);
                    }
                    require(pages.createdCount(type(target))==beforeRecreate+1,"recreate did not create exactly one new sort page");
                    firstTwo(inst,recreated,target,order);
                    revealPair(inst,recreated,target,order);
                    require(PlayerMoreOrder.serialize(order).equals(PlayerMoreOrder.stored(target)),
                            "recreated sort lost persistence");
                    require(java.util.Objects.equals(previousOther,prefs.getAll().get(other.key)),
                            "other player order changed");
                    try(Proof proof=settled(inst,recreated,()->rows(recreated,target,order),"sort-recreated",capture)){
                        capture.save(recreated,"recreated",proof.frame);
                    }
                    backFromSort(inst,recreated,settings,pages);
                    require(pages.await(inst,SettingTerminalPlayerActivity.class,null)==settings,"recreated Back lost settings owner");
                    Activity reopened = open(inst,pages,settings,target,recreated,capture,null);
                    firstTwo(inst,reopened,target,order);
                    revealPair(inst,reopened,target,order);
                    try(Proof proof=settled(inst,reopened,()->rows(reopened,target,order),"sort-reopen",capture)){
                        // Verify the reopened original frame before returning, not just the adapter.
                    }
                    backFromSort(inst,reopened,settings,pages);
                    require(pages.await(inst,SettingTerminalPlayerActivity.class,null)==settings,"reopened Back lost settings owner");
                } finally {
                    // Close only fixture-owned sorting/settings pages on failure as well.
                    Activity active = pages.resumed.get();
                    if (active != null && type(target).isInstance(active)) inst.runOnMainSync(active::finish);
                    inst.runOnMainSync(settings::finish);
                    if (settingsIndex!=null) inst.runOnMainSync(settingsIndex::finish);
                    if (settingsMain!=null) inst.runOnMainSync(settingsMain::finish);
                    inst.waitForIdleSync();
                }
                String witness = "PLAYER_MORE_SORT " + prefix + " actualEntry=true untouched=true cancelled=true drag=true recreated=true reopened=true isolated=true";
                android.util.Log.i("AU-QA",witness);
                if (legacy) {
                    Bundle status = new Bundle();
                    status.putString("stream","\n"+witness+"\n");
                    inst.sendStatus(0,status);
                }
            }
        } catch(Exception|AssertionError failed) {
            primary=failed;throw failed;
        } finally {
            try {
                int[] after=new int[3];
                DensityWitness rebuilt;
                try{
                    inst.runOnMainSync(()->{
                        SharedPreferences.Editor e=prefs.edit();
                        restore(e,"dpi",before.get("dpi"));
                        restore(e,audio.key,before.get(audio.key));
                        restore(e,music.key,before.get(music.key));
                        require(e.commit(),"restore sort fixture");
                        BiliTerminal.DPI_FORCE_CHANGE=true;
                        Context restored=BiliTerminal.getFitDisplayContext(ctx);
                        after[0]=restored.getResources().getDisplayMetrics().densityDpi;
                        after[1]=ctx.getResources().getConfiguration().densityDpi;
                        after[2]=ctx.getResources().getDisplayMetrics().densityDpi;
                    });
                    // Leave the real settings rebuild request active until an actual NEW
                    // page exposed its metric/config/scaled density and that page retired.
                    rebuilt=probeDensity(inst,ctx,"forced-rebuild");
                }finally{inst.runOnMainSync(()->BiliTerminal.DPI_FORCE_CHANGE=originalForce);}
                DensityWitness ordinary=probeDensity(inst,ctx,"ordinary-after-restore");
                require(after[0]==(int)(physicalDpi*originalScale)&&after[1]==originalConfig&&after[2]==originalMetrics,
                        "density after sort restore="+java.util.Arrays.toString(after)+" original="+originalConfig+"/"+originalMetrics);
                require(rebuilt.matches(original)&&ordinary.matches(original)&&ordinary.activity!=rebuilt.activity,
                        "actual density restoration drift original="+original.receipt()+" rebuilt="+rebuilt.receipt()+" ordinary="+ordinary.receipt());
                android.util.Log.i("AU-QA","PLAYER_MORE_DPI_RESTORED scale="+scale+" actual="+java.util.Arrays.toString(after)
                        +" freshActivities=2 appAndGlobalVerified=true");
            }catch(Exception|AssertionError cleanup){
                if(primary!=null)primary.addSuppressed(cleanup);else throw cleanup;
            }
        }
    }

    // Accessibility's active window can briefly be an old same-package dialog.
    // A visible root from another window, even in our process, is not ownership.
    private static int decorWindow(Instrumentation inst,Activity a) {
        int[] id={-1};
        inst.runOnMainSync(()->{
            View decor=a.getWindow().getDecorView();
            if(!a.hasWindowFocus()||a.isFinishing()||a.isDestroyed()||!decor.isAttachedToWindow()||!decor.isShown())return;
            AccessibilityNodeInfo n=decor.createAccessibilityNodeInfo();
            if(n!=null)try{id[0]=n.getWindowId();}finally{n.recycle();}
        });
        return id[0];
    }

    // BEGIN OFFLINE BLOCKER OWNER PROBE (optional scalar observations only)
    enum BlockerOwnerResult {
        UNOBSERVED, ROOT_MISSING, ROOT_STALE, DECOR_UNDEFINED, WINDOW_MISMATCH,
        FOREIGN_ROOT, ROOT_HIDDEN, DECOR_CHANGED, PROVED
    }
    static final class BlockerOwnerProbe {
        BlockerOwnerResult result=BlockerOwnerResult.UNOBSERVED;

        void observe(boolean missing, boolean fresh, boolean decorDefined, boolean sameWindow,
                     boolean app, boolean visible, boolean stable) {
            // The original stable predicate was already evaluated, including its
            // conditional final decor read. No additional accessibility query.
            result=stable?BlockerOwnerResult.PROVED
                    :missing?BlockerOwnerResult.ROOT_MISSING
                    :!fresh?BlockerOwnerResult.ROOT_STALE
                    :!decorDefined?BlockerOwnerResult.DECOR_UNDEFINED
                    :!sameWindow?BlockerOwnerResult.WINDOW_MISMATCH
                    :!app?BlockerOwnerResult.FOREIGN_ROOT
                    :!visible?BlockerOwnerResult.ROOT_HIDDEN
                    :BlockerOwnerResult.DECOR_CHANGED;
        }
    }
    // END OFFLINE BLOCKER OWNER PROBE

    private static int observeWindow(Instrumentation inst,Activity a,StringBuilder detail) {
        return observeWindow(inst,a,detail,null);
    }

    private static int observeWindow(Instrumentation inst,Activity a,StringBuilder detail,BlockerOwnerProbe blockerProbe) {
        int decor=decorWindow(inst,a);
        StringBuilder local=new StringBuilder();
        if(decor<0&&detail!=null)inst.runOnMainSync(()->{
            View v=a.getWindow().getDecorView();
            AccessibilityNodeInfo n=v.createAccessibilityNodeInfo();
            try{local.append(" localFocus=").append(a.hasWindowFocus()).append(" decorFocus=").append(v.hasWindowFocus())
                    .append(" attached=").append(v.isAttachedToWindow()).append(" token=").append(v.getWindowToken()!=null)
                    .append(" shown=").append(v.isShown()).append(" finishing=").append(a.isFinishing())
                    .append(" destroyed=").append(a.isDestroyed()).append(" localNodeId=").append(n==null?-1:n.getWindowId());}
            finally{if(n!=null)n.recycle();}
        });
        AccessibilityNodeInfo node=inst.getUiAutomation().getRootInActiveWindow();
        if(node==null&&decor>=0&&Build.VERSION.SDK_INT==28){
            // Android 9 occasionally drops the active root query despite the actual app
            // decor retaining input focus. Read the real interactive window list; never
            // accept decor focus alone or override a non-null, conflicting active root.
            int observed=InteractiveWindows21.observe(inst,a,decor,-1,detail,null);
            if(observed!=decor)return -1;
            AccessibilityNodeInfo direct=inst.getUiAutomation().getRootInActiveWindow();
            if(direct!=null)try{
                if(!direct.refresh()||direct.getWindowId()!=decor||direct.getPackageName()==null
                        ||!a.getPackageName().contentEquals(direct.getPackageName())||!direct.isVisibleToUser())return -1;
            }finally{direct.recycle();}
            return decorWindow(inst,a)==decor?decor:-1;
        }
        try {
            boolean fresh=node!=null&&node.refresh();
            int active=node==null?-1:node.getWindowId();
            boolean app=node!=null&&a.getPackageName().contentEquals(node.getPackageName()==null?"":node.getPackageName());
            boolean visible=node!=null&&node.isVisibleToUser();
            boolean stable=fresh&&decor>=0&&active==decor&&app&&visible&&decorWindow(inst,a)==decor;
            if(blockerProbe!=null)blockerProbe.observe(node==null,fresh,decor>=0,active==decor,app,visible,stable);
            if(detail!=null){
                detail.setLength(0);
                detail.append("expected=").append(a.getClass().getSimpleName()).append(" decor=").append(decor)
                    .append(" active=").append(active).append(" fresh=").append(fresh).append(" samePackage=").append(app).append(" rootVisible=").append(visible).append(local);
                if(decor<0&&node==null&&Build.VERSION.SDK_INT==28){
                    StringBuilder windows=new StringBuilder();
                    InteractiveWindows21.observe(inst,a,-1,-1,windows,null);
                    detail.append(" interactive-diagnostic: ").append(windows);
                }
            }
            return stable?decor:-1;
        }finally{if(node!=null)node.recycle();}
    }

    @androidx.annotation.RequiresApi(21)
    private static final class InteractiveWindows21 {
        static void refreshObserver(Instrumentation inst){
            android.app.UiAutomation a=inst.getUiAutomation();
            android.accessibilityservice.AccessibilityServiceInfo info=a.getServiceInfo();
            require(info!=null,"interactive observer unavailable");
            int flags=info.flags,tracking=android.accessibilityservice.AccessibilityServiceInfo.FLAG_RETRIEVE_INTERACTIVE_WINDOWS;
            try{
                info.flags=flags|tracking;a.setServiceInfo(info);
                info.flags=flags&~tracking;a.setServiceInfo(info);
            }finally{info.flags=flags;a.setServiceInfo(info);}
            require(a.getServiceInfo()!=null&&a.getServiceInfo().flags==flags,"original observer flags not restored after known stale window");
        }

        private static SortRetirementPolicy.Navigation navigation(Activity owner,android.view.accessibility.AccessibilityWindowInfo w){
            android.util.DisplayMetrics m=new android.util.DisplayMetrics();
            owner.getWindowManager().getDefaultDisplay().getRealMetrics(m);
            Rect bounds=new Rect(),rootBounds=new Rect();w.getBoundsInScreen(bounds);
            AccessibilityNodeInfo root=w.getRoot();
            int rootId=-1;boolean system=false,freshVisible=false,inside=false;
            if(root!=null)try{
                freshVisible=root.refresh()&&root.isVisibleToUser();
                rootId=root.getWindowId();
                system=root.getPackageName()!=null&&"com.android.systemui".contentEquals(root.getPackageName());
                root.getBoundsInScreen(rootBounds);inside=!rootBounds.isEmpty()&&bounds.contains(rootBounds);
            }finally{root.recycle();}
            return new SortRetirementPolicy.Navigation(Build.VERSION.SDK_INT,m.widthPixels,m.heightPixels,m.densityDpi,
                    w.getId(),w.getType(),w.getLayer(),bounds.left,bounds.top,bounds.right,bounds.bottom,
                    w.isActive(),w.isFocused(),w.isAccessibilityFocused(),rootId,system,freshVisible,inside);
        }

        // Capture the actual passive strip in the SAME pre-Back window cycle, not a hardcoded
        // registry ID or a strip borrowed from a prior test. Unknown system roots fail closed.
        static SortRetirementPolicy.Navigation captureNavigation(Instrumentation inst,Activity owner,int expected){
            android.util.DisplayMetrics m=new android.util.DisplayMetrics();
            owner.getWindowManager().getDefaultDisplay().getRealMetrics(m);
            if(!SortRetirementPolicy.standard29(Build.VERSION.SDK_INT,m.widthPixels,m.heightPixels,m.densityDpi)
                    ||!SortRetirementPolicy.defined(expected))return null;
            android.app.UiAutomation a=inst.getUiAutomation();
            android.accessibilityservice.AccessibilityServiceInfo info=a.getServiceInfo();
            if(info==null)return null;
            int prior=info.flags,flag=android.accessibilityservice.AccessibilityServiceInfo.FLAG_RETRIEVE_INTERACTIVE_WINDOWS;
            List<android.view.accessibility.AccessibilityWindowInfo> windows=null;
            try{
                if((prior&flag)==0){info.flags=prior|flag;a.setServiceInfo(info);}
                android.accessibilityservice.AccessibilityServiceInfo observed=a.getServiceInfo();
                if(observed==null||(observed.flags&flag)==0)return null;
                windows=a.getWindows();if(windows==null||windows.size()!=2)return null;
                android.view.accessibility.AccessibilityWindowInfo app=null,strip=null;
                for(android.view.accessibility.AccessibilityWindowInfo w:windows){
                    if(w.getId()==expected&&w.getType()==android.view.accessibility.AccessibilityWindowInfo.TYPE_APPLICATION
                            &&w.isActive()&&w.isFocused())app=w;
                    else if(w.getId()!=expected&&w.getType()==android.view.accessibility.AccessibilityWindowInfo.TYPE_SYSTEM
                            &&!w.isActive()&&!w.isFocused())strip=w;
                }
                if(app==null||strip==null)return null;
                boolean exact=false;
                AccessibilityNodeInfo root=app.getRoot();
                if(root!=null)try{
                    exact=root.refresh()&&root.isVisibleToUser()&&root.getWindowId()==expected
                            &&root.getPackageName()!=null&&owner.getPackageName().contentEquals(root.getPackageName())
                            &&decorWindow(inst,owner)==expected;
                }finally{root.recycle();}
                SortRetirementPolicy.Navigation nav=navigation(owner,strip);
                if(SortRetirementPolicy.knownBefore(nav,expected,app.getLayer(),windows.size(),exact)){
                    android.util.Log.i("AU-QA","PLAYER_MORE_API29_NAV_BASELINE owner="+expected+" "+nav.receipt());
                    return nav;
                }
                android.util.Log.i("AU-QA","PLAYER_MORE_API29_NAV_UNVERIFIED owner="+expected+" "+nav.receipt());
                return null;
            }catch(RuntimeException unavailable){
                android.util.Log.i("AU-QA","PLAYER_MORE_API29_NAV_UNVERIFIED observer unavailable");
                return null;
            }finally{
                if(windows!=null)for(android.view.accessibility.AccessibilityWindowInfo w:windows)w.recycle();
                if((prior&flag)==0){info.flags=prior;a.setServiceInfo(info);}
                require(a.getServiceInfo()!=null&&a.getServiceInfo().flags==prior,"navigation witness observer flags not restored");
            }
        }

        private static SortRetirementPolicy.Navigation currentNavigation(Activity owner,
                List<android.view.accessibility.AccessibilityWindowInfo> windows,int expected,int retiredId){
            android.view.accessibility.AccessibilityWindowInfo strip=null;
            for(android.view.accessibility.AccessibilityWindowInfo w:windows){
                if(w.getId()==expected||w.getId()==retiredId)continue;
                if(strip!=null||w.getType()!=android.view.accessibility.AccessibilityWindowInfo.TYPE_SYSTEM)return null;
                strip=w;
            }
            return strip==null?null:navigation(owner,strip);
        }

        static int observe(Instrumentation inst,Activity a,int expected,int retiredId,StringBuilder detail,String[] stale) {
            return observe(inst,a,expected,retiredId,detail,stale,null,false,null,null,false);
        }
        static int observe(Instrumentation inst,Activity a,int expected,int retiredId,StringBuilder detail,String[] stale,
                           SortRetirementPolicy.Navigation knownNav,boolean requireRecovered29,int[] hidden,
                           EmptySortSamples samples,boolean resumedHere) {
            android.app.UiAutomation automation=inst.getUiAutomation();
            android.accessibilityservice.AccessibilityServiceInfo info=automation.getServiceInfo();
            if(stale!=null)stale[0]=null;
            if(info==null)return -1;
            final int prior=info.flags;
            final int flag=android.accessibilityservice.AccessibilityServiceInfo.FLAG_RETRIEVE_INTERACTIVE_WINDOWS;
            java.util.List<android.view.accessibility.AccessibilityWindowInfo> windows=null;
            String proof="expected="+a.getClass().getSimpleName()+" decor="+expected+" retired="+retiredId;
            int witnessed=-1;
            try {
                if((prior&flag)==0){info.flags=prior|flag;automation.setServiceInfo(info);}
                android.accessibilityservice.AccessibilityServiceInfo observed=automation.getServiceInfo();
                require(observed!=null&&(observed.flags&flag)!=0,"interactive window observer not enabled");
                windows=automation.getWindows();
                if(windows==null)return -1;
                int active=0,focused=0,match=0;
                boolean oldPresent=false, firstEmpty=false;
                StringBuilder layers=new StringBuilder();
                android.view.accessibility.AccessibilityWindowInfo candidate=null,retired=null;
                for(android.view.accessibility.AccessibilityWindowInfo window:windows){
                    if(window.getId()==retiredId){oldPresent=true;retired=window;}
                    Rect bounds=new Rect();window.getBoundsInScreen(bounds);
                    layers.append(" [").append(window.getId()).append('/').append(window.getType())
                            .append(" layer=").append(window.getLayer()).append(" active=").append(window.isActive())
                            .append(" focus=").append(window.isFocused()).append(" bounds=").append(bounds).append(']');
                    if(window.isActive())active++;
                    if(window.isFocused())focused++;
                    if(window.getId()==expected&&window.isFocused()&&window.isActive()
                            &&window.getType()==android.view.accessibility.AccessibilityWindowInfo.TYPE_APPLICATION){
                        candidate=window;match++;
                        if(samples!=null)firstEmpty=bounds.isEmpty();
                    }
                }
                int count=windows.size();
                proof+=" count="+count+" active="+active+" focused="+focused+" exact="+match+" oldPresent="+oldPresent+layers;
                if(active==1&&focused==1&&match==1){
                    AccessibilityNodeInfo actual=candidate.getRoot();
                    if(actual!=null)try{
                        boolean fresh=actual.refresh(),app=actual.getPackageName()!=null&&a.getPackageName().contentEquals(actual.getPackageName());
                        boolean visible=actual.isVisibleToUser();
                        proof+=" windowRoot="+actual.getWindowId()+" fresh="+fresh+" samePackage="+app+" rootVisible="+visible;
                        boolean sameRoot=fresh&&app&&actual.getWindowId()==expected;
                        boolean exact=sameRoot&&decorWindow(inst,a)==expected;
                        if(Build.VERSION.SDK_INT==30&&stale!=null){
                            Rect bounds=new Rect();
                            candidate.getBoundsInScreen(bounds);
                            boolean secondEmpty=bounds.isEmpty();
                            if(samples!=null&&count==1&&!oldPresent&&sameRoot&&!visible&&firstEmpty)
                                samples.record(a,expected,resumedHere,exact,secondEmpty);
                            exact&=!secondEmpty;
                        }
                        if(hidden!=null&&Build.VERSION.SDK_INT==30&&windows.size()==1&&exact&&!visible&&!oldPresent)
                            hidden[0]=expected;
                        if(exact&&visible&&!oldPresent&&!requireRecovered29)witnessed=expected;
                        if(exact&&visible&&knownNav!=null&&requireRecovered29&&!oldPresent){
                            SortRetirementPolicy.Navigation nav=currentNavigation(a,windows,expected,retiredId);
                            if(nav!=null)proof+=" "+nav.receipt();
                            Rect hostBounds=new Rect();candidate.getBoundsInScreen(hostBounds);
                            boolean fullBounds=hostBounds.equals(screen(a));
                            proof+=" postRebindFullBounds="+fullBounds;
                            if(SortRetirementPolicy.recovered29(knownNav,nav,retiredId,expected,candidate.getLayer(),
                                    windows.size(),true,true,oldPresent,fullBounds))witnessed=expected;
                        }
                        if(exact&&visible&&knownNav!=null&&stale!=null&&retired!=null&&windows.size()==3){
                            SortRetirementPolicy.Navigation nav=currentNavigation(a,windows,expected,retiredId);
                            Rect hostBounds=new Rect(),oldBounds=new Rect();
                            candidate.getBoundsInScreen(hostBounds);retired.getBoundsInScreen(oldBounds);
                            AccessibilityNodeInfo oldRoot=retired.getRoot();
                            boolean rootAbsent=oldRoot==null;if(oldRoot!=null)oldRoot.recycle();
                            proof+=" retiredRootAbsent="+rootAbsent;
                            if(nav!=null)proof+=" "+nav.receipt();
                            boolean inactiveApp=retired.getType()==android.view.accessibility.AccessibilityWindowInfo.TYPE_APPLICATION
                                    &&!retired.isActive()&&!retired.isFocused()&&!retired.isAccessibilityFocused();
                            if(SortRetirementPolicy.stale29(knownNav,nav,retiredId,expected,retired.getLayer(),candidate.getLayer(),
                                    windows.size(),true,true,inactiveApp,rootAbsent,hostBounds.equals(screen(a))&&oldBounds.equals(hostBounds)))
                                stale[0]=proof;
                        }
                        if(exact&&knownNav==null&&stale!=null&&retired!=null&&windows.size()==2
                                &&retired.getType()==android.view.accessibility.AccessibilityWindowInfo.TYPE_APPLICATION
                                &&!retired.isActive()&&!retired.isFocused()&&retired.getLayer()>candidate.getLayer()){
                            Rect hostBounds=new Rect(),oldBounds=new Rect();
                            candidate.getBoundsInScreen(hostBounds);retired.getBoundsInScreen(oldBounds);
                            AccessibilityNodeInfo oldRoot=retired.getRoot();
                            boolean rootAbsent=oldRoot==null; if(oldRoot!=null)oldRoot.recycle();
                            proof+=" retiredRootAbsent="+rootAbsent;
                            if(rootAbsent&&hostBounds.equals(screen(a))&&oldBounds.equals(hostBounds))
                                stale[0]=proof;
                        }
                    }finally{actual.recycle();}
                }
            }finally{
                if(windows!=null)for(android.view.accessibility.AccessibilityWindowInfo window:windows)window.recycle();
                if((prior&flag)==0){info.flags=prior;automation.setServiceInfo(info);}
                android.accessibilityservice.AccessibilityServiceInfo restored=automation.getServiceInfo();
                require(restored!=null&&restored.flags==prior,"interactive window observer flags not restored");
            }
            if(detail!=null){detail.setLength(0);detail.append(proof);}
            android.util.Log.i("AU-QA","PLAYER_MORE_INTERACTIVE_WINDOW "+proof+" matched="+(witnessed>=0));
            return expected>=0&&witnessed==expected&&decorWindow(inst,a)==expected?expected:-1;
        }
    }

    public static int currentWindow(Instrumentation inst,Activity a) { return observeWindow(inst,a,null); }

    static int currentWindow(Instrumentation inst,Activity a,BlockerOwnerProbe blockerProbe) {
        return observeWindow(inst,a,null,blockerProbe);
    }

    public static int ownedWindow(Instrumentation inst,Activity a) throws Exception {
        int[] previous={-1};StringBuilder detail=new StringBuilder();
        try {
            await(()->{
                int window=observeWindow(inst,a,detail);
                if(window>=0&&window==previous[0])return true;
                previous[0]=window;return false;
            },7000,"no two same-window focused application observations");
        }catch(AssertionError failure){throw new AssertionError(failure.getMessage()+" "+detail,failure);}
        return previous[0];
    }

    // Save the already-proved original compositor bytes. Never capture a new, unexamined frame.
    public static void save(Instrumentation inst,String name,boolean legacy,Bitmap bitmap) throws Exception {
        require(bitmap!=null&&!bitmap.isRecycled(),"original frame missing");
        File dir = legacy ? new File(inst.getTargetContext().getFilesDir(),"player-more-sort")
                : new File(inst.getTargetContext().getExternalFilesDir(null),"ui-shots");
        require(dir.isDirectory() || dir.mkdirs(),"screenshot directory");
        File out = new File(dir,name+(legacy?".png.b64":".png"));
        try (FileOutputStream raw = new FileOutputStream(out)) {
            if (legacy) {
                try (android.util.Base64OutputStream encoded = new android.util.Base64OutputStream(raw,android.util.Base64.NO_WRAP)) {
                    require(bitmap.compress(Bitmap.CompressFormat.PNG,100,encoded),"save actual frame");
                }
            } else require(bitmap.compress(Bitmap.CompressFormat.PNG,100,raw),"save actual frame");
        }
    }
}
