package com.RobinNotBad.BiliClient.ui;

import static org.junit.Assert.*;

import android.app.Instrumentation;
import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;
import android.graphics.Rect;
import android.os.Build;
import android.os.Bundle;
import android.os.SystemClock;
import android.view.View;
import android.view.accessibility.AccessibilityNodeInfo;
import android.widget.CompoundButton;
import android.widget.FrameLayout;
import android.widget.TextView;

import androidx.recyclerview.widget.RecyclerView;
import androidx.test.core.app.ActivityScenario;
import androidx.test.platform.app.InstrumentationRegistry;
import androidx.test.uiautomator.UiDevice;

import com.RobinNotBad.BiliClient.BuildConfig;
import com.RobinNotBad.BiliClient.BiliTerminal;
import com.RobinNotBad.BiliClient.R;
import com.RobinNotBad.BiliClient.activity.reply.ReplyFragment;
import com.RobinNotBad.BiliClient.activity.reply.WriteReplyActivity;
import androidx.test.runner.intent.IntentMonitorRegistry;
import androidx.test.runner.intent.IntentCallback;
import java.util.concurrent.LinkedBlockingQueue;
import java.util.concurrent.BlockingQueue;
import com.RobinNotBad.BiliClient.activity.settings.SettingRepliesActivity;
import com.RobinNotBad.BiliClient.activity.settings.SettingSearchActivity;
import com.RobinNotBad.BiliClient.model.SettingSection;
import com.RobinNotBad.BiliClient.util.NetWorkUtil;
import com.RobinNotBad.BiliClient.util.SharedPreferencesUtil;

import org.json.JSONObject;

import java.io.File;
import java.lang.reflect.Field;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.List;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;

import okhttp3.MediaType;
import okhttp3.OkHttpClient;
import okhttp3.Protocol;
import okhttp3.Request;
import okhttp3.Response;
import okhttp3.ResponseBody;

/** Actual switches, generation-pinned read paths and physical scrolling. No external calls. */
final class ReplyPreferencesDeviceContract {
    private static final String HINT=SharedPreferencesUtil.FOLDED_REPLY_HINT, LEGACY="reply_legacy_paging";
    private static final String HINT_LABEL="显示评论加载数量", LEGACY_LABEL="使用旧版评论分页接口（实验）";
    private static final long OID=74002381L+1000, UNKNOWN=OID+1, ZERO=OID+2, DENIED=OID+3,
            SEEK=OID+4, RACE=OID+5, NEXT_DENIED=OID+6, KNOWN=OID+7, TYPE_CHANGE=OID+8;
    private static final String SIGNED="/x/v2/reply/wbi/main", NUMBERED="/x/v2/reply";

    private static Instrumentation instrumentation() { return InstrumentationRegistry.getInstrumentation(); }
    private static SharedPreferences guest() {
        Context ctx=instrumentation().getTargetContext();
        assertTrue(BuildConfig.DEBUG && "com.RobinNotBad.BiliClient.re.test".equals(ctx.getPackageName()));
        SharedPreferences p=SharedPreferencesUtil.getSharedPreferences();
        assertEquals("disposable guest",0,p.getLong(SharedPreferencesUtil.mid,0L));
        assertTrue("no credentials",p.getString(SharedPreferencesUtil.cookies,"").isEmpty());
        return p;
    }
    private static void restore(SharedPreferences p,String key,Object prior) {
        SharedPreferences.Editor e=p.edit();
        if(prior==null)e.remove(key);else if(prior instanceof Boolean)e.putBoolean(key,(Boolean)prior);
        else if(prior instanceof Float)e.putFloat(key,(Float)prior);
        else if(prior instanceof Integer)e.putInt(key,(Integer)prior);
        else throw new AssertionError("unexpected original pref type");
        assertTrue(e.commit());
    }
    private static void screenshot(UiDevice d,String name) {
        File dir=new File(instrumentation().getTargetContext().getExternalFilesDir(null),"ui-shots");
        assertTrue(dir.isDirectory()||dir.mkdirs());
        assertEquals(instrumentation().getTargetContext().getPackageName(),d.getCurrentPackageName());
        assertTrue("real screenshot "+name,d.takeScreenshot(new File(dir,name+".png")));
    }
    private static void witness(String message) {
        Bundle b=new Bundle(); b.putString("stream","\n"+message+"\n");instrumentation().sendStatus(2,b);
    }

