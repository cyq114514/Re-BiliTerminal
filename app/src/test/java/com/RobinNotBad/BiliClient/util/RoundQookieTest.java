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
