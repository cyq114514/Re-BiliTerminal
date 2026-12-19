package com.RobinNotBad.BiliClient.ui;

import android.app.Instrumentation;
import android.app.Activity;
import android.view.*;
import android.widget.TextView;
import androidx.test.runner.lifecycle.ActivityLifecycleMonitorRegistry;
import androidx.test.runner.lifecycle.Stage;
import android.content.Context;
import android.content.SharedPreferences;
import android.graphics.*;
import android.os.SystemClock;
import android.view.MotionEvent;
import android.widget.EditText;
import androidx.test.core.app.ActivityScenario;
import androidx.test.ext.junit.runners.AndroidJUnit4;
import androidx.test.platform.app.InstrumentationRegistry;
import androidx.test.uiautomator.*;
import com.RobinNotBad.BiliClient.R;
import com.RobinNotBad.BiliClient.activity.settings.*;
import com.RobinNotBad.BiliClient.ui.theme.ThemeManager;
import com.RobinNotBad.BiliClient.ui.widget.WheelMenuView;
import org.junit.Test;
import org.junit.runner.RunWith;
import static org.junit.Assert.*;

@RunWith(AndroidJUnit4.class)
public class Qookie161Probe {
    final Instrumentation inst = InstrumentationRegistry.getInstrumentation();
    final UiDevice device = UiDevice.getInstance(inst);
    final Context app = inst.getTargetContext();
    final SharedPreferences prefs = app.getSharedPreferences("default", 0);
    void find(View v, String title, Rect out, StringBuilder seen) {
        if (v instanceof TextView && v.isShown()) {
            String label=((TextView)v).getText().toString();
            Rect bounds=new Rect();
            if (v.getGlobalVisibleRect(bounds)) {
                seen.append(label).append(" ");
                if (label.equals(title) && v.getId()!=R.id.searchInput && bounds.height()>5) out.set(bounds);
            }
        }
        if (v instanceof ViewGroup) {
            ViewGroup g=(ViewGroup)v;
            for(int n=0;n<g.getChildCount();n++) find(g.getChildAt(n),title,out,seen);
        }
    }
    Rect locate(String title, boolean scroll) {
        int x=device.getDisplayWidth()/2,h=device.getDisplayHeight();
        for(int i=0;i<14;i++){
            SystemClock.sleep(420);
            StringBuilder seen=new StringBuilder();
            Rect bounds=new Rect();
            inst.runOnMainSync(()->{
                for(Activity a:ActivityLifecycleMonitorRegistry.getInstance().getActivitiesInStage(Stage.RESUMED)){
                    seen.append(a.getClass().getSimpleName()).append(" focus=").append(a.hasWindowFocus());
                    if(a.hasWindowFocus()) find(a.getWindow().getDecorView(),title,bounds,seen);
                }
            });
            android.util.Log.i("Probe161",seen.toString());
            if(!bounds.isEmpty())return bounds;
            if(scroll && i>=2 && i%2==0) device.swipe(x,h*4/5,x,h/3,55);
        }
        throw new AssertionError(title);
    }
    void visible(String title) { locate(title,false); }
    void clickRow(String title) {
        Rect r=locate(title,true);
        assertTrue(device.click(r.centerX(),r.centerY()));
        device.waitForIdle();
    }
    @org.junit.Before public void seed() {
        prefs.edit().putBoolean("setup", true).putBoolean("disclaimer_shown", true)
            .putBoolean("night_reminder_enable", false).putInt("qookie_quick_offset_x", -17)
            .putInt("qookie_quick_sensitivity", 89).commit();
        prefs.edit().putBoolean("crash_report_asked",true).putBoolean("crash_report_notice_121",true)
             .putBoolean("usage_stats_enable",false).commit();
        device.waitForIdle();
    }
    @Test public void route() {
        try (ActivityScenario<SettingMainActivity> home=ActivityScenario.launch(SettingMainActivity.class)) {
            clickRow("qookie 主题设置");
            clickRow("快捷面板设置");
            visible("启用快捷面板");
            visible("89");
            android.util.Log.i("Probe161","PASS settings entry and saved sensitivity");
            device.pressBack(); device.waitForIdle();
            device.pressBack(); device.waitForIdle();
        }
    }
    @Test public void searchRoute() {
        try (ActivityScenario<SettingSearchActivity> search=ActivityScenario.launch(SettingSearchActivity.class)) {
            search.onActivity(a -> ((EditText)a.findViewById(R.id.searchInput)).setText("水平位置偏移"));
            visible("qookie 右缘快捷面板");
            clickRow("水平位置偏移");
            visible("右缘快捷面板");
            visible("-17");
            assertEquals(-17,prefs.getInt("qookie_quick_offset_x",0));
            android.util.Log.i("Probe161","PASS search deep link and saved offset");
            device.pressBack();
        }
    }
    @Test public void closeFeedback() {
        try (ActivityScenario<SettingQookieThemeActivity> s=ActivityScenario.launch(SettingQookieThemeActivity.class)) {
            s.onActivity(a -> {
                WheelMenuView wheel = new WheelMenuView(a);
                wheel.layout(0,0,440,440);
                Bitmap bitmap=Bitmap.createBitmap(440,440,Bitmap.Config.ARGB_8888);
                Canvas canvas=new Canvas(bitmap);
                wheel.draw(canvas);
                int original=bitmap.getPixel(220,220), base=bitmap.getPixel(220,260);
                assertEquals(Color.WHITE,original);
                long now=SystemClock.uptimeMillis();
                for (int action:new int[]{MotionEvent.ACTION_DOWN,MotionEvent.ACTION_CANCEL}) {
                    MotionEvent ev=MotionEvent.obtain(now,now,action,220,220,0);
                    wheel.dispatchTouchEvent(ev);
                    ev.recycle();
                    bitmap.eraseColor(Color.TRANSPARENT);
                    wheel.draw(canvas);
                    assertEquals(action==MotionEvent.ACTION_DOWN?ThemeManager.getPrimary():original,bitmap.getPixel(220,220));
                    assertEquals(base,bitmap.getPixel(220,260));
                }
                android.util.Log.i("Probe161","PASS white to theme to white, background unchanged");
            });
        }
    }
}