    static void settings() throws Exception {
        SharedPreferences p=guest();Object h=p.getAll().get(HINT), l=p.getAll().get(LEGACY),scale=p.getAll().get("dpi");
        Instrumentation inst=instrumentation();
        Context ctx=inst.getTargetContext();
        final int originalConfig=ctx.getResources().getConfiguration().densityDpi;
        final int originalMetrics=ctx.getResources().getDisplayMetrics().densityDpi;
        final int physicalDpi=inst.getContext().getResources().getDisplayMetrics().densityDpi;
        final int originalActivityDpi=(int)(physicalDpi*p.getFloat("dpi",1f));
        boolean originalForce=BiliTerminal.DPI_FORCE_CHANGE;
        // AutoCloseable preserves the first test failure; a cleanup failure is suppressed,
        // instead of overwriting its reachability evidence and screenshot.
        try(AutoCloseable ignored=()->{
            restore(p,HINT,h);restore(p,LEGACY,l);restore(p,"dpi",scale);
            int[] fitted={-1,-1};
            // The real settings editor requests a fitted context when changing the UI scale.
            // Leave that request active through a REAL new activity, not merely the
            // instrumentation target's Context (D failed here: fitted 320, activity 480).
            try {
                inst.runOnMainSync(()->{
                    BiliTerminal.DPI_FORCE_CHANGE=true;
                    fitted[0]=BiliTerminal.getFitDisplayContext(ctx).getResources().getDisplayMetrics().densityDpi;
                });
                assertEquals("restored fitted density",originalActivityDpi,fitted[0]);
                try(ActivityScenario<SettingRepliesActivity> rebuilt=ActivityScenario.launch(
                        new Intent(ctx,SettingRepliesActivity.class))){
                    rebuilt.onActivity(a->{
                        fitted[0]=a.getResources().getDisplayMetrics().densityDpi;
                        fitted[1]=a.getResources().getConfiguration().densityDpi;
                    });
                }
                assertEquals("real activity rebuilding original fitted metrics",originalActivityDpi,fitted[0]);
                assertEquals("real activity rebuilding original configuration density",originalActivityDpi,fitted[1]);
            } finally {inst.runOnMainSync(()->BiliTerminal.DPI_FORCE_CHANGE=originalForce);}
            // Verify a separate ordinary launch *after* the temporary force flag is restored.
            // Assert the true metrics, not a synthetic override or merely the preference.
            try(ActivityScenario<SettingRepliesActivity> restored=ActivityScenario.launch(
                    new Intent(ctx,SettingRepliesActivity.class))){
                restored.onActivity(a->{
                    fitted[0]=a.getResources().getDisplayMetrics().densityDpi;
                    fitted[1]=a.getResources().getConfiguration().densityDpi;
                });
            }
            inst.waitForIdleSync();
            assertEquals("fresh activity metrics after 1.8x and flag restored",originalActivityDpi,fitted[0]);
            assertEquals("fresh activity configuration after 1.8x and flag restored",originalActivityDpi,fitted[1]);
            assertEquals("original force flag",originalForce,BiliTerminal.DPI_FORCE_CHANGE);
            assertEquals("target configuration after cleanup",originalConfig,ctx.getResources().getConfiguration().densityDpi);
            assertEquals("target display metrics after cleanup",originalMetrics,ctx.getResources().getDisplayMetrics().densityDpi);
            witness("REPLY_DENSITY_RESTORED activity="+originalActivityDpi+" config="+originalConfig+" metrics="+originalMetrics);
        }){
            assertTrue(p.edit().remove(HINT).remove(LEGACY).putFloat("dpi",1.8f).commit());
            inst.runOnMainSync(()->BiliTerminal.DPI_FORCE_CHANGE=true);
            // Existing user preference persists, independent of the new experimental switch.
            toggleSetting(HINT,HINT_LABEL,false,true,true,"reply-count");
            assertTrue(p.getBoolean(HINT,false));assertFalse(p.getBoolean(LEGACY,false));
            toggleSetting(LEGACY,LEGACY_LABEL,false,true,true,"reply-legacy");
            assertTrue(p.getBoolean(HINT,false));assertTrue(p.getBoolean(LEGACY,false));
            toggleSetting(LEGACY,LEGACY_LABEL,true,false,true,null);
            assertTrue(p.getBoolean(HINT,false));assertFalse(p.getBoolean(LEGACY,true));
            toggleSetting(HINT,HINT_LABEL,true,false,true,null);
            assertFalse(p.getBoolean(HINT,true));assertFalse(p.getBoolean(LEGACY,true));
            witness("REPLY_SETTINGS_WITNESS defaults=off/off actualTouch=true recreated=true independent=true scale=1.8");
            // On the 384px / 320dpi standard round watch, 1.5x is exactly 128dp.
            // Do not claim this additional boundary on any nonmatching guest.
            int width=UiDevice.getInstance(inst).getDisplayWidth(),dpi150=(int)(physicalDpi*1.5f);
            if((long)width*160==128L*dpi150) {
                assertTrue(p.edit().putFloat("dpi",1.5f).commit());
                toggleSetting(LEGACY,LEGACY_LABEL,false,true,true,"reply-legacy-128dp",1.5f);
                assertFalse(p.getBoolean(HINT,true));assertTrue(p.getBoolean(LEGACY,false));
                toggleSetting(LEGACY,LEGACY_LABEL,true,false,false,null,1.5f);
                assertFalse(p.getBoolean(HINT,true));assertFalse(p.getBoolean(LEGACY,true));
                witness("REPLY_SETTINGS_BOUNDARY exactWidthDp=128 scale=1.5 touch=on/off recreated=true");
            }
        }
    }

    private static void toggleSetting(String key,String title,boolean before,boolean after,
                                      boolean recreate,String shot) throws Exception {
        toggleSetting(key,title,before,after,recreate,shot,1.8f);
    }

    private static void toggleSetting(String key,String title,boolean before,boolean after,
                                      boolean recreate,String shot,float expectedScale) throws Exception {
        Context ctx=instrumentation().getTargetContext();
        UiDevice d=UiDevice.getInstance(instrumentation());
        List<SettingSection> sections=SettingRepliesActivity.buildSections(ctx);
        int index=-1, matches=0;
        for(int i=0;i<sections.size();i++) if(key.equals(sections.get(i).id)){
            index=i;matches++;assertEquals(title,sections.get(i).name);assertEquals("false",sections.get(i).defaultValue);
        }
        assertEquals("one actual setting entry",1,matches);
        try(ActivityScenario<SettingRepliesActivity> scenario=ActivityScenario.launch(
                new Intent(ctx,SettingRepliesActivity.class).putExtra(SettingSearchActivity.EXTRA_SCROLL_TITLE,title))) {
            scenario.onActivity(a->{
                float real=instrumentation().getContext().getResources().getDisplayMetrics().density;
                float actual=a.getResources().getDisplayMetrics().density;
                assertEquals("actual layout density at "+expectedScale+"x",real*expectedScale,actual,real*.04f);
            });
            TrackHit hit=awaitToggle(scenario,d,index,title,before,shot==null?null:shot+"-off-title");
            if(shot!=null)screenshot(d,shot+"-off");
            // A screenshot may yield to layout; revalidate the identical painted control
            // before sending the physical tap. Never click an earlier cell's coordinates.
            TrackHit current=awaitControl(scenario,d,index,title,before);
            assertTrue("same setting owner after capture",hit.sameOwner(current));
            tapPaintedSwitch(scenario,d,current,key,index,before,after);
            awaitToggle(scenario,d,index,title,after,shot==null?null:shot+"-on-title");
            assertEquals(after,guest().getBoolean(key,!after));
            if(shot!=null)screenshot(d,shot+"-on");
            if(recreate){scenario.recreate();awaitToggle(scenario,d,index,title,after,null);assertEquals(after,guest().getBoolean(key,!after));}
        }
    }

    private static Rect visible(View v) {
        Rect r=new Rect(); if(v==null||!v.isShown()||!v.getGlobalVisibleRect(r))return new Rect();
        int[] xy=new int[2];v.getRootView().getLocationOnScreen(xy);r.offset(xy[0],xy[1]);return r;
    }
    private static boolean safe(Context c,UiDevice d,int x,int y) {
        if(!com.RobinNotBad.BiliClient.util.ScreenProfile.isRoundUi(c))return true;
        double dx=x-d.getDisplayWidth()/2.0,dy=y-d.getDisplayHeight()/2.0,r=Math.min(d.getDisplayWidth(),d.getDisplayHeight())/2.0-3;
        return dx*dx+dy*dy<r*r;
    }
    /** Child-local point to physical screen (all ancestor scroll/scale/translation included, API 19). */
    private static float[] screenPoint(View v,float x,float y) {
        float[] p={x,y};
        View node=v;
        while(node.getParent() instanceof View){
            View parent=(View)node.getParent();
            node.getMatrix().mapPoints(p);
            p[0]+=node.getLeft()-parent.getScrollX();p[1]+=node.getTop()-parent.getScrollY();
            node=parent;
        }
        int[] xy=new int[2];node.getLocationOnScreen(xy);
        p[0]+=xy[0];p[1]+=xy[1];return p;
    }

