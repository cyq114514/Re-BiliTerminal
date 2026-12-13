package com.RobinNotBad.BiliClient;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertTrue;

import android.content.Context;
import android.content.SharedPreferences;

import androidx.test.core.app.ApplicationProvider;

import com.RobinNotBad.BiliClient.util.ScreenProfile;
import com.RobinNotBad.BiliClient.util.SharedPreferencesUtil;
import com.RobinNotBad.BiliClient.util.SettingsBackupUtil;
import com.RobinNotBad.BiliClient.util.UiPadding;
import org.junit.After;
import org.junit.Before;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.RobolectricTestRunner;

/** 旧迁移标记只表示执行过迁移，不能证明之后没有手动改过。 */
@RunWith(RobolectricTestRunner.class)
public class RoundPaddingMigrationTest {

    private static final String MIGRATED = "round_15_migration_applied";
    private static final String H = "paddingH_percent";
    private static final String V = "paddingV_percent";

    private SharedPreferences sp;
    private SharedPreferences previous;

    @Before
    public void setUp() {
        Context context = ApplicationProvider.getApplicationContext();
        sp = context.getSharedPreferences("round_padding_migration_test", Context.MODE_PRIVATE);
        sp.edit().clear().commit();
        previous = SharedPreferencesUtil.sharedPreferences;
        SharedPreferencesUtil.sharedPreferences = sp;
    }

    @After
    public void tearDown() {
        sp.edit().clear().commit();
        SharedPreferencesUtil.sharedPreferences = previous;
    }

    private void assertSaved(int h, int v) {
        sp.edit().putInt(H, h).putInt(V, v).commit();
        BiliTerminal.initializeRoundPadding();
        assertEquals(h, sp.getInt(H, -1));
        assertEquals(v, sp.getInt(V, -1));
    }

    @Test
    public void legacyPairWithoutMarkerIsAmbiguous() {
        assertSaved(5, 3);
    }

    @Test
    public void userCustomValuesSurviveUpgrade() {
        assertSaved(15, 15);
        assertSaved(5, 0);
        assertSaved(0, 3);
        assertSaved(10, 10);
        assertSaved(8, 10);
    }

    @Test
    public void oldDefaultsWithOrWithoutMarkerArePreserved() {
        for (boolean migrated : new boolean[]{false, true}) {
            sp.edit().putBoolean(MIGRATED, migrated).commit();
            assertSaved(5, 5);
            assertSaved(15, 15);
            assertSaved(5, 3);
        }
    }

    @Test
    public void backupRestoresBothLayoutsAcrossStartup() {
        assertEquals(5, SettingsBackupUtil.importFromJson(
                "{\"paddingH_percent\":5,\"paddingV_percent\":5,\"player_ui_round\":true,"
                        + "\"other_paddingH_percent\":7,\"other_paddingV_percent\":9}"));
        BiliTerminal.initializeRoundPadding();
        assertEquals(5, sp.getInt(H, -1));
        assertEquals(5, sp.getInt(V, -1));
        UiPadding.switchRound(false, "5", "5");
        assertEquals(7, sp.getInt(H, -1));
        assertEquals(9, sp.getInt(V, -1));
    }

    @Test
    public void repeatedStartupPreservesManualEdits() {
        BiliTerminal.initializeRoundPadding();
        assertSaved(5, 3);
        BiliTerminal.initializeRoundPadding();
        assertEquals(5, sp.getInt(H, -1));
        assertEquals(3, sp.getInt(V, -1));
    }

    @Test
    public void newRoundInstallReceivesZeroAndSavedValuesRemainIntact() {
        BiliTerminal.initializeRoundPadding();
        assertEquals(0, sp.getInt(H, -1));
        assertEquals(0, sp.getInt(V, -1));

        sp.edit().putInt(H, 0).putInt(V, 15).commit();
        BiliTerminal.initializeRoundPadding();
        assertEquals(0, sp.getInt(H, -1));
        assertEquals(15, sp.getInt(V, -1));
    }

    @Test
    public void onlyMissingAxisGetsTheDefault() {
        sp.edit().putInt(H, 0).commit();
        BiliTerminal.initializeRoundPadding();
        assertEquals(0, sp.getInt(H, -1));
        assertEquals(0, sp.getInt(V, -1));
    }

    @Test
    public void switchRestoresIndependentMarginsAndResetClearsThem() {
        UiPadding.switchRound(true, "7", "8");
        assertEquals(0, sp.getInt(H, -1));
        assertEquals(0, sp.getInt(V, -1));
        UiPadding.switchRound(false, "0", "30");
        assertEquals(7, sp.getInt(H, -1));
        assertEquals(8, sp.getInt(V, -1));
        UiPadding.switchRound(true, "7", "8");
        assertEquals(0, sp.getInt(H, -1));
        assertEquals(30, sp.getInt(V, -1));
        UiPadding.reset();
        assertEquals(0, sp.getInt(H, -1));
        assertEquals(0, sp.getInt(V, -1));
        UiPadding.switchRound(true, "0", "0");
        assertEquals(0, sp.getInt(H, -1));
        assertEquals(0, sp.getInt(V, -1));
    }

    @Test
    public void restoringCurrentMarginsRetainsModeAndOtherLayout() {
        UiPadding.switchRound(true, "7", "9");
        sp.edit().putInt(H, 15).putInt(V, 15)
                .putString(ScreenProfile.KEY_MODE, ScreenProfile.MODE_NAME_ROUND)
                .putFloat("dpi", 1.25f).apply();
        assertEquals(15, sp.getInt(H, -1));

        assertEquals(0, UiPadding.restoreCurrentDefaults());
        assertEquals(0, sp.getInt(H, -1));
        assertEquals(0, sp.getInt(V, -1));
        assertTrue(sp.getBoolean(ScreenProfile.KEY_ROUND_ENABLED, false));
        assertEquals(ScreenProfile.MODE_NAME_ROUND, sp.getString(ScreenProfile.KEY_MODE, ""));
        assertEquals(1.25f, sp.getFloat("dpi", 1), 0f);

        UiPadding.switchRound(false, "0", "0");
        assertEquals(7, sp.getInt(H, -1));
        assertEquals(9, sp.getInt(V, -1));
        assertEquals(0, UiPadding.restoreCurrentDefaults());
        assertEquals(0, sp.getInt(H, -1));
        assertEquals(0, sp.getInt(V, -1));

        UiPadding.switchRound(true, "0", "0");
        assertEquals(0, sp.getInt(H, -1));
        assertEquals(0, sp.getInt(V, -1));
    }

    @Test
    public void manualRoundPaddingSurvivesStartupMigration() {
        UiPadding.switchRound(true, "0", "0");
        sp.edit().putBoolean("round_legacy_padding_applied", true).apply();
        sp.edit().putInt(H, 5).putInt(V, 3).apply();
        BiliTerminal.initializeRoundPadding();
        assertEquals(5, sp.getInt(H, -1));
        assertEquals(3, sp.getInt(V, -1));
    }
}
