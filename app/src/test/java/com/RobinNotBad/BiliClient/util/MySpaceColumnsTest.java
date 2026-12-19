package com.RobinNotBad.BiliClient.util;

import android.content.Context;
import android.content.SharedPreferences;
import androidx.test.core.app.ApplicationProvider;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.annotation.Config;
import static org.junit.Assert.*;

@RunWith(RobolectricTestRunner.class)
@Config(sdk = 33)
public class MySpaceColumnsTest {
    @Test public void oldPreferencesAndBackupKeepTheirMeaning() throws Exception {
        Context c = ApplicationProvider.getApplicationContext();
        SharedPreferences sp = c.getSharedPreferences("default", 0);
        SharedPreferencesUtil.sharedPreferences = sp;
        String round = SharedPreferencesUtil.MYSPACE_ROUND_BUTTONS, grid = SharedPreferencesUtil.MYSPACE_GRID_COLUMNS;
        sp.edit().remove(round).remove(grid).commit();
        assertEquals(1, SharedPreferencesUtil.mySpaceColumns());
        assertFalse(sp.contains(round));
        assertFalse(sp.contains(grid));
        sp.edit().putBoolean(round, true).commit();
        assertEquals(3, SharedPreferencesUtil.mySpaceColumns());
        sp.edit().putString(grid, "invalid").commit();
        assertEquals(3, SharedPreferencesUtil.mySpaceColumns());
        SharedPreferencesUtil.setMySpaceColumns(2);
        assertTrue(sp.getBoolean(round, false));
        assertEquals(2, SharedPreferencesUtil.mySpaceColumns());
        SharedPreferencesUtil.setMySpaceColumns(1);
        assertFalse(sp.getBoolean(round, true));
        assertEquals(1, SharedPreferencesUtil.mySpaceColumns());
        assertEquals(2, SettingsBackupUtil.importFromJson("{\"myspace_round_buttons\":true,\"myspace_grid_columns\":2}"));
        assertEquals(2, SharedPreferencesUtil.mySpaceColumns());
        SharedPreferencesUtil.setMySpaceColumns(3);
        assertEquals(3, SharedPreferencesUtil.mySpaceColumns());
    }
}