    private static boolean visibleCorner(View v,float x,float y,Rect clip,UiDevice device) {
        float[] p=screenPoint(v,x,y);
        // The clip and the transformed point are both in physical screen pixels.
        int px=(int)Math.floor(p[0]),py=(int)Math.floor(p[1]);
        return clip.contains(px,py)&&safe(v.getContext(),device,px,py);
    }

    private static TrackHit awaitToggle(ActivityScenario<SettingRepliesActivity> scene,UiDevice d,int index,
                                    String title,boolean state,String titleShot) {
        awaitSettingPart(scene,d,index,title,state,true,null);
        if (titleShot!=null) screenshot(d,titleShot);
        return awaitControl(scene,d,index,title,state);
    }

    private static TrackHit awaitControl(ActivityScenario<SettingRepliesActivity> scene,UiDevice d,int index,
                                          String title,boolean state) {
        AtomicReference<TrackHit> result=new AtomicReference<>();
        awaitSettingPart(scene,d,index,title,state,false,result);
        return result.get();
    }

    private static final class TrackHit {
        final SettingRepliesActivity activity;
        final View card;
        final CompoundButton control;
        final Rect clip,ink,thumb,track;
        final int x,y;
        TrackHit(SettingRepliesActivity activity,View card,CompoundButton control,Rect clip,Rect ink,Rect thumb,Rect track) {
            this.activity=activity;this.card=card;this.control=control;this.clip=new Rect(clip);
            this.ink=ink;this.thumb=thumb;this.track=track;
            x=thumb.centerX();y=thumb.centerY();
        }
        boolean sameOwner(TrackHit h){
            return h!=null&&activity==h.activity&&card==h.card&&control==h.control;
        }
        boolean stable(TrackHit h){
            return sameOwner(h)&&clip.equals(h.clip)&&ink.equals(h.ink)&&thumb.equals(h.thumb)
                    &&track.equals(h.track)&&x==h.x&&y==h.y;
        }
        String geometry(){return "clip="+clip+" ink="+ink+" thumb="+thumb+" track="+track+" point="+x+","+y;}
    }

    private static Rect actualScreenBounds(View view,Rect b) {
        float[] a=screenPoint(view,b.left,b.top),c=screenPoint(view,b.right,b.top);
        float[] d=screenPoint(view,b.left,b.bottom),e=screenPoint(view,b.right,b.bottom);
        return new Rect((int)Math.floor(Math.min(Math.min(a[0],c[0]),Math.min(d[0],e[0]))),
                (int)Math.floor(Math.min(Math.min(a[1],c[1]),Math.min(d[1],e[1]))),
                (int)Math.ceil(Math.max(Math.max(a[0],c[0]),Math.max(d[0],e[0]))),
                (int)Math.ceil(Math.max(Math.max(a[1],c[1]),Math.max(d[1],e[1]))));
    }

    private static TrackHit trackHit(SettingRepliesActivity a,RecyclerView.ViewHolder h,CompoundButton toggle,
                                     Rect clip,Rect ink,Rect thumb,Rect track) {
        return new TrackHit(a,h.itemView,toggle,clip,actualScreenBounds(toggle,ink),
                actualScreenBounds(toggle,thumb),actualScreenBounds(toggle,track));
    }

    /** Passive root-window receipt. Delegate exactly once; no replacement touch/click listener,
     * no programmatic click, no swallowing events and no second attempt if the real tap failed.
     * The listener counts only actual preference changes from this switch. */
    private static void tapPaintedSwitch(ActivityScenario<SettingRepliesActivity> scene,UiDevice d,
                                         TrackHit selected,String key,int index,boolean before,boolean after) throws Exception {
        SharedPreferences p=guest();
        final List<String> events=Collections.synchronizedList(new ArrayList<>());
        AtomicInteger writes=new AtomicInteger(),down=new AtomicInteger(),up=new AtomicInteger();
        AtomicReference<android.view.Window.Callback> original=new AtomicReference<>(),observer=new AtomicReference<>();
        AtomicReference<Boolean> checked=new AtomicReference<>();
        SharedPreferences.OnSharedPreferenceChangeListener change=(prefs,k)->{
            if(key.equals(k))writes.incrementAndGet();
        };
        p.registerOnSharedPreferenceChangeListener(change);
        try(AutoCloseable cleanup=()->{
            try{
                if(observer.get()!=null)scene.onActivity(a->{
                    assertSame("restore exact owned window callback",observer.get(),a.getWindow().getCallback());
                    a.getWindow().setCallback(original.get());
                });
            }finally{
                p.unregisterOnSharedPreferenceChangeListener(change);
                witness("REPLY_TAP_EVENTS index="+index+" before="+before+" after="+after
                        +" writes="+writes.get()+" checked="+checked.get()+" pref="+p.getBoolean(key,before)
                        +" "+selected.geometry()+" events="+events);
            }
        }){
            scene.onActivity(a->{
                assertSame("active activity remains the selected owner",selected.activity,a);
                RecyclerView.ViewHolder holder=a.recyclerView.findViewHolderForAdapterPosition(index);
                assertNotNull(holder);assertSame(selected.card,holder.itemView);
                assertSame(selected.control,holder.itemView.findViewById(R.id.setting_switch));
                assertTrue("focused real drawable owner",a.hasWindowFocus()&&selected.control.isShown()
                        &&selected.control.isEnabled()&&selected.control.isClickable()
                        &&a.recyclerView.getScrollState()==RecyclerView.SCROLL_STATE_IDLE);
                assertEquals(before,selected.control.isChecked());
                androidx.appcompat.widget.SwitchCompat sw=(androidx.appcompat.widget.SwitchCompat)selected.control;
                Rect track=new Rect(sw.getTrackDrawable().getBounds());
                Rect thumb=new Rect(sw.getThumbDrawable().getBounds());Rect ink=new Rect(track);ink.union(thumb);
                track.offset(-sw.getScrollX(),-sw.getScrollY());thumb.offset(-sw.getScrollX(),-sw.getScrollY());
                ink.offset(-sw.getScrollX(),-sw.getScrollY());
                Rect clip=visible(sw);assertTrue(clip.intersect(visible(a.recyclerView))
                        &&clip.intersect(0,0,d.getDisplayWidth(),d.getDisplayHeight()));
                TrackHit now=trackHit(a,holder,sw,clip,ink,thumb,track);
                assertTrue("physical geometry unchanged at input: "+now.geometry(),selected.stable(now));
                assertTrue("actual thumb center inside owned rendered switch",now.thumb.contains(now.x,now.y)
                        &&now.ink.contains(now.x,now.y)&&now.clip.contains(now.x,now.y)&&safe(a,d,now.x,now.y));
                android.view.Window w=a.getWindow();
                android.view.Window.Callback prior=w.getCallback();
                assertNotNull(prior);original.set(prior);
                androidx.appcompat.view.WindowCallbackWrapper wrapper=new androidx.appcompat.view.WindowCallbackWrapper(prior) {
                    @Override public boolean dispatchTouchEvent(android.view.MotionEvent event){
                        int action=event.getActionMasked(),x=Math.round(event.getRawX()),y=Math.round(event.getRawY());
                        boolean selectedOwner=a.hasWindowFocus()
                                &&a.recyclerView.findViewHolderForAdapterPosition(index)==holder
                                &&selected.control.isShown()&&selected.thumb.contains(x,y)
                                &&visible(selected.control).contains(x,y);
                        if(action==android.view.MotionEvent.ACTION_DOWN&&selectedOwner)down.incrementAndGet();
                        if(action==android.view.MotionEvent.ACTION_UP&&selectedOwner)up.incrementAndGet();
                        boolean result=super.dispatchTouchEvent(event);
                        events.add("action="+action+" t="+event.getEventTime()+" down="+event.getDownTime()
                                +" xy="+x+","+y+" focusedOwner="+selectedOwner+" dispatch="+result
                                +" checked="+selected.control.isChecked());
                        return result;
                    }
                };
                observer.set(wrapper);w.setCallback(wrapper);
            });
            assertTrue("target package before physical switch tap",instrumentation().getTargetContext().getPackageName().equals(d.getCurrentPackageName()));
            assertTrue("physical thumb center click",d.click(selected.x,selected.y));
            long until=SystemClock.uptimeMillis()+1500;
            do {
                scene.onActivity(a->{
                    RecyclerView.ViewHolder holder=a.recyclerView.findViewHolderForAdapterPosition(index);
                    CompoundButton current=holder==null?null:holder.itemView.findViewById(R.id.setting_switch);
                    checked.set(current==null?null:current.isChecked());
                });
                if(Boolean.valueOf(after).equals(checked.get())&&p.getBoolean(key,!after)==after)break;
                SystemClock.sleep(80);
            }while(SystemClock.uptimeMillis()<until);
            if(!Boolean.valueOf(after).equals(checked.get())||p.getBoolean(key,!after)!=after){
                if(instrumentation().getTargetContext().getPackageName().equals(d.getCurrentPackageName()))
                    screenshot(d,"reply-settings-no-change-"+index+"-"+before);
            }
        }
        assertEquals("exact real DOWN on visible thumb",1,down.get());
        assertEquals("exact real UP on visible thumb",1,up.get());
        assertEquals("physical tap must change switch (first failure retained)",Boolean.valueOf(after),checked.get());
        assertEquals("physical tap must persist switch",after,p.getBoolean(key,!after));
        assertEquals("one actual matching preference change",1,writes.get());
    }

