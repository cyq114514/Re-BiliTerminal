package com.RobinNotBad.BiliClient.activity.announcement;

import android.app.Dialog;
import android.app.Instrumentation;
import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;
import android.graphics.Bitmap;
import android.graphics.Rect;
import android.os.Build;
import android.os.SystemClock;
import android.view.MotionEvent;
import android.view.View;
import android.view.ViewGroup;
import android.widget.ScrollView;
import android.widget.TextView;
import androidx.test.ext.junit.runners.AndroidJUnit4;
import androidx.test.platform.app.InstrumentationRegistry;
import com.RobinNotBad.BiliClient.BiliTerminal;
import com.RobinNotBad.BiliClient.hiwear.HiwearStageThreeFixture;
import com.RobinNotBad.BiliClient.BuildConfig;
import com.RobinNotBad.BiliClient.R;
import com.RobinNotBad.BiliClient.api.HiwearAnnouncementApi;
import java.io.File;
import java.io.FileOutputStream;
import java.lang.reflect.Field;
import java.util.Map;
import java.util.concurrent.atomic.AtomicInteger;
import okhttp3.*;
import org.json.JSONObject;
import org.junit.Test;
import org.junit.runner.RunWith;
import static org.junit.Assert.*;

/** Run only on a disposable, isolated 240x240 AVD. Capture actual focused windows, never View.draw. */
@RunWith(AndroidJUnit4.class)
public class HiwearCompleteDeviceTest {
    private final Instrumentation runner = InstrumentationRegistry.getInstrumentation();
    private final Context context = runner.getTargetContext();
    private final AtomicInteger requests = new AtomicInteger();
    private volatile boolean failure;
    private volatile boolean automatic;
    private volatile java.util.concurrent.CountDownLatch hold;
    private HiwearAnnouncementActivity page;
    private String tag;

