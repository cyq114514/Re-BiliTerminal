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

/** Test-only bridge to the existing complete per-glyph, real compositor and physical circle
 * evidence. No product input hook, screenshot surrogate, view.draw screenshot or direct click. */
public final class HiwearAccountVisualEvidence {
    private final Instrumentation runner;
    public HiwearAccountVisualEvidence(Instrumentation runner){this.runner=runner;}
    private void main(Runnable r){if(Looper.myLooper()==Looper.getMainLooper())r.run();else runner.runOnMainSync(r);}
    private static void require(boolean ok,String message){if(!ok)throw new AssertionError(message);}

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
        int local=decorWindow(a);if(local<0)return -1;
        AccessibilityNodeInfo active=runner.getUiAutomation().getRootInActiveWindow();
        if(active!=null)try {
            return active.refresh()&&active.getWindowId()==local&&active.isVisibleToUser()
                    &&a.getPackageName().contentEquals(active.getPackageName()==null?"":active.getPackageName())
                    &&decorWindow(a)==local?local:-1;
        }finally{active.recycle();}
        // Same strictly scoped API28 active-root absence fallback proven by Stage1.
        return Build.VERSION.SDK_INT==28 && Api21.exact(runner,a,local) && decorWindow(a)==local?local:-1;
    }
    @androidx.annotation.RequiresApi(21)
    private static final class Api21{
        static boolean exact(Instrumentation r,Activity a,int id){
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
            last=id;SystemClock.sleep(90);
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
    private Snapshot snapshot(Activity a,TextView t,int scrollId,boolean clickable){
        Snapshot[] value={null};
        main(()->{
            if(!t.isShown()||!t.isAttachedToWindow()||!childOf(t,a.findViewById(scrollId))||
                    (clickable&&(!t.isEnabled()||!t.isClickable())))return;
            Surface surface=new Surface(a,scrollId);
            OfflineFeedDeviceEvidence.EntryTarget glyph=OfflineFeedDeviceEvidence.completeTextGlyph(a,t);
            if(glyph!=null&&surface.fits(glyph.ink,glyph.x,glyph.y))
                value[0]=new Snapshot(glyph,t instanceof CompoundButton?(((CompoundButton)t).isChecked()?1:0):-1,surface);
        });
        return value[0];
    }
    private static final class Snapshot {
        final OfflineFeedDeviceEvidence.EntryTarget target;final int checked;final Surface surface;
        Snapshot(OfflineFeedDeviceEvidence.EntryTarget target,int checked,Surface surface){
            this.target=target;this.checked=checked;this.surface=surface;
        }
        boolean same(Snapshot next){return next!=null&&checked==next.checked&&surface.same(next.surface)&&target.same(next.target);}
    }
    public static final class Proof implements AutoCloseable{
        private final Snapshot snapshot;
        public final int owner,window,checked,scroll;
        public final Bitmap first,second;
        public final Rect ink,viewport;public final int x,y; public final boolean nativeRound,logicalRound;
        public final double[] firstScore,secondScore;
        private Proof(Activity a,int window,int scroll,Snapshot snap,Bitmap first,Bitmap second,double[] p,double[] q){
            this.owner=System.identityHashCode(a);this.window=window;this.scroll=scroll;this.snapshot=snap;
            this.checked=snap.checked;this.ink=new Rect(snap.target.ink);this.first=first;this.second=second;
            viewport=new Rect(snap.surface.viewport);x=snap.target.x;y=snap.target.y;
            nativeRound=snap.surface.nativeRound;logicalRound=snap.surface.logicalRound;
            firstScore=p;secondScore=q;
        }
        @Override public void close(){first.recycle();second.recycle();}
    }

    private Proof painted(Activity a,TextView view,int scrollId,boolean clickable){
        long end=SystemClock.uptimeMillis()+6500;
        Snapshot prior=null;Bitmap oldFrame=null;double[] oldScore=null;int oldWindow=-1;
        try {
            while(SystemClock.uptimeMillis()<end){
                int owner=ownedWindow(a);Snapshot now=owner<0?null:snapshot(a,view,scrollId,clickable);
                if(now!=null){
                    Bitmap frame=OfflineFeedDeviceEvidence.capture(runner,a);
                    if(frame!=null){
                        boolean retain=false;
                        try{
                            Snapshot after=snapshot(a,view,scrollId,clickable);double[] score=now.target.score(frame);
                            boolean good=frame.getWidth()==now.surface.w&&frame.getHeight()==now.surface.h&&now.same(after)&&owner==ownedWindow(a)&&score[0]>=.45&&score[1]>=20;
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
        for(int drag=0;drag<=48;drag++){
            awaitOwner(a);
            if(snapshot(a,view,scrollId,clickable)!=null)return painted(a,view,scrollId,clickable);
            if(drag==48)break;
            Rect area=viewport(a,scrollId);int[] delta={0};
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
            });
            physicalScroll(a,scrollId,delta[0]);
        }
        throw new AssertionError("full glyph not reached by physical scroll");
    }

    public void tap(Activity a,TextView view,int scrollId){
        try(Proof proof=reveal(a,view,scrollId,true)){
            require(proof.window==awaitOwner(a)&&proof.snapshot.same(snapshot(a,view,scrollId,true)),"exact drawn label at real touch");
            tapAt(proof.snapshot.target.x,proof.snapshot.target.y);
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
                tapAt(hit.centerX(),hit.centerY());return;
            }
            int[] center={0};main(()->{int[] p=new int[2];edit.getLocationOnScreen(p);center[0]=p[1]+edit.getHeight()/2;});
            int d=center[0]-area.centerY();physicalScroll(a,scrollId,Math.abs(d)<12?(d<0?-16:16):d);
        }
        throw new AssertionError("actual editor focus point not reached");
    }
    private void physicalScroll(Activity a,int scrollId,int wanted){
        int owner=awaitOwner(a);Rect area=viewport(a,scrollId);
        Surface[] actual={null};main(()->actual[0]=new Surface(a,scrollId));Surface surf=actual[0];
        int x=area.centerX(),margin=Math.max(6,area.height()/10),lo=area.top+margin,hi=area.bottom-margin;
        while(lo<hi&&!surf.inside(x,lo))lo+=2;
        while(hi>lo&&!surf.inside(x,hi))hi-=2;
        require(ownedWindow(a)==owner,"same native window before safe scroll");
        require(hi-lo>24,"physical safe stroke");
        int dist=Math.max(16,Math.min(Math.abs(wanted),hi-lo-4));require(dist<=hi-lo,"physical stroke fits");
        int from=wanted>0?(lo+hi+dist)/2:(lo+hi-dist)/2,to=wanted>0?from-dist:from+dist;
        long down=SystemClock.uptimeMillis();event(down,MotionEvent.ACTION_DOWN,x,from);
        for(int i=1;i<=5;i++){SystemClock.sleep(24);event(down,MotionEvent.ACTION_MOVE,x,from+(to-from)*i/5f);}
        SystemClock.sleep(80);event(down,MotionEvent.ACTION_UP,x,to);runner.waitForIdleSync();SystemClock.sleep(90);
    }
    private void tapAt(int x,int y){long down=SystemClock.uptimeMillis();event(down,MotionEvent.ACTION_DOWN,x,y);event(down,MotionEvent.ACTION_UP,x,y);runner.waitForIdleSync();SystemClock.sleep(80);}
    private void event(long down,int action,float x,float y){
        MotionEvent e=MotionEvent.obtain(down,SystemClock.uptimeMillis(),action,x,y,0);e.setSource(InputDevice.SOURCE_TOUCHSCREEN);
        try{runner.sendPointerSync(e);}finally{e.recycle();}
    }
}
