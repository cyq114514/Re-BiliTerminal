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

    @Test public void permissionGatesHudWithoutErasingSelection() {
        RoundQookie.setStyle(prefs, 2);
        for (boolean allowed : new boolean[]{true, false, true}) {
            prefs.edit().putBoolean(SharedPreferencesUtil.PLAYER_QOOKIE_GLOBAL_ENABLE, allowed).apply();
            int saved = prefs.getInt(SharedPreferencesUtil.PLAYER_UI_STYLE, -1);
            assertEquals(2, saved);
            assertEquals(allowed ? 2 : 0, RoundQookie.effectivePlayerStyle(prefs, saved));
            assertEquals(1, RoundQookie.effectivePlayerStyle(prefs, 1));
            assertEquals(0, RoundQookie.effectivePlayerStyle(prefs, 0));
        }
    }

    @Test public void detectedRoundEnablesOnceAndRollbackPersists() {
        prefs.edit().putInt(SharedPreferencesUtil.PLAYER_UI_STYLE, 0).apply();
        assertTrue(RoundQookie.enableIfNeeded(prefs, round));
        assertTrue(prefs.getBoolean(SharedPreferencesUtil.PLAYER_QOOKIE_GLOBAL_ENABLE, false));
        assertEquals(2, prefs.getInt(SharedPreferencesUtil.PLAYER_UI_STYLE, -1));
        assertFalse(RoundQookie.enableIfNeeded(prefs, round));
        //播放器样式切回非 qookie 只改样式本身，不动主题总许可（许可仍由主题开关独立控制）。
        RoundQookie.setStyle(prefs, 0);
        assertFalse(RoundQookie.enableIfNeeded(prefs, round));
        assertEquals(0, prefs.getInt(SharedPreferencesUtil.PLAYER_UI_STYLE, -1));
        assertTrue("切换播放器样式不应连带关掉主题总许可",
                prefs.getBoolean(SharedPreferencesUtil.PLAYER_QOOKIE_GLOBAL_ENABLE, false));
    }

    @Test public void setStyleDoesNotEnableMenuOrPrivateMsgStyle() {
        //样式设置只改播放器样式；主题总许可由主题开关/圆屏识别单独写，
        //既不默认打开 qookie 菜单/私信样式，也不反向修改总许可。
        RoundQookie.setStyle(prefs, 2);
        assertEquals(2, prefs.getInt(SharedPreferencesUtil.PLAYER_UI_STYLE, -1));
        assertFalse("setStyle 不应写主题总许可（由主题开关独立负责）",
                prefs.contains(SharedPreferencesUtil.PLAYER_QOOKIE_GLOBAL_ENABLE));
        assertFalse("qookie 菜单样式不应被样式设置默认打开",
                prefs.getBoolean(SharedPreferencesUtil.QOOKIE_MENU_ENABLE, false));
        assertFalse("qookie 私信样式不应被样式设置默认打开",
                prefs.getBoolean(SharedPreferencesUtil.QOOKIE_PM_COMPOSE_ENABLE, false));
        //切换样式只改播放器样式，不动用户的总许可与菜单/私信选择
        prefs.edit().putBoolean(SharedPreferencesUtil.QOOKIE_MENU_ENABLE, true).apply();
        prefs.edit().putBoolean(SharedPreferencesUtil.PLAYER_QOOKIE_GLOBAL_ENABLE, true).apply();
        RoundQookie.setStyle(prefs, 0);
        assertTrue("用户主动开启的菜单样式应保留",
                prefs.getBoolean(SharedPreferencesUtil.QOOKIE_MENU_ENABLE, false));
        assertTrue("切换播放器样式不应关掉用户已开的总许可",
                prefs.getBoolean(SharedPreferencesUtil.PLAYER_QOOKIE_GLOBAL_ENABLE, false));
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