    // Never compare an unscaled Layout metric to a clipped/scaled View rectangle.
    // All glyph corners are mapped to the same physical space as the clip and the safe circle.
    private static Rect awaitSettingPart(ActivityScenario<SettingRepliesActivity> scene,UiDevice d,int index,
                                         String title,boolean state,boolean readLabel,AtomicReference<TrackHit> confirmed) {
        TrackHit previous=null;
        long end=SystemClock.uptimeMillis()+15000;
        int drags=0;
        AtomicReference<String> evidence=new AtomicReference<>("no layout");
        do {
            AtomicReference<Rect> point=new AtomicReference<>(), scroll=new AtomicReference<>();
            AtomicInteger distance=new AtomicInteger(),slop=new AtomicInteger();
            AtomicReference<TrackHit> measured=new AtomicReference<>();
            scene.onActivity(a->{
                RecyclerView list=a.recyclerView;
                slop.set(android.view.ViewConfiguration.get(a).getScaledTouchSlop());
                if(!a.hasWindowFocus()||list.isComputingLayout()||list.hasPendingAdapterUpdates()
                        ||list.getScrollState()!=RecyclerView.SCROLL_STATE_IDLE)return;
                Rect viewport=visible(list);
                if(viewport.isEmpty())return;
                RecyclerView.ViewHolder h=list.findViewHolderForAdapterPosition(index);
                if(h==null){
                    int first=((androidx.recyclerview.widget.LinearLayoutManager)list.getLayoutManager()).findFirstVisibleItemPosition();
                    evidence.set("index="+index+" first="+first+" viewport="+viewport);
                    distance.set((index>=first?1:-1)*Math.max(16,viewport.height()/3));
                    scroll.set(viewport);return;
                }
                CompoundButton toggle=h.itemView.findViewById(R.id.setting_switch);
                TextView stacked=h.itemView.findViewById(R.id.compact_reply_switch_title);
                // A real visible title plus exactly one named, checkable control. Normal
                // width uses the control's own text; compact has a separate full-width title.
                if(toggle==null||!toggle.isEnabled()||!toggle.isShown())return;
                android.util.DisplayMetrics dm=a.getResources().getDisplayMetrics();
                assertEquals("only ultra-narrow layout stacks the label",dm.widthPixels>0&&(long)dm.widthPixels*160<=128L*dm.densityDpi,stacked!=null);
                TextView label=stacked!=null?stacked:toggle;
                assertEquals(title,label.getText().toString());
                if(stacked!=null)assertEquals(title,String.valueOf(toggle.getContentDescription()));
                if(toggle.isChecked()!=state){evidence.set("actual checked="+toggle.isChecked());return;}
                View target=readLabel?label:toggle;
                Rect full=visible(target);
                boolean withinViewport=full.intersect(viewport)&&full.intersect(0,0,d.getDisplayWidth(),d.getDisplayHeight());
                android.text.Layout layout=label.getLayout();
                if(layout==null||layout.getLineCount()==0)return;
                int last=layout.getLineCount()-1;
                assertEquals("whole setting title",label.getText().length(),layout.getLineEnd(last));
                for(int i=0;i<=last;i++)assertEquals("title not ellipsized",0,layout.getEllipsisCount(i));
                int top=label.getTotalPaddingTop()-label.getScrollY()+layout.getLineTop(0);
                int bottom=label.getTotalPaddingTop()-label.getScrollY()+layout.getLineBottom(last);
                boolean readable=withinViewport;
                if(readLabel&&readable){
                    for(int i=0;i<=last;i++){
                        float left=label.getCompoundPaddingLeft()-label.getScrollX()+layout.getLineLeft(i);
                        float right=label.getCompoundPaddingLeft()-label.getScrollX()+layout.getLineRight(i);
                        int origin=label.getTotalPaddingTop()-label.getScrollY();
                        int lineTop=origin+layout.getLineTop(i),lineBottom=origin+layout.getLineBottom(i)-1;
                        if(!visibleCorner(label,left,lineTop,full,d)||!visibleCorner(label,right-1,lineTop,full,d)
                                ||!visibleCorner(label,left,lineBottom,full,d)||!visibleCorner(label,right-1,lineBottom,full,d)){
                            readable=false;break;
                        }
                    }
                }
                // For a real tap, require the painted rail and thumb, not the possibly
                // much taller clickable switch view or its empty minimum-height padding.
                // D's screenshot showed that a sliver of empty 44dp padding was clickable
                // even while the legacy rail itself was completely off the screen.
                Rect ink=new Rect(),trackBounds=new Rect(),thumbBounds=new Rect();
                if(!readLabel){
                    assertTrue("real SwitchCompat",toggle instanceof androidx.appcompat.widget.SwitchCompat);
                    androidx.appcompat.widget.SwitchCompat sw=(androidx.appcompat.widget.SwitchCompat)toggle;
                    android.graphics.drawable.Drawable track=sw.getTrackDrawable(),thumb=sw.getThumbDrawable();
                    if(track==null||thumb==null||track.getBounds().isEmpty()||thumb.getBounds().isEmpty()){
                        evidence.set("waiting for actual painted switch bounds");return;
                    }
                    // Bounds in the SwitchCompat local drawing coordinate system.
                    ink.set(track.getBounds());ink.union(thumb.getBounds());
                    ink.offset(-toggle.getScrollX(),-toggle.getScrollY());
                    trackBounds.set(track.getBounds());trackBounds.offset(-toggle.getScrollX(),-toggle.getScrollY());
                    thumbBounds.set(thumb.getBounds());thumbBounds.offset(-toggle.getScrollX(),-toggle.getScrollY());
                }
                boolean inside;
                Rect tap=full;
                if(readLabel){
                    inside=withinViewport&&full.width()>=12&&full.height()>=12
                            &&safe(a,d,full.centerX(),full.centerY())&&readable;
                } else {
                    inside=withinViewport
                            &&visibleCorner(toggle,ink.left,ink.top,full,d)
                            &&visibleCorner(toggle,ink.right-1,ink.top,full,d)
                            &&visibleCorner(toggle,ink.left,ink.bottom-1,full,d)
                            &&visibleCorner(toggle,ink.right-1,ink.bottom-1,full,d);
                    TrackHit hit=trackHit(a,h,toggle,full,ink,thumbBounds,trackBounds);
                    inside=inside&&full.contains(hit.x,hit.y)&&safe(a,d,hit.x,hit.y);
                    if(inside)measured.set(hit);
                    tap=new Rect(hit.x,hit.y,hit.x+1,hit.y+1);
                }
                if(inside){point.set(tap);return;}
                float x=readLabel?target.getWidth()/2f:ink.exactCenterX();
                float y0=screenPoint(target,x,readLabel?top:ink.top)[1];
                float y1=screenPoint(target,x,readLabel?bottom:ink.bottom)[1];
                int half=Math.min(Math.round(Math.abs(y1-y0)/2),viewport.height()/2);
                int dest=Math.max(viewport.top+half,Math.min(viewport.bottom-half,d.getDisplayHeight()/2));
                int dy=Math.round((y0+y1)/2)-dest;
                if(dy==0)dy=y0<viewport.top?-8:8;
                distance.set(dy);scroll.set(viewport);
                evidence.set("viewport="+viewport+" clipped="+full+" physicalY="+y0+".."+y1
                        +" lines="+(last+1)+" textW="+layout.getWidth()+" targetH="+target.getHeight()
                        +" paintedSwitchLocal="+ink+" delta="+dy);
            });
            if(point.get()!=null){
                if(readLabel)return point.get();
                TrackHit hit=measured.get();
                if(hit!=null&&hit.stable(previous)){
                    confirmed.set(hit);
                    witness("REPLY_TRACK_WITNESS index="+index+" checked="+state+" fullyVisible=true stable=true "+hit.geometry());
                    return point.get();
                }
                previous=hit;
            } else {
                previous=null;
                Rect r=scroll.get();
                if(r!=null&&drags<18&&distance.get()!=0){
                    int x=r.centerX(),sign=Integer.signum(distance.get());
                    int max=Math.max(0,Math.min(r.height()/2,2*Math.min(r.centerY()-r.top,r.bottom-1-r.centerY())));
                    // RecyclerView consumes the first scaled touch slop before moving content.
                    // Compensate measured travel, with safe physical endpoints and no extra retries.
                    int amount=Math.min(max,Math.max(slop.get()+8,Math.abs(distance.get())+slop.get()+4));
                    int y0,y1;
                    do {
                        y0=r.centerY()+sign*amount/2;y1=y0-sign*amount;
                        if(safe(instrumentation().getTargetContext(),d,x,y0)&&safe(instrumentation().getTargetContext(),d,x,y1))break;
                        amount--;
                    }while(amount>slop.get()+2);
                    if(amount>slop.get()+2){
                        android.graphics.Point start=new android.graphics.Point(x,y0),stop=new android.graphics.Point(x,y1);
                        witness("REPLY_DRAG index="+index+" label="+readLabel+" slop="+slop.get()
                                +" amount="+amount+" before="+evidence.get());
                        // Repeated stop point removes release velocity; do not fling past a tall row.
                        assertTrue("real settings scroll",d.swipe(new android.graphics.Point[]{start,stop,stop},24));
                        drags++;
                    }
                }
            }
            SystemClock.sleep(80);
        }while(SystemClock.uptimeMillis()<end);
        String kind=readLabel?"label":"control";
        if(instrumentation().getTargetContext().getPackageName().equals(d.getCurrentPackageName()))
            screenshot(d,"reply-settings-unreachable-"+index+"-"+kind);
        throw new AssertionError("setting switch not physically reachable: "+title+" checked="+state+" part="+kind
                +" drags="+drags+" "+evidence.get());
    }

