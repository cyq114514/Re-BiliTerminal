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
import com.RobinNotBad.BiliClient.R;
import com.RobinNotBad.BiliClient.activity.reply.ReplyFragment;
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
            SEEK=OID+4, RACE=OID+5, NEXT_DENIED=OID+6, KNOWN=OID+7;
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
        assertTrue(p.edit().remove(HINT).remove(LEGACY).putFloat("dpi",1.8f).commit());
        try {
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
        } finally {
            restore(p,HINT,h);restore(p,LEGACY,l);restore(p,"dpi",scale);
        }
    }

    private static void toggleSetting(String key,String title,boolean before,boolean after,
                                      boolean recreate,String shot) throws Exception {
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
            Rect point=awaitToggle(scenario,d,index,title,before);
            if(shot!=null)screenshot(d,shot+"-off");
            assertTrue("physical switch click",d.click(point.centerX(),point.centerY()));
            awaitToggle(scenario,d,index,title,after);
            assertEquals(after,guest().getBoolean(key,!after));
            if(shot!=null)screenshot(d,shot+"-on");
            if(recreate){scenario.recreate();awaitToggle(scenario,d,index,title,after);assertEquals(after,guest().getBoolean(key,!after));}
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
    private static Rect awaitToggle(ActivityScenario<SettingRepliesActivity> scene,UiDevice d,int index,String title,boolean state) {
        long end=SystemClock.uptimeMillis()+10000;int drags=0;
        do {
            AtomicReference<Rect> point=new AtomicReference<>();
            AtomicReference<Rect> scroll=new AtomicReference<>();
            scene.onActivity(a->{
                RecyclerView list=a.recyclerView;
                if(!a.hasWindowFocus()||list.isComputingLayout()||list.hasPendingAdapterUpdates())return;
                RecyclerView.ViewHolder h=list.findViewHolderForAdapterPosition(index);
                if(h==null){scroll.set(visible(list));return;}
                View v=h.itemView.findViewById(R.id.setting_switch);
                if(!(v instanceof CompoundButton)||!v.isEnabled()||!v.isShown())return;
                CompoundButton toggle=(CompoundButton)v;
                if(!title.contentEquals(toggle.getText())||toggle.isChecked()!=state)return;
                Rect r=visible(v);
                if(!r.intersect(0,0,d.getDisplayWidth(),d.getDisplayHeight())||r.width()<12||r.height()<12
                        ||!safe(a,d,r.centerX(),r.centerY())){scroll.set(visible(list));return;}
                // Require actual attached text and complete vertical title, not a detached holder.
                if(toggle.getLayout()==null||r.height()<toggle.getLayout().getHeight()){
                    scroll.set(visible(list));return;
                }
                point.set(r);
            });
            if(point.get()!=null)return point.get();
            Rect list=scroll.get();
            if(list!=null&&!list.isEmpty()&&drags<5){
                d.swipe(list.centerX(),list.bottom-list.height()/5,list.centerX(),list.top+list.height()/5,25);drags++;
            }
            SystemClock.sleep(100);
        }while(SystemClock.uptimeMillis()<end);
        throw new AssertionError("setting switch not physically reachable: "+title+" checked="+state);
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
            assertNotNull(r.url().queryParameter("w_rid"));assertEquals("1",r.url().queryParameter("type"));
            String seek=r.url().queryParameter("seek_rpid");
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
            assertEquals(0,writes.get());screenshot(d,"reply-route-generation");
            witness("REPLY_PAGING_MODE_WITNESS wbiOpaque=true legacyShortTwoPages=true switchNextGeneration=true firstDenialNoMix=true nextDenialStopped=true seekWbi=true accountGenerationRetired=true writes=0");
        }finally{
            release.countDown();clients.set(previous);
            restore(p,HINT,h);restore(p,LEGACY,l);restore(p,SharedPreferencesUtil.API_ERROR_DETAIL,detail);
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
