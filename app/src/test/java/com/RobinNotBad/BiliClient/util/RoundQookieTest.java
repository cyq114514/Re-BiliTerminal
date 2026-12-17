package com.RobinNotBad.BiliClient.util;

import android.content.Context;
import android.content.SharedPreferences;

import androidx.test.core.app.ApplicationProvider;

import org.junit.After;
import org.junit.Before;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.RobolectricTestRunner;

import static org.junit.Assert.*;

@RunWith(RobolectricTestRunner.class)
public class RoundQookieTest {
    private SharedPreferences prefs;
    private final ScreenProfile.Profile round =
            ScreenProfile.of(466, 466, 2f, true, ScreenProfile.MODE_AUTO, false);

    @Before public void prepare() {
        Context context = ApplicationProvider.getApplicationContext();
        prefs = context.getSharedPreferences("round_qookie_test", 0);
        prefs.edit().clear().commit();
    }

    @After public void cleanUp() {
        prefs.edit().clear().commit();
    }

    @Test public void detectedRoundEnablesOnceAndRollbackPersists() {
        prefs.edit().putInt(SharedPreferencesUtil.PLAYER_UI_STYLE, 0).apply();
        assertTrue(RoundQookie.enableIfNeeded(prefs, round));
        assertTrue(prefs.getBoolean(SharedPreferencesUtil.PLAYER_QOOKIE_GLOBAL_ENABLE, false));
        assertEquals(2, prefs.getInt(SharedPreferencesUtil.PLAYER_UI_STYLE, -1));
        assertFalse(RoundQookie.enableIfNeeded(prefs, round));
        RoundQookie.setStyle(prefs, 0);
        assertFalse(RoundQookie.enableIfNeeded(prefs, round));
        assertEquals(0, prefs.getInt(SharedPreferencesUtil.PLAYER_UI_STYLE, -1));
        assertFalse(prefs.getBoolean(SharedPreferencesUtil.PLAYER_QOOKIE_GLOBAL_ENABLE, true));
    }

    @Test public void enablingQookieAlsoTurnsOnMenuAndPrivateMsgStyle() {
        //开启 qookie 主题应默认打开 qookie 菜单样式与私信样式，避免"开了主题仍是原版菜单/私信"。
        RoundQookie.setStyle(prefs, 2);
        assertTrue("qookie 菜单样式应默认打开",
                prefs.getBoolean(SharedPreferencesUtil.QOOKIE_MENU_ENABLE, false));
        assertTrue("qookie 私信样式应默认打开",
                prefs.getBoolean(SharedPreferencesUtil.QOOKIE_PM_COMPOSE_ENABLE, false));
        //显式关掉过的子样式不能被「默认开启」覆盖
        prefs.edit().putBoolean(SharedPreferencesUtil.QOOKIE_MENU_ENABLE, false).apply();
        RoundQookie.setStyle(prefs, 2);
        assertFalse("用户显式关闭的菜单样式应保留",
                prefs.getBoolean(SharedPreferencesUtil.QOOKIE_MENU_ENABLE, true));
        //关闭主题不应强行关掉这两个开关（尊重用户手动选择）
        prefs.edit().putBoolean(SharedPreferencesUtil.QOOKIE_MENU_ENABLE, false).apply();
        RoundQookie.setStyle(prefs, 0);
        assertFalse(prefs.getBoolean(SharedPreferencesUtil.QOOKIE_MENU_ENABLE, true));
    }

    @Test public void squareAndPhoneRequireExplicitRoundLayout() {
        assertFalse(RoundQookie.enableIfNeeded(prefs, ScreenProfile.of(384,384,2f,false,0,true)));
        assertFalse(RoundQookie.enableIfNeeded(prefs, ScreenProfile.of(1080,2400,3f,false,0,false)));
        assertFalse(RoundQookie.enableIfNeeded(prefs, ScreenProfile.of(384,384,2f,true,ScreenProfile.MODE_SQUARE,true)));
        assertTrue(RoundQookie.enableIfNeeded(prefs, ScreenProfile.of(384,384,2f,false,ScreenProfile.MODE_ROUND,true)));
    }

    @Test public void respectsLegacyAndExistingQookie() {
        prefs.edit().putBoolean(SharedPreferencesUtil.PLAYER_UI_LEGACY_CONTROL, true).apply();
        assertFalse(RoundQookie.enableIfNeeded(prefs, round));
        prefs.edit().putInt(SharedPreferencesUtil.PLAYER_UI_STYLE, 2).apply();
        assertFalse(RoundQookie.enableIfNeeded(prefs, round));
    }
}
