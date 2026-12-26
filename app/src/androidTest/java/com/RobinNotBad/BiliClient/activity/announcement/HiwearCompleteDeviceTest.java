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
        String body="【公告】窗口验收\n第一行\n第二行\n第三行\n第四行\n第五行\n第六行\n第七行\n公告编号：CHECK3";
        String json="{\"result\":true,\"totalPostNum\":1,\"posts\":[{\"id\":4,\"position\":1,"
                +"\"authorName\":\"Qcumber100\",\"content\":"+JSONObject.quote(body)+"}]}";
        OkHttpClient fake=new OkHttpClient.Builder().addInterceptor(chain->{
            assertEquals(HiwearAnnouncementApi.ENDPOINT,chain.request().url().toString());
            assertNull(chain.request().header("Cookie"));
            assertNull(chain.request().header("Authorization"));
            requests.incrementAndGet();
            return new Response.Builder().protocol(Protocol.HTTP_1_1).request(chain.request())
                    .code(failure?403:200).message("fixture")
                    .body(ResponseBody.create(MediaType.parse("application/json"),json)).build();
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
                try { exercise(local); }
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
        float size=detail.getTextSize();
        tap(find(window,"放大正文"));
        await(()->detail.getTextSize()>size);
        capture("zoom");
        tap(find(window,"关闭公告"));
        await(()->root.hasWindowFocus() && find(root,"已读 · 公告")!=null);
        assertEquals(base+6,requests.get());
        capture("read");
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