    private static String row(int id,boolean longRow){
        String text="fixture "+id;
        if(longRow) for(int i=1;i<=28;i++)text+="\\nfixture line "+i;
        return "{\"rpid\":"+id+",\"content\":{\"message\":\""+text+"\"}}";
    }
    private static String cursor(String next,String total,String rows,String top){
        return "{\"code\":0,\"data\":{\"cursor\":{\"is_begin\":true,\"is_end\":"+next.isEmpty()
                +",\"pagination_reply\":{\"next_offset\":\""+next+"\"}"+total
                +"},\"replies\":["+rows+"],\"top_replies\":["+top+"]}}";
    }
    private static String legacy(int pn,String total,String rows,String pin) {
        return "{\"code\":0,\"data\":{\"page\":{\"num\":"+pn+",\"size\":20"+total
                +"},\"replies\":["+rows+"]"+pin+"}}";
    }
    private static Response response(Request r,int status,String body){
        return new Response.Builder().request(r).protocol(Protocol.HTTP_1_1).code(status)
                .message("offline").body(ResponseBody.create(MediaType.parse("application/json"),body)).build();
    }
    static void paging() throws Exception {
        Instrumentation inst=instrumentation();Context ctx=inst.getTargetContext();UiDevice d=UiDevice.getInstance(inst);
        SharedPreferences p=guest();Object h=p.getAll().get(HINT), l=p.getAll().get(LEGACY),detail=p.getAll().get(SharedPreferencesUtil.API_ERROR_DETAIL);
        assertTrue(p.edit().remove(HINT).remove(LEGACY).putBoolean(SharedPreferencesUtil.API_ERROR_DETAIL,false).commit());
        Field field=NetWorkUtil.class.getDeclaredField("INSTANCE");field.setAccessible(true);
        @SuppressWarnings("unchecked") AtomicReference<OkHttpClient> clients=(AtomicReference<OkHttpClient>)field.get(null);
        List<String> requests=Collections.synchronizedList(new ArrayList<>());
        AtomicInteger writes=new AtomicInteger();AtomicBoolean refuseFirst=new AtomicBoolean();
        CountDownLatch entered=new CountDownLatch(1),release=new CountDownLatch(1);
        OkHttpClient fixture=new OkHttpClient.Builder().addInterceptor(chain->{
            Request r=chain.request();String path=r.url().encodedPath();
            if(!"GET".equals(r.method())){writes.incrementAndGet();return response(r,403,"{\"code\":-403}");}
            if(!"api.bilibili.com".equals(r.url().host()))return response(r,404,"{\"code\":-404}");
            if("/x/web-interface/nav".equals(path)){
                String image="https://fixture.invalid/00000000000000000000000000000000.png";
                return response(r,200,"{\"code\":0,\"data\":{\"wbi_img\":{\"img_url\":\""+image+"\",\"sub_url\":\""+image+"\"}}}");
            }
            if(!path.startsWith("/x/v2/reply"))return response(r,404,"{\"code\":-404}");
            String oid=r.url().queryParameter("oid");
            if("/x/v2/reply/count".equals(path)){
                requests.add("c:"+oid);
                if(Long.toString(UNKNOWN).equals(oid))return response(r,200,"{\"code\":0,\"data\":{}}");
                if(Long.toString(ZERO).equals(oid))return response(r,200,"{\"code\":0,\"data\":{\"count\":0}}");
                return response(r,200,"{\"code\":0,\"data\":{\"count\":1}}");
            }
            if(NUMBERED.equals(path)){
                String pn=r.url().queryParameter("pn"),sort=r.url().queryParameter("sort");
                assertEquals("1",r.url().queryParameter("type"));assertEquals("20",r.url().queryParameter("ps"));
                assertNull(r.url().queryParameter("seek_rpid"));assertNull(r.url().queryParameter("pagination_str"));
                requests.add("p:"+oid+":"+pn+":"+sort);
                if(Long.toString(RACE).equals(oid)){
                    entered.countDown();
                    try{if(!release.await(9,TimeUnit.SECONDS))throw new java.io.IOException("fixture wait expired");}
                    catch(InterruptedException e){throw new java.io.IOException(e);}
                    return response(r,200,legacy(1,",\"count\":1,\"acount\":1",row(98,false),""));
                }
                if(Long.toString(DENIED).equals(oid)||(Long.toString(OID).equals(oid)&&refuseFirst.get()))
                    return response(r,412,"<!DOCTYPE html><html>fixture denied</html>");
                if(Long.toString(NEXT_DENIED).equals(oid)&&"2".equals(pn))
                    return response(r,200,"{\"code\":12002}");
                if("1".equals(pn)&&"0".equals(sort))
                    return response(r,200,legacy(1,",\"count\":1,\"acount\":101",row(51,false),""));
                if("1".equals(pn))
                    return response(r,200,legacy(1,",\"count\":21,\"acount\":104",row(11,true),
                            ",\"upper\":{\"top\":"+row(11,true)+"}"));
                if("2".equals(pn))return response(r,200,legacy(2,",\"count\":21,\"acount\":104",row(11,true)+","+row(21,false),""));
                return response(r,403,"{\"code\":-403}");
            }
            assertEquals("only modern signed ordinary/seek fixture",SIGNED,path);
            String off;
            try{off=new JSONObject(r.url().queryParameter("pagination_str")).getString("offset");}
            catch(Exception e){throw new AssertionError(e);}
            assertNotNull(r.url().queryParameter("w_rid"));
            String commentType=r.url().queryParameter("type");
            String seek=r.url().queryParameter("seek_rpid");
            if(Long.toString(TYPE_CHANGE).equals(oid)){
                String mode=r.url().queryParameter("mode");
                requests.add("wtype:"+commentType+":"+mode);
                if("1".equals(commentType))return response(r,200,cursor("",",\"all_count\":104","",""));
                assertEquals("17",commentType);
                return response(r,200,cursor("",",\"all_count\":17",row(81,false),""));
            }
            assertEquals("1",commentType);
            requests.add("w:"+oid+":"+off+":"+seek);
            if(Long.toString(UNKNOWN).equals(oid)||Long.toString(KNOWN).equals(oid))return response(r,200,cursor("","",row(31,false),""));
            if(Long.toString(ZERO).equals(oid))return response(r,200,cursor("",",\"all_count\":0","",""));
            if(Long.toString(SEEK).equals(oid))return response(r,200,cursor("",",\"all_count\":2",row(91,false),seek==null?row(90,false):""));
            if(Long.toString(RACE).equals(oid))return response(r,200,cursor("",",\"all_count\":1",row(97,false),""));
            if("p:server".equals(off))return response(r,200,cursor("",",\"all_count\":104",row(21,false),""));
            return response(r,200,cursor("p:server",",\"all_count\":104",row(11,true),""));
        }).build();
        OkHttpClient previous=clients.getAndSet(fixture);
        try(ActivityScenario<SettingRepliesActivity> scene=ActivityScenario.launch(new Intent(ctx,SettingRepliesActivity.class))){
            int hostId=View.generateViewId();
            scene.onActivity(a->{FrameLayout host=new FrameLayout(a);host.setId(hostId);a.setContentView(host);});
            ReplyFragment f=mount(scene,hostId,UNKNOWN,-1);
            awaitHeader(scene,f,"平台未提供总数",false);screenshot(d,"reply-plain-unknown");
            assertRequests(requests,"c:"+UNKNOWN,"w:"+UNKNOWN+"::null");
            requests.clear();
            f=mount(scene,hostId,ZERO,-1);
            awaitHeader(scene,f,"共0条评论",false);screenshot(d,"reply-plain-zero");
            assertRequests(requests,"c:"+ZERO,"w:"+ZERO+"::null");
            requests.clear();
            f=mount(scene,hostId,KNOWN,-1);
            awaitHeader(scene,f,"共104条评论",false);screenshot(d,"reply-plain-known");
            assertRequests(requests,"w:"+KNOWN+"::null");
            requests.clear();
            f=mount(scene,hostId,OID,-1);
            awaitHeader(scene,f,"共104条评论",false);
            assertTrue(p.edit().putBoolean(LEGACY,true).commit()); // same setting change, held view generation
            reachRow(scene,d,f,"fixture 21");
            assertRequests(requests,"w:"+OID+"::null","w:"+OID+":p:server:null");
            screenshot(d,"reply-wbi-continued");
            requests.clear();
            ReplyFragment active=f;scene.onActivity(a->assertTrue(active.triggerRefresh()));
            waitCount(requests,1);awaitIdle(scene,f);awaitHeader(scene,f,"共104条评论",false);screenshot(d,"reply-legacy-first");
            assertRequests(requests,"p:"+OID+":1:1");
            assertTrue(p.edit().putBoolean(LEGACY,false).commit()); // committed numbered cursor must remain numbered
            reachRow(scene,d,f,"fixture 21");
            assertRequests(requests,"p:"+OID+":1:1","p:"+OID+":2:1");
            screenshot(d,"reply-legacy-second");
            // Enabling legacy for a fresh generation then receiving a denial must preserve
            // previously visible rows but freeze continuation (not restart page 1).
            requests.clear();assertTrue(p.edit().putBoolean(LEGACY,true).commit());
            refuseFirst.set(true);scene.onActivity(a->assertTrue(active.triggerRefresh()));
            waitCount(requests,1);awaitIdle(scene,f);swipe(scene,d,f,true);SystemClock.sleep(250);
            assertRequests(requests,"p:"+OID+":1:1");refuseFirst.set(false);
            f=mount(scene,hostId,NEXT_DENIED,-1);
            awaitHeader(scene,f,"共104条评论",false);requests.clear();
            for(int n=0;n<10&&requests.isEmpty();n++)swipe(scene,d,f,true);
            waitCount(requests,1);awaitIdle(scene,f);swipe(scene,d,f,true);SystemClock.sleep(250);
            assertRequests(requests,"p:"+NEXT_DENIED+":2:1");
            requests.clear();
            f=mount(scene,hostId,DENIED,-1);
            awaitError(scene,f,"评论加载失败（412）\n可关闭旧版分页开关后重新刷新。\n点击重试");
            assertRequests(requests,"p:"+DENIED+":1:1");screenshot(d,"reply-legacy-denied");
            requests.clear();
            f=mount(scene,hostId,OID,-1);
            awaitHeader(scene,f,"共104条评论",false);
            clickSort(scene,d,f);
            awaitHeader(scene,f,"共101条评论",false);
            assertRequests(requests,"p:"+OID+":1:1","p:"+OID+":1:0");
            screenshot(d,"reply-legacy-time-sort");
            requests.clear();
            f=mount(scene,hostId,SEEK,91);
            awaitHeader(scene,f,"共2条评论",false);
            assertRequests(requests,"w:"+SEEK+"::91","w:"+SEEK+"::null");screenshot(d,"reply-legacy-seek-wbi");
            // An in-flight old request cannot publish after switching route AND account
            // generation, even when the guest identity itself returns to the same value.
            requests.clear();
            f=mount(scene,hostId,RACE,-1);assertTrue(entered.await(4,TimeUnit.SECONDS));
            NetWorkUtil.bumpAccountGeneration();NetWorkUtil.bumpAccountGeneration();
            assertTrue(p.edit().putBoolean(LEGACY,false).commit());
            ReplyFragment pending=f;scene.onActivity(a->pending.refresh(RACE));
            awaitHeader(scene,f,"共1条评论",false);reachRow(scene,d,f,"fixture 97");
            release.countDown();SystemClock.sleep(350);
            assertFalse("stale result not visible",rowVisible(scene,f,"fixture 98"));
            assertRequests(requests,"p:"+RACE+":1:1","c:"+RACE,"w:"+RACE+"::null");
            screenshot(d,"reply-route-generation");
            // Same oid, new route and fallback type: actual writer must carry the accepted
            // dynamic comment type, never the preceding legacy video adapter's final type.
            requests.clear();
            assertTrue(p.edit().putBoolean(LEGACY,true).commit());
            f=mount(scene,hostId,TYPE_CHANGE,-1);
            awaitHeader(scene,f,"共104条评论",false);
            assertTrue(p.edit().putBoolean(LEGACY,false).commit());
            ReplyFragment switchingType=f;
            scene.onActivity(a->assertTrue(switchingType.triggerRefresh()));
            awaitHeader(scene,f,"共17条评论",false);
            assertRequests(requests,"p:"+TYPE_CHANGE+":1:1","wtype:1:3","wtype:1:2","wtype:17:3");
            tapWriter(scene,d,f,TYPE_CHANGE,17);
            assertEquals(0,writes.get());
            screenshot(d,"reply-route-type-writer");
            witness("REPLY_PAGING_MODE_WITNESS wbiOpaque=true legacyShortTwoPages=true switchNextGeneration=true firstDenialNoMix=true nextDenialStopped=true seekWbi=true accountGenerationRetired=true writes=0");
        }finally{
            release.countDown();clients.set(previous);
            restore(p,HINT,h);restore(p,LEGACY,l);restore(p,SharedPreferencesUtil.API_ERROR_DETAIL,detail);
        }
    }