    @Test public void watchMatrix() throws Exception {
        assertTrue(BuildConfig.DEBUG && context.getPackageName().endsWith(".test"));
        assertTrue("goldfish".equals(Build.HARDWARE) || "ranchu".equals(Build.HARDWARE));
        SharedPreferences defaults = context.getSharedPreferences("default",0);
        SharedPreferences local = HiwearChecks.local(context);
        assertEquals(0L, defaults.getLong("mid",0L));
        Map<String,?> original=defaults.getAll(), before=local.getAll();
        boolean force=BiliTerminal.DPI_FORCE_CHANGE;
        Field client=HiwearAnnouncementApi.class.getDeclaredField("client");
        client.setAccessible(true);
        Object prior=client.get(null);
        String body="【公告】窗口验收\n第一行\n第二行\n第三行\n第四行\n第五行\n第六行\n第七行\n"+HiwearStageThreeFixture.LINK+"\n公告编号：CHECK3";
        String json="{\"result\":true,\"totalPostNum\":1,\"posts\":[{\"id\":4,\"position\":1,"
                +"\"authorName\":\"Qcumber100\",\"content\":"+JSONObject.quote(body)+"}]}";
        OkHttpClient fake=new OkHttpClient.Builder().addInterceptor(chain->{
            assertEquals(HiwearAnnouncementApi.ENDPOINT,chain.request().url().toString());
            assertNull(chain.request().header("Cookie"));
            assertNull(chain.request().header("Authorization"));
            requests.incrementAndGet();
            java.util.concurrent.CountDownLatch wait=hold;
            if (wait!=null) try {
                if (!wait.await(5,java.util.concurrent.TimeUnit.SECONDS)) throw new java.io.IOException();
            } catch (InterruptedException error) { throw new java.io.IOException(error); }
            return new Response.Builder().protocol(Protocol.HTTP_1_1).request(chain.request())
                    .code(failure?403:200).message("fixture")
                    .body(ResponseBody.create(MediaType.parse("application/json"),automatic ? json.replace("CHECK3","AUTO3") : json)).build();
        }).build();
        try {
            client.set(null,fake);
            for (String shape:new String[]{"round","square"}) for(float scale:new float[]{1,1.5f,1.8f}) {
                tag=Build.VERSION.SDK_INT+"-"+shape+"-"+Math.round(scale*100);
                local.edit().clear().commit();
                defaults.edit().putFloat("dpi",scale).putBoolean("player_ui_round",true)
                        .putBoolean("ui_rotatory_enable",true).putString("round_ui_mode",shape)
                        .remove("hiwear_announcement_read_key").remove("hiwear_announcement_read_keys").commit();
                runner.runOnMainSync(()->BiliTerminal.DPI_FORCE_CHANGE=true);
                page=(HiwearAnnouncementActivity)runner.startActivitySync(new Intent(context,HiwearAnnouncementActivity.class)
                        .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK));
                try {
                    float density=runner.getContext().getResources().getDisplayMetrics().density;
                    assertEquals(density*scale,page.getResources().getDisplayMetrics().density,density*scale*.025f);
                    assertEquals("round".equals(shape),page.getScreenProfile().roundUi);
                    exercise(local);
                }
                finally { runner.runOnMainSync(page::finish); runner.waitForIdleSync(); }
            }
        } finally {
            client.set(null,prior);
            restore(local,before,"enabled","success","attempt","failures");
            restore(defaults,original,"dpi","player_ui_round","round_ui_mode","ui_rotatory_enable",
                    "hiwear_announcement_read_key","hiwear_announcement_read_keys");
            runner.runOnMainSync(()->BiliTerminal.DPI_FORCE_CHANGE=force);
        }
    }

    private static void restore(SharedPreferences p, Map<String,?> values, String... keys) {
        SharedPreferences.Editor e=p.edit();
        for(String k:keys) {
            Object v=values.get(k);
            if(v instanceof Long)e.putLong(k,(Long)v);
            else if(v instanceof Float)e.putFloat(k,(Float)v);
            else if(v instanceof Integer)e.putInt(k,(Integer)v);
            else if(v instanceof Boolean)e.putBoolean(k,(Boolean)v);
            else e.putString(k,(String)v);
        }
        e.commit();
    }

    private void exercise(SharedPreferences prefs) throws Exception {
        automatic=false;
        HiwearChecks checks=new HiwearChecks();
        View root=page.getWindow().getDecorView();
        await(root::hasWindowFocus);
        int base=requests.get();
        runner.runOnMainSync(()->checks.resume(page));
        runner.waitForIdleSync();
        assertEquals(base,requests.get());
        assertFalse(prefs.getBoolean("enabled",false));
        View toggle=page.findViewById(R.id.hiwear_auto_check);
        tap(toggle);
        assertTrue(prefs.getBoolean("enabled",false));
        failure=true;
        for(int i=1;i<=5;i++) {
            int expected=i;
            prefs.edit().remove("attempt").commit();
            runner.runOnMainSync(()->checks.focus(page,true));
            await(()->prefs.getInt("failures",0)==expected);
            runner.runOnMainSync(()->checks.focus(page,true));
            assertEquals(base+i,requests.get());
        }
        assertFalse(prefs.getBoolean("enabled",true));
        failure=false;
        runner.runOnMainSync(checks::pause);
        tap(page.findViewById(R.id.hiwear_announcement_load));
        await(()->find(root,"未读 · 公告")!=null);
        assertEquals(base+6,requests.get());
        assertFalse(HiwearChecks.read().contains("n:CHECK3"));
        tap(find(root,"未读 · 公告"));
        Field field=HiwearAnnouncementActivity.class.getDeclaredField("dialog");
        field.setAccessible(true);
        await(()->HiwearChecks.read().contains("n:CHECK3"));
        Dialog dialog=(Dialog) field.get(page);
        View window=dialog.getWindow().getDecorView();
        assertTrue(window.hasWindowFocus());
        capture("detail");
        TextView detail=find(window,"公告 · 窗口验收");
        float initial=detail.getTextSize();
        pinch();
        await(()->detail.getTextSize()>initial);
        capture("pinch");
        ScrollView scroll=(ScrollView)detail.getParent().getParent();
        int before=scroll.getScrollY();
        runner.runOnMainSync(()->crown(dialog));
        await(()->scroll.getScrollY()>before);
        capture("crown");
        float size=detail.getTextSize();
        tap(find(window,"放大正文"));
        await(()->detail.getTextSize()>size);
        capture("zoom");
        try(HiwearStageThreeFixture fixture=new HiwearStageThreeFixture(context)) {
            tap(find(window,"查询我的点赞状态"));
            await(()->find(window,"点赞 · 0")!=null);
            assertEquals(0,fixture.writes.get());
            tap(find(window,"点赞 · 0"));
            await(()->find(window,"取消点赞 · 1")!=null);
            assertEquals(1,fixture.writes.get());
            capture("liked");
            tap(find(window,"取消点赞 · 1"));
            await(()->find(window,"点赞 · 0")!=null);
            assertEquals(2,fixture.writes.get());
            fixture.reject=true;
            tap(find(window,"点赞 · 0"));
            await(()->find(window,"未确认点赞状态")!=null);
            assertEquals(3,fixture.writes.get());
            fixture.logout();
            tap(find(window,"查询我的点赞状态"));
            await(()->find(window,"请先登录")!=null);
            assertEquals(3,fixture.writes.get());
            tap(find(window,"匿名保存到设备"));
            await(()->find(window,"已保存到应用专用目录")!=null);
            assertEquals(12,new File(fixture.directory,"test.txt").length());
            capture("saved");
        }
        tap(find(window,"关闭公告"));
        await(()->root.hasWindowFocus() && find(root,"已读 · 公告")!=null);
        assertEquals(base+6,requests.get());
        capture("read");
        automatic=true;
        tap(toggle);
        assertTrue(prefs.getBoolean("enabled",false));
        prefs.edit().remove("attempt").remove("success").commit();
        hold=new java.util.concurrent.CountDownLatch(1);
        runner.runOnMainSync(()->checks.resume(page));
        try {
            await(()->requests.get()==base+7);
            runner.runOnMainSync(checks::pause);
        } finally { hold.countDown(); hold=null; }
        Field inFlight=HiwearAnnouncementApi.class.getDeclaredField("IN_FLIGHT");
        inFlight.setAccessible(true);
        java.util.concurrent.atomic.AtomicBoolean flag=(java.util.concurrent.atomic.AtomicBoolean)inFlight.get(null);
        await(()->!flag.get());
        assertFalse(HiwearChecks.read().contains("n:AUTO3"));
        assertFalse(prefs.contains("success"));
        prefs.edit().remove("attempt").commit();
        runner.runOnMainSync(()->checks.resume(page));
        try {
            await(()->HiwearChecks.read().contains("n:AUTO3"));
            Field popup=HiwearChecks.class.getDeclaredField("dialog");
            popup.setAccessible(true);
            Dialog shown=(Dialog)popup.get(checks);
            assertTrue(shown.isShowing() && shown.getWindow().getDecorView().hasWindowFocus());
            capture("popup");
            tap(find(shown.getWindow().getDecorView(),"关闭公告"));
            await(root::hasWindowFocus);
            runner.runOnMainSync(()->checks.focus(page,true));
            assertEquals(base+8,requests.get());
            tap(toggle);
            assertFalse(prefs.getBoolean("enabled",true));
        } finally { runner.runOnMainSync(checks::pause); }
    }

    private void pinch() {
        long down=SystemClock.uptimeMillis();
        MotionEvent.PointerProperties a=new MotionEvent.PointerProperties(), b=new MotionEvent.PointerProperties();
        a.id=0; b.id=1; a.toolType=b.toolType=MotionEvent.TOOL_TYPE_FINGER;
        MotionEvent.PointerCoords first=new MotionEvent.PointerCoords(), second=new MotionEvent.PointerCoords();
        first.y=second.y=120; first.x=99; second.x=141; first.pressure=second.pressure=1;
        for(int action:new int[]{MotionEvent.ACTION_DOWN, MotionEvent.ACTION_POINTER_DOWN | 256,
                MotionEvent.ACTION_MOVE, MotionEvent.ACTION_POINTER_UP | 256, MotionEvent.ACTION_UP}) {
            if (action==MotionEvent.ACTION_MOVE) { first.x-=10; second.x+=10; }
            int n=action==MotionEvent.ACTION_DOWN || action==MotionEvent.ACTION_UP ? 1 : 2;
            MotionEvent e=MotionEvent.obtain(down,SystemClock.uptimeMillis(),action,n,
                    new MotionEvent.PointerProperties[]{a,b},new MotionEvent.PointerCoords[]{first,second},
                    0,0,1,1,0,0,android.view.InputDevice.SOURCE_TOUCHSCREEN,0);
            try { runner.sendPointerSync(e); } finally { e.recycle(); }
            SystemClock.sleep(60);
        }
    }

    private static void crown(Dialog dialog) {
        MotionEvent.PointerProperties pointer=new MotionEvent.PointerProperties();
        pointer.id=0;
        MotionEvent.PointerCoords coords=new MotionEvent.PointerCoords();
        coords.setAxisValue(MotionEvent.AXIS_SCROLL,-2);
        long now=SystemClock.uptimeMillis();
        MotionEvent e=MotionEvent.obtain(now,now,MotionEvent.ACTION_SCROLL,1,
                new MotionEvent.PointerProperties[]{pointer},new MotionEvent.PointerCoords[]{coords},
                0,0,1,1,0,0,android.view.InputDevice.SOURCE_ROTARY_ENCODER,0);
        try { assertTrue(dialog.dispatchGenericMotionEvent(e)); } finally { e.recycle(); }
    }

    private interface Condition { boolean ok(); }
    private void await(Condition condition) {
        for(int i=0;i<120;i++) {
            boolean[] yes={false};
            runner.runOnMainSync(()->yes[0]=condition.ok());
            if(yes[0])return;
            SystemClock.sleep(50);
        }
        fail("timeout "+tag);
    }

    private static TextView find(View v,String prefix) {
        if(v instanceof TextView && ((TextView)v).getText().toString().startsWith(prefix))return (TextView)v;
        if(v instanceof ViewGroup) {
            ViewGroup group=(ViewGroup)v;
            for(int i=0;i<group.getChildCount();i++) {
                TextView match=find(group.getChildAt(i),prefix);
                if(match!=null)return match;
            }
        }
        return null;
    }

    private void tap(View view) {
        assertNotNull(view);
        Rect hit=new Rect();
        runner.runOnMainSync(()->{
            View parent=view;
            while(!(parent instanceof ScrollView)) parent=(View)parent.getParent();
            int[] at=new int[2], viewport=new int[2];
            view.getLocationOnScreen(at);
            parent.getLocationOnScreen(viewport);
            parent.scrollBy(0,at[1]+view.getHeight()/2-viewport[1]-parent.getHeight()/2);
        });
        runner.waitForIdleSync();
        runner.runOnMainSync(()->{
            assertTrue(view.hasWindowFocus() && view.isEnabled() && view.getGlobalVisibleRect(hit));
            int[] offset=new int[2];
            view.getRootView().getLocationOnScreen(offset);
            hit.offset(offset[0],offset[1]);
        });
        long start=SystemClock.uptimeMillis();
        for(int action:new int[]{MotionEvent.ACTION_DOWN,MotionEvent.ACTION_UP}) {
            MotionEvent e=MotionEvent.obtain(start,SystemClock.uptimeMillis(),action,hit.centerX(),hit.centerY(),0);
            e.setSource(android.view.InputDevice.SOURCE_TOUCHSCREEN);
            runner.sendPointerSync(e);
            e.recycle();
            SystemClock.sleep(80);
        }
        runner.waitForIdleSync();
    }

    private void capture(String stage) throws Exception {
        runner.waitForIdleSync();
        Bitmap image=runner.getUiAutomation().takeScreenshot();
        assertNotNull(image);
        assertEquals(240,image.getWidth());
        assertEquals(240,image.getHeight());
        try(FileOutputStream stream=new FileOutputStream(new File(context.getFilesDir(),"notice-"+tag+"-"+stage+".png"))) {
            assertTrue(image.compress(Bitmap.CompressFormat.PNG,100,stream));
        } finally { image.recycle(); }
    }
}
