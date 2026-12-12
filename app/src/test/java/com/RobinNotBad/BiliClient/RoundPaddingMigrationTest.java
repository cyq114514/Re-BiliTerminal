package com.RobinNotBad.BiliClient;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import android.content.Context;
import android.content.SharedPreferences;

import androidx.test.core.app.ApplicationProvider;

import com.RobinNotBad.BiliClient.util.ScreenProfile;
import com.RobinNotBad.BiliClient.util.SharedPreferencesUtil;

import com.RobinNotBad.BiliClient.util.UiPadding;
import org.junit.After;
import org.junit.Before;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.RobolectricTestRunner;

/**
 * 圆屏边距迁移回归（审查 R1）：老用户停在旧版自动填入的 5%/3%，迁移到零边距，
 * 但用户手改过的其它值不能被覆盖。
 */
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

    @Test
    public void legacyDefaultIsRecognized() {
        assertTrue(BiliTerminal.isLegacyDefaultPadding(5, 3));
    }

    @Test
    public void userCustomValuesAreNotLegacy() {
        assertFalse(BiliTerminal.isLegacyDefaultPadding(15, 15));
        assertFalse(BiliTerminal.isLegacyDefaultPadding(5, 0));
        assertFalse(BiliTerminal.isLegacyDefaultPadding(0, 3));
        assertFalse(BiliTerminal.isLegacyDefaultPadding(10, 10));
    }

    @Test
    public void oldUserOnLegacyDefaultIsUpgraded() {
        //老用户：applied=true，边距是旧版自动填入的 5%/3%
        sp.edit().putInt(H, 5).putInt(V, 3).commit();
        BiliTerminal.migrateLegacyRoundPadding();
        assertEquals(5, sp.getInt(H, -1));
        assertEquals(5, sp.getInt(V, -1));
        assertTrue(sp.getBoolean(MIGRATED, false));
    }

    @Test
    public void userCustomValueIsPreserved() {
        //用户手改成 8%/10%：不动，但标记迁移已完成
        sp.edit().putInt(H, 8).putInt(V, 10).commit();
        BiliTerminal.migrateLegacyRoundPadding();
        assertEquals(8, sp.getInt(H, -1));
        assertEquals(10, sp.getInt(V, -1));
        assertTrue(sp.getBoolean(MIGRATED, false));
    }

    @Test
    public void migrationRunsOnlyOnce() {
        //已迁移过：即使边距又变回 5%/3%（用户手动调），也不再覆盖
        sp.edit().putInt(H, 5).putInt(V, 3).putBoolean(MIGRATED, true).commit();
        BiliTerminal.migrateLegacyRoundPadding();
        assertEquals(5, sp.getInt(H, -1));
        assertEquals(3, sp.getInt(V, -1));
    }

    @Test
    public void newRoundInstallReceivesFivePercentAndSavedValuesRemainIntact() {
        BiliTerminal.migrateLegacyRoundPadding();
        BiliTerminal.initializeRoundPadding();
        assertEquals(5, sp.getInt(H, -1));
        assertEquals(5, sp.getInt(V, -1));
        assertTrue(sp.getBoolean(MIGRATED, false));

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
        assertEquals(5, sp.getInt(V, -1));
    }

    @Test
    public void switchRestoresIndependentMarginsAndResetClearsThem() {
        UiPadding.switchRound(true, "7", "8");
        assertEquals(5, sp.getInt(H, -1));
        assertEquals(5, sp.getInt(V, -1));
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
        assertEquals(5, sp.getInt(H, -1));
        assertEquals(5, sp.getInt(V, -1));
    }

    @Test
    public void restoringCurrentMarginsRetainsModeAndOtherLayout() {
        UiPadding.switchRound(true, "7", "9");
        sp.edit().putInt(H, 15).putInt(V, 15)
                .putString(ScreenProfile.KEY_MODE, ScreenProfile.MODE_NAME_ROUND)
                .putFloat("dpi", 1.25f).apply();
        BiliTerminal.migrateLegacyRoundPadding();
        assertEquals(15, sp.getInt(H, -1));

        assertEquals(5, UiPadding.restoreCurrentDefaults(true));
        assertEquals(5, sp.getInt(H, -1));
        assertEquals(5, sp.getInt(V, -1));
        assertTrue(sp.getBoolean(ScreenProfile.KEY_ROUND_ENABLED, false));
        assertEquals(ScreenProfile.MODE_NAME_ROUND, sp.getString(ScreenProfile.KEY_MODE, ""));
        assertEquals(1.25f, sp.getFloat("dpi", 1), 0f);

        UiPadding.switchRound(false, "5", "5");
        assertEquals(7, sp.getInt(H, -1));
        assertEquals(9, sp.getInt(V, -1));
        assertEquals(0, UiPadding.restoreCurrentDefaults(false));
        assertEquals(0, sp.getInt(H, -1));
        assertEquals(0, sp.getInt(V, -1));

        UiPadding.switchRound(true, "0", "0");
        assertEquals(5, sp.getInt(H, -1));
        assertEquals(5, sp.getInt(V, -1));
    }

    @Test
    public void manualRoundPaddingSurvivesStartupMigration() {
        UiPadding.switchRound(true, "0", "0");
        assertTrue(sp.getBoolean("round_legacy_padding_applied", false));
        sp.edit().putInt(H, 5).putInt(V, 3).apply();
        BiliTerminal.migrateLegacyRoundPadding();
        assertEquals(5, sp.getInt(H, -1));
        assertEquals(3, sp.getInt(V, -1));
    }
}
