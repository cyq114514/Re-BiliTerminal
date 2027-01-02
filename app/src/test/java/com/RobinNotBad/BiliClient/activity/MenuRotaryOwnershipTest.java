package com.RobinNotBad.BiliClient.activity;

import android.content.SharedPreferences;
import android.view.InputDevice;
import android.view.MotionEvent;

import com.RobinNotBad.BiliClient.ui.widget.WheelMenuView;
import com.RobinNotBad.BiliClient.util.SharedPreferencesUtil;

import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.Robolectric;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.annotation.Config;

import java.util.Collections;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertTrue;
import static org.robolectric.util.ReflectionHelpers.getField;
import static org.robolectric.util.ReflectionHelpers.setField;

@RunWith(RobolectricTestRunner.class)
@Config(sdk = 33)
public class MenuRotaryOwnershipTest {
    @Test public void disabledCrownWithWheelOpenIsConsumedWithoutRotating() {
        SharedPreferences prefs = SharedPreferencesUtil.getSharedPreferences();
        String rotary = "ui_rotatory_enable", mode = SharedPreferencesUtil.QOOKIE_MENU_CROWN_MODE;
        boolean hadRotary = prefs.contains(rotary), oldRotary = prefs.getBoolean(rotary, true);
        boolean hadMode = prefs.contains(mode);
        int oldMode = prefs.getInt(mode, MenuActivity.CROWN_MODE_OFF);
        MenuActivity menu = Robolectric.buildActivity(MenuActivity.class).get();
        WheelMenuView wheel = new WheelMenuView(menu);
        wheel.setItems(Collections.singletonList(new WheelMenuView.WheelItem("test", "测试")));
        setField(menu, "wheelMenu", wheel);
        setField(menu, "lastWheelCrownMs", -10000L);
        MotionEvent.PointerProperties pointer = new MotionEvent.PointerProperties();
        pointer.id = 0;
        MotionEvent.PointerCoords coords = new MotionEvent.PointerCoords();
        coords.setAxisValue(MotionEvent.AXIS_SCROLL, 1f);
        MotionEvent event = MotionEvent.obtain(0, 1, MotionEvent.ACTION_SCROLL, 1,
                new MotionEvent.PointerProperties[]{pointer}, new MotionEvent.PointerCoords[]{coords},
                0, 0, 1f, 1f, 0, 0, InputDevice.SOURCE_ROTARY_ENCODER, 0);
        try {
            prefs.edit().putInt(mode, MenuActivity.CROWN_MODE_BUTTONS).putBoolean(rotary, false).commit();
            assertTrue(menu.dispatchGenericMotionEvent(event));
            assertEquals("disabled crown must not move the actual wheel", 0f,
                    (float) getField(wheel, "wheelRotationTarget"), 0f);
            prefs.edit().putBoolean(rotary, true).commit();
            setField(menu, "lastWheelCrownMs", -10000L);
            assertTrue(menu.dispatchGenericMotionEvent(event));
            assertTrue("enabled real wheel handler advances its rotation target",
                    Math.abs((float) getField(wheel, "wheelRotationTarget")) > 0f);
        } finally {
            event.recycle();
            SharedPreferences.Editor restore = prefs.edit();
            if (hadRotary) restore.putBoolean(rotary, oldRotary); else restore.remove(rotary);
            if (hadMode) restore.putInt(mode, oldMode); else restore.remove(mode);
            restore.commit();
        }
    }
}
