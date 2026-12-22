package com.RobinNotBad.BiliClient.util;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import android.app.Application;
import android.content.Context;
import android.content.SharedPreferences;

import androidx.test.core.app.ApplicationProvider;

import com.RobinNotBad.BiliClient.BiliTerminal;

import org.junit.After;
import org.junit.Before;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.annotation.Config;

/** 表冠默认开启与灵敏度（50%~150%，默认 100%）的读写/迁移契约。 */
@RunWith(RobolectricTestRunner.class)
@Config(application = Application.class)
public class RotarySettingsTest {

    private Context previousContext;
    private SharedPreferences previousPrefs;

    @Before
    public void setup() {
        previousContext = BiliTerminal.context;
        previousPrefs = SharedPreferencesUtil.sharedPreferences;
        Context app = ApplicationProvider.getApplicationContext();
        BiliTerminal.context = app;
        SharedPreferences prefs = app.getSharedPreferences("rotary_settings", Context.MODE_PRIVATE);
        prefs.edit().clear().commit();
        SharedPreferencesUtil.sharedPreferences = prefs;
    }

    @After
    public void restore() {
        SharedPreferencesUtil.sharedPreferences = previousPrefs;
        BiliTerminal.context = previousContext;
    }

    @Test
    public void enabledByDefaultUnlessExplicitlyDisabled() {
        Context app = ApplicationProvider.getApplicationContext();
        assertTrue("没设置过开关应默认开启", RotaryScrollHelper.isRotaryEnabled(app));
        SharedPreferencesUtil.putBoolean("ui_rotatory_enable", false);
        assertFalse("用户显式关闭后应尊重", RotaryScrollHelper.isRotaryEnabled(app));
        SharedPreferencesUtil.putBoolean("ui_rotatory_enable", true);
        assertTrue(RotaryScrollHelper.isRotaryEnabled(app));
        //旧设备名检测失败（无 crown 设备）也不影响默认开启
        assertFalse(RotaryScrollHelper.hasRotaryHardware(app));
    }

    @Test
    public void sensitivityDefaultsToHundredAndClampsTo50Through150() {
        assertEquals(100, RotaryScrollHelper.sensitivityPercent());
        assertEquals(1.0f, RotaryScrollHelper.userScrollMultiplier(), 0.0001f);

        SharedPreferencesUtil.putInt(SharedPreferencesUtil.ROTARY_SENSITIVITY, 125);
        assertEquals(125, RotaryScrollHelper.sensitivityPercent());
        assertEquals(1.25f, RotaryScrollHelper.userScrollMultiplier(), 0.0001f);

        SharedPreferencesUtil.putInt(SharedPreferencesUtil.ROTARY_SENSITIVITY, 50);
        assertEquals(50, RotaryScrollHelper.sensitivityPercent());
        SharedPreferencesUtil.putInt(SharedPreferencesUtil.ROTARY_SENSITIVITY, 150);
        assertEquals(150, RotaryScrollHelper.sensitivityPercent());

        //越界值夹取到 ±50 范围
        SharedPreferencesUtil.putInt(SharedPreferencesUtil.ROTARY_SENSITIVITY, 10);
        assertEquals(50, RotaryScrollHelper.sensitivityPercent());
        SharedPreferencesUtil.putInt(SharedPreferencesUtil.ROTARY_SENSITIVITY, 999);
        assertEquals(150, RotaryScrollHelper.sensitivityPercent());
    }

    @Test
    public void legacyMultipliersMigrateToPercentWithoutWritingDisk() {
        //旧版 1.0 倍率 = 100%
        SharedPreferencesUtil.putFloat("ui_rotatory_recycler", 1.0f);
        assertEquals(100, RotaryScrollHelper.sensitivityPercent());
        //旧版 0.5 = 50%，2.0 封顶 150%
        SharedPreferencesUtil.putFloat("ui_rotatory_recycler", 0.5f);
        assertEquals(50, RotaryScrollHelper.sensitivityPercent());
        SharedPreferencesUtil.putFloat("ui_rotatory_recycler", 2.0f);
        assertEquals(150, RotaryScrollHelper.sensitivityPercent());
        //旧页面倍率 key 兜底
        SharedPreferencesUtil.putFloat("ui_rotatory_recycler", 0f);
        SharedPreferencesUtil.putFloat("ui_rotatory_scroll", 1.2f);
        assertEquals(120, RotaryScrollHelper.sensitivityPercent());
        //新键优先于旧键
        SharedPreferencesUtil.putInt(SharedPreferencesUtil.ROTARY_SENSITIVITY, 80);
        assertEquals(80, RotaryScrollHelper.sensitivityPercent());
    }

    @Test
    public void crownNameRecognizesVendorInputDevices() {
        assertTrue(RotaryScrollHelper.crownName("oplus_crown"));
        assertTrue(RotaryScrollHelper.crownName("rotary_encoder"));
        assertTrue(RotaryScrollHelper.crownName("bezel"));
        assertTrue(RotaryScrollHelper.crownName("表冠"));
        assertFalse(RotaryScrollHelper.crownName("gpio-keys"));
        assertFalse(RotaryScrollHelper.crownName(null));
    }
}