    private static void tapWriter(ActivityScenario<SettingRepliesActivity> scene,UiDevice device,ReplyFragment f,
                                  long oid,int type) throws Exception {
        Instrumentation inst=instrumentation();
        BlockingQueue<Intent> observed=new LinkedBlockingQueue<>();
        IntentCallback callback=intent->{
            if(intent.getComponent()!=null&&WriteReplyActivity.class.getName().equals(intent.getComponent().getClassName()))
                observed.add(new Intent(intent));
        };
        Instrumentation.ActivityMonitor blocker=inst.addMonitor(WriteReplyActivity.class.getName(),
                new Instrumentation.ActivityResult(0,null),true);
        try {
            inst.runOnMainSync(()->IntentMonitorRegistry.getInstance().addIntentCallback(callback));
            AtomicReference<Rect> box=new AtomicReference<>();
            scene.onActivity(a->{
                RecyclerView.ViewHolder holder=f.recyclerView.findViewHolderForAdapterPosition(0);
                if(holder==null||!a.hasWindowFocus())return;
                Rect bounds=visible(holder.itemView.findViewById(R.id.write_reply));
                if(!bounds.isEmpty()&&safe(a,device,bounds.centerX(),bounds.centerY()))box.set(bounds);
            });
            Rect r=box.get();assertNotNull("actual accessible writer",r);
            assertTrue(device.click(r.centerX(),r.centerY()));
            Intent next=observed.poll(5,TimeUnit.SECONDS);assertNotNull("real blocked writer intent",next);
            assertEquals(oid,next.getLongExtra("oid",-1));assertEquals(type,next.getIntExtra("replyType",-1));
            assertEquals(0L,next.getLongExtra("rpid",-1));assertEquals(0L,next.getLongExtra("parent",-1));
            inst.waitForIdleSync();assertEquals(1,blocker.getHits());
            witness("REPLY_ROUTE_WRITER type="+type+" oid="+oid+" actualTouch=true blocked=true");
        }finally{
            inst.runOnMainSync(()->IntentMonitorRegistry.getInstance().removeIntentCallback(callback));
            inst.removeMonitor(blocker);
        }
    }

