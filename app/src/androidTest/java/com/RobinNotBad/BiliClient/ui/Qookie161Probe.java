package com.RobinNotBad.BiliClient.ui;

import android.app.Instrumentation;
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
    UiObject2 visible(String title) {
        UiObject2 item = device.wait(Until.findObject(By.text(title)), 6000);
        assertNotNull(title, item);
        assertFalse(item.getVisibleBounds().isEmpty());
        return item;
    }
    void clickRow(String title) {
        int x = device.getDisplayWidth()/2, h = device.getDisplayHeight();
        for (int i=0; i<10; i++) {
            UiObject2 row = device.wait(Until.findObject(By.text(title)), 1000);
            if (row != null && row.getVisibleBounds().height()>5) { row.click(); device.waitForIdle(); return; }
            device.swipe(x,h*4/5,x,h/3,35);
        }
        fail(title);
    }
    @Test public void routeAndSearch() {
        prefs.edit().putBoolean("setup", true).putBoolean("disclaimer_shown", true)
            .putBoolean("night_reminder_enable", false).putInt("qookie_quick_offset_x", -17)
            .putInt("qookie_quick_sensitivity", 89).commit();
        try (ActivityScenario<SettingMainActivity> home=ActivityScenario.launch(SettingMainActivity.class)) {
            clickRow("qookie 主题设置");
            clickRow("快捷面板设置");
            visible("启用快捷面板");
            visible("89");
            android.util.Log.i("Probe161","PASS settings entry and saved sensitivity");
            device.pressBack(); device.waitForIdle();
            device.pressBack(); device.waitForIdle();
        }
        try (ActivityScenario<SettingSearchActivity> search=ActivityScenario.launch(SettingSearchActivity.class)) {
            search.onActivity(a -> ((EditText)a.findViewById(R.id.searchInput)).setText("水平位置偏移"));
            visible("qookie 右缘快捷面板");
            UiObject2 result = device.wait(Until.findObject(By.res(app.getPackageName(),"resultTitle").text("水平位置偏移")),5000);
            assertNotNull(result);
            result.click();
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
