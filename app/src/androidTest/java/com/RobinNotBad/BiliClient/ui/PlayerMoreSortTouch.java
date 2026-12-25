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
                    inst.runOnMainSync(()->{for(Activity page:owned)complete[0]&=page.isDestroyed();});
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

    private static View findText(View v, String text) {
        if (v instanceof TextView && text.contentEquals(((TextView)v).getText())) return v;
        if (v instanceof ViewGroup) {
            ViewGroup group = (ViewGroup)v;
            for (int i=0; i<group.getChildCount(); i++) {
                View found = findText(group.getChildAt(i), text);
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
        List<OfflineFeedDeviceEvidence.EntryTarget> result=new ArrayList<>();
        for(String label:labels) {
            View v=findText(a.findViewById(android.R.id.content),label);
            OfflineFeedDeviceEvidence.EntryTarget t=v instanceof TextView
                    ? OfflineFeedDeviceEvidence.completeTextGlyph(a,(TextView)v):null;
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

    private static Proof settled(Instrumentation inst,Activity a,Glyphs provider,String name,Capture failure) throws Exception {
        long end=SystemClock.uptimeMillis()+7000;
        Proof prior=null; Bitmap diagnostic=null; String message="no actual focused target";
        try {
            do {
                int window=currentWindow(inst,a);
                List<OfflineFeedDeviceEvidence.EntryTarget> before=window>=0?read(inst,provider):null;
                if(before==null){
                    message="window="+window+" complete target glyph not available";
                    if(prior!=null){prior.close();prior=null;}
                    SystemClock.sleep(80);continue;
                }
                Bitmap frame=OfflineFeedDeviceEvidence.capture(inst,a);
                if(frame==null){if(prior!=null){prior.close();prior=null;}message="null physical frame";continue;}
                int after=currentWindow(inst,a);
                boolean match=window==after&&same(before,read(inst,provider));
                StringBuilder scores=new StringBuilder();
                for(OfflineFeedDeviceEvidence.EntryTarget target:before){
                    double[] score=target.score(frame);
                    scores.append(target.ink).append('=').append(score[0]).append('/').append(score[1]).append(' ');
                    match&=score[0]>=.45&&score[1]>=20;
                }
                boolean stable=match&&prior!=null&&prior.window==window&&same(prior.targets,before)&&sameFrame(prior.frame,frame);
                message="window="+window+" after="+after+" glyphs="+scores+" match="+match+" stable="+stable;
                android.util.Log.i("AU-QA","PLAYER_MORE_COMPOSITOR "+name+" "+message);
                if(stable){if(prior!=null){prior.close();prior=null;}return new Proof(frame,before,window);}
                if(prior!=null){prior.close();prior=null;}
                if(after==window){
                    if(diagnostic!=null)diagnostic.recycle();
                    diagnostic=frame.copy(Bitmap.Config.ARGB_8888,false);
                }
                if(match)prior=new Proof(frame,before,window);else frame.recycle();
                SystemClock.sleep(90);
            }while(SystemClock.uptimeMillis()<end);
            if(diagnostic!=null&&failure!=null)try{
                failure.save(a,"readiness-failure",diagnostic);
            }catch(Exception|AssertionError failed){message+=" diagnostic="+failed.getClass().getSimpleName();}
            else saveOwnedFailure(inst,a,failure);
            throw new AssertionError("compositor not settled for "+name+": "+message);
        } finally {if(prior!=null)prior.close();if(diagnostic!=null)diagnostic.recycle();}
    }

    private static void recheck(Instrumentation inst,Activity a,Glyphs provider,Proof proof,String name) {
        require(currentWindow(inst,a)==proof.window&&same(proof.targets,read(inst,provider)),
                "actual settled target changed before physical input "+name);
        android.util.Log.i("AU-QA","PLAYER_MORE_PRE_TOUCH "+name+" window="+proof.window+" glyphs="+proof.targets.get(0).ink);
    }

    private static Proof labelWithScroll(Instrumentation inst, Activity a, String text,Capture failure) throws Exception {
        Glyphs provider=()->labels(a,text);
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
                View v=findText(a.findViewById(android.R.id.content),text);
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

    private static void tapLabel(Instrumentation inst,Activity a,String text,Capture capture,String stage) throws Exception {
        try(Proof proof=labelWithScroll(inst,a,text,capture)) {
            if(capture!=null&&stage!=null)capture.save(a,stage,proof.frame);
            recheck(inst,a,()->labels(a,text),proof,text);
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
    }

    /** Center the actual two text rows by a short normal scroll if the next row is cut by
     * the physical bottom edge at 1.8x. Do not drag/drop until both original glyphs fit. */
    private static void revealPair(Instrumentation inst,Activity a,PlayerMoreOrder.Target target,
                                   List<String> order) throws Exception {
        for(int attempt=0;attempt<2;attempt++){
            if(read(inst,()->rows(a,target,order))!=null)return;
            final int[] centers={Integer.MIN_VALUE,Integer.MIN_VALUE};
            inst.runOnMainSync(()->{
                RecyclerView rv=a.findViewById(R.id.recyclerView);
                for(int i=0;i<2;i++){
                    RecyclerView.ViewHolder h=rv.findViewHolderForAdapterPosition(i);
                    if(h==null)return;
                    TextView v=h.itemView.findViewById(R.id.item);android.text.Layout l=v.getLayout();
                    if(l==null||l.getLineCount()==0||!target.label(order.get(i)).contentEquals(v.getText()))return;
                    int[] loc=new int[2];v.getLocationOnScreen(loc);
                    centers[i]=loc[1]+v.getTotalPaddingTop()-v.getScrollY()+
                            (l.getLineTop(0)+l.getLineBottom(l.getLineCount()-1))/2;
                }
            });
            Rect bounds=visible(inst,a,a.findViewById(R.id.recyclerView));
            if(bounds==null||centers[1]==Integer.MIN_VALUE)return;
            int x=bounds.centerX(),top=bounds.top+8,bottom=bounds.bottom-9;
            while(top<bottom&&!OfflineFeedDeviceEvidence.inside(a,x,top))top++;
            while(bottom>top&&!OfflineFeedDeviceEvidence.inside(a,x,bottom))bottom--;
            int slop=ViewConfiguration.get(a).getScaledTouchSlop();
            int delta=(centers[0]+centers[1])/2-(top+bottom)/2;
            if(Math.abs(delta)<2||bottom-top<2*slop+1)return;
            int span=Math.min(bottom-top,Math.abs(delta)+slop);
            ownedWindow(inst,a);
            android.util.Log.i("AU-QA","PLAYER_MORE_PAIR viewport="+bounds+" centers="+centers[0]+","+centers[1]+" dy="+delta);
            drag(inst,x,delta>0?bottom:top,x,delta>0?bottom-span:top+span,0);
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
        try(Proof proof=settled(inst,a,()->rows(a,target,expected),"sort-after",capture)){
            if(capture!=null)capture.save(a,"after",proof.frame);
        }
        return expected;
    }

    private static String entry(PlayerMoreOrder.Target target) {
        return target == PlayerMoreOrder.Target.AUDIO ? "圆屏音频「更多」排序" : "圆屏音乐「更多」排序";
    }

    private static void back(Instrumentation inst) { inst.sendKeyDownUpSync(KeyEvent.KEYCODE_BACK); inst.waitForIdleSync(); }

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

    public static void runSettings(Instrumentation inst, float scale, boolean legacy) throws Exception {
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
                    tapLabel(inst,main,"内置播放器设置",(a,stage,frame)->save(inst,prefix+"-main-"+stage,false,frame),null);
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
                    back(inst);
                    require(pages.await(inst, SettingTerminalPlayerActivity.class, null)==settings,"untouched Back lost settings owner");
                    require(!prefs.contains(target.key), "leaving untouched sort persisted defaults");
                    Activity sorting = open(inst,pages,settings,target,untouched,capture,null);
                    List<String> order = swapFirstTwo(inst, sorting, target,capture);
                    int beforeRecreate=pages.createdCount(type(target));
                    inst.runOnMainSync(sorting::recreate);
                    Activity recreated = pages.await(inst,type(target),sorting);
                    require(pages.createdCount(type(target))==beforeRecreate+1,"recreate did not create exactly one new sort page");
                    firstTwo(inst,recreated,target,order);
                    require(PlayerMoreOrder.serialize(order).equals(PlayerMoreOrder.stored(target)),
                            "recreated sort lost persistence");
                    require(java.util.Objects.equals(previousOther,prefs.getAll().get(other.key)),
                            "other player order changed");
                    try(Proof proof=settled(inst,recreated,()->rows(recreated,target,order),"sort-recreated",capture)){
                        capture.save(recreated,"recreated",proof.frame);
                    }
                    back(inst);
                    require(pages.await(inst,SettingTerminalPlayerActivity.class,null)==settings,"recreated Back lost settings owner");
                    Activity reopened = open(inst,pages,settings,target,recreated,capture,null);
                    firstTwo(inst,reopened,target,order);
                    try(Proof proof=settled(inst,reopened,()->rows(reopened,target,order),"sort-reopen",capture)){
                        // Verify the reopened original frame before returning, not just the adapter.
                    }
                    back(inst);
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
                inst.runOnMainSync(()->{
                    try {
                        SharedPreferences.Editor e=prefs.edit();
                        restore(e,"dpi",before.get("dpi"));
                        restore(e,audio.key,before.get(audio.key));
                        restore(e,music.key,before.get(music.key));
                        require(e.commit(),"restore sort fixture");
                        // Match the real Settings density-reset path and existing MenuMediaGlyphContract.
                        // Restoring the preference alone leaves the shared Configuration scaled.
                        BiliTerminal.DPI_FORCE_CHANGE=true;
                        Context restored=BiliTerminal.getFitDisplayContext(ctx);
                        after[0]=restored.getResources().getDisplayMetrics().densityDpi;
                        after[1]=ctx.getResources().getConfiguration().densityDpi;
                        after[2]=ctx.getResources().getDisplayMetrics().densityDpi;
                    }finally{BiliTerminal.DPI_FORCE_CHANGE=originalForce;}
                });
                require(after[0]==(int)(physicalDpi*originalScale)&&after[1]==originalConfig&&after[2]==originalMetrics,
                        "density after sort restore="+java.util.Arrays.toString(after)+" original="+originalConfig+"/"+originalMetrics);
                android.util.Log.i("AU-QA","PLAYER_MORE_DPI_RESTORED scale="+scale+" actual="+java.util.Arrays.toString(after));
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

    private static int observeWindow(Instrumentation inst,Activity a,StringBuilder detail) {
        int decor=decorWindow(inst,a);
        AccessibilityNodeInfo node=inst.getUiAutomation().getRootInActiveWindow();
        try {
            boolean fresh=node!=null&&node.refresh();
            int active=node==null?-1:node.getWindowId();
            boolean app=node!=null&&a.getPackageName().contentEquals(node.getPackageName()==null?"":node.getPackageName());
            boolean visible=node!=null&&node.isVisibleToUser();
            boolean stable=fresh&&decor>=0&&active==decor&&app&&visible&&decorWindow(inst,a)==decor;
            if(detail!=null){
                detail.setLength(0);
                detail.append("expected=").append(a.getClass().getSimpleName()).append(" decor=").append(decor)
                    .append(" active=").append(active).append(" fresh=").append(fresh).append(" samePackage=").append(app).append(" rootVisible=").append(visible);
            }
            return stable?decor:-1;
        }finally{if(node!=null)node.recycle();}
    }

    public static int currentWindow(Instrumentation inst,Activity a) { return observeWindow(inst,a,null); }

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
