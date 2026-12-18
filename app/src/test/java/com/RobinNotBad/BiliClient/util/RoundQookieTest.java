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

    @Test public void setStyleDoesNotEnableMenuOrPrivateMsgStyle() {
        //主题开关/样式设置只做许可，不再默认打开 qookie 菜单样式与私信样式；
        //所有具体样式由用户在各自设置页主动开启（默认关）。
        RoundQookie.setStyle(prefs, 2);
        assertTrue(prefs.getBoolean(SharedPreferencesUtil.PLAYER_QOOKIE_GLOBAL_ENABLE, false));
        assertEquals(2, prefs.getInt(SharedPreferencesUtil.PLAYER_UI_STYLE, -1));
        assertFalse("qookie 菜单样式不应被主题默认打开",
                prefs.getBoolean(SharedPreferencesUtil.QOOKIE_MENU_ENABLE, false));
        assertFalse("qookie 私信样式不应被主题默认打开",
                prefs.getBoolean(SharedPreferencesUtil.QOOKIE_PM_COMPOSE_ENABLE, false));
        //切换样式只改播放器样式与许可位，不动用户的菜单/私信选择
        prefs.edit().putBoolean(SharedPreferencesUtil.QOOKIE_MENU_ENABLE, true).apply();
        RoundQookie.setStyle(prefs, 0);
        assertTrue("用户主动开启的菜单样式应保留",
                prefs.getBoolean(SharedPreferencesUtil.QOOKIE_MENU_ENABLE, false));
        assertFalse(prefs.getBoolean(SharedPreferencesUtil.PLAYER_QOOKIE_GLOBAL_ENABLE, true));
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