    private static ReplyFragment mount(ActivityScenario<SettingRepliesActivity> scene,int hostId,long oid,long seek){
        AtomicReference<ReplyFragment> f=new AtomicReference<>();
        scene.onActivity(a->{ReplyFragment v=ReplyFragment.newInstance(oid,1,oid==UNKNOWN||oid==ZERO?0:104,seek,-1);f.set(v);
            a.getSupportFragmentManager().beginTransaction().replace(hostId,v).commitNow();});
        return f.get();
    }
    private static void awaitHeader(ActivityScenario<SettingRepliesActivity> s,ReplyFragment f,String text,boolean clickable){
        long end=SystemClock.uptimeMillis()+10000;
        do{
            AtomicBoolean ok=new AtomicBoolean();
            s.onActivity(a->{
                RecyclerView rv=f.recyclerView;if(!a.hasWindowFocus()||rv==null||rv.isComputingLayout())return;
                RecyclerView.ViewHolder holder=rv.findViewHolderForAdapterPosition(0);if(holder==null)return;
                TextView label=holder.itemView.findViewById(R.id.count_label);
                if(label==null||!text.contentEquals(label.getText())||visible(label).isEmpty())return;
                assertEquals(clickable,label.isClickable());AccessibilityNodeInfo node=label.createAccessibilityNodeInfo();
                try{assertEquals(text,node.getText().toString());}finally{node.recycle();}ok.set(true);
            });
            if(ok.get())return;SystemClock.sleep(80);
        }while(SystemClock.uptimeMillis()<end);
        fail("actual header not visible: "+text);
    }
    private static void awaitError(ActivityScenario<SettingRepliesActivity> s,ReplyFragment f,String text) {
        long end=SystemClock.uptimeMillis()+10000;
        do{
            AtomicBoolean ok=new AtomicBoolean();
            s.onActivity(a->{TextView v=f.emptyView;if(a.hasWindowFocus()&&v!=null&&v.isShown()
                    &&text.contentEquals(v.getText())&&!visible(v).isEmpty())ok.set(true);});
            if(ok.get())return;SystemClock.sleep(80);
        }while(SystemClock.uptimeMillis()<end);
        fail("real legacy denial not visible");
    }
    private static void clickSort(ActivityScenario<SettingRepliesActivity> s,UiDevice d,ReplyFragment f) {
        AtomicReference<Rect> target=new AtomicReference<>();
        s.onActivity(a->{
            RecyclerView.ViewHolder h=f.recyclerView.findViewHolderForAdapterPosition(0);
            if(h==null || !a.hasWindowFocus())return;
            Rect r=visible(h.itemView.findViewById(R.id.sort));
            if(!r.isEmpty()&&safe(a,d,r.centerX(),r.centerY()))target.set(r);
        });
        Rect r=target.get();
        assertNotNull("actual visible comment sort",r);
        assertTrue(d.click(r.centerX(),r.centerY()));
    }
    private static void awaitIdle(ActivityScenario<SettingRepliesActivity> s,ReplyFragment f) {
        long end=SystemClock.uptimeMillis()+6000;
        do{
            AtomicBoolean idle=new AtomicBoolean();
            s.onActivity(a->{androidx.swiperefreshlayout.widget.SwipeRefreshLayout r=f.requireView().findViewById(R.id.swipeRefreshLayout);
                idle.set(r!=null&&!r.isRefreshing());});
            if(idle.get())return;SystemClock.sleep(100);
        }while(SystemClock.uptimeMillis()<end);
        fail("comment list did not finish");
    }
    private static boolean rowVisible(ActivityScenario<SettingRepliesActivity> s,ReplyFragment f,String text) {
        AtomicBoolean found=new AtomicBoolean();
        s.onActivity(a->{RecyclerView rv=f.recyclerView;if(rv==null||!a.hasWindowFocus())return;
            for(int i=0;i<rv.getChildCount();i++){
                TextView v=rv.getChildAt(i).findViewById(R.id.replyText);
                if(v!=null&&text.contentEquals(v.getText())&&visible(v).height()>=v.getLineHeight())found.set(true);
            }});
        return found.get();
    }
    private static void reachRow(ActivityScenario<SettingRepliesActivity> s,UiDevice d,ReplyFragment f,String text) {
        for(int n=0;n<18;n++){
            if(rowVisible(s,f,text))return;swipe(s,d,f,true);SystemClock.sleep(120);
        }
        fail("actual row not reachable by touch: "+text);
    }
    private static void swipe(ActivityScenario<SettingRepliesActivity>s,UiDevice d,ReplyFragment f,boolean up) {
        AtomicReference<Rect> bounds=new AtomicReference<>();
        s.onActivity(a->{if(a.hasWindowFocus())bounds.set(visible(f.recyclerView));});
        Rect r=bounds.get();assertNotNull("focused actual comment list",r);assertFalse(r.isEmpty());
        int y0=r.bottom-r.height()/4,y1=r.top+r.height()/4;
        assertTrue(d.swipe(r.centerX(),up?y0:y1,r.centerX(),up?y1:y0,26));
    }
    private static void waitCount(List<String> requests,int n) {
        long end=SystemClock.uptimeMillis()+6500;while(requests.size()<n&&SystemClock.uptimeMillis()<end)SystemClock.sleep(50);
        assertEquals(n,requests.size());
    }
    private static void assertRequests(List<String> actual,String... expected) {
        synchronized(actual){assertEquals(Arrays.asList(expected),new ArrayList<>(actual));}
        witness("REPLY_ROUTE_REQUESTS "+Arrays.asList(expected));
    }
}
