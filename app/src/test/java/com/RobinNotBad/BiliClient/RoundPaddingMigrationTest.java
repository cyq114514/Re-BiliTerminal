package com.RobinNotBad.BiliClient;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import android.content.Context;
import android.content.SharedPreferences;

import androidx.test.core.app.ApplicationProvider;

import com.RobinNotBad.BiliClient.util.SharedPreferencesUtil;

import com.RobinNotBad.BiliClient.util.UiPadding;
import org.junit.After;
import org.junit.Before;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.RobolectricTestRunner;

/**
 * 圆屏边距迁移回归：默认值从 5% 提到 15% 后，老用户停在旧版自动填入的
 * 5%/3%、5%/5% 要跟着走，但用户手改过的其它值不能被覆盖。
 */
@RunWith(RobolectricTestRunner.class)
public class RoundPaddingMigrationTest {

    /** 测42 那轮「5%/3% → 5%/5%」的标记，与本轮的默认值迁移互不影响。 */
    private static final String OLD_MIGRATED = "round_15_migration_applied";
    private static final String MIGRATED = "round_15_default_migration_applied";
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
    public void autoFilledDefaultsAreRecognized() {
        //早期自动值 5%/3%，以及测42 起自动值 5%/5%
        assertTrue(BiliTerminal.isAutoFilledPadding(5, 3));
        assertTrue(BiliTerminal.isAutoFilledPadding(5, 5));
    }

    @Test
    public void userCustomValuesAreNotAutoFilled() {
        assertFalse(BiliTerminal.isAutoFilledPadding(15, 15));
        assertFalse(BiliTerminal.isAutoFilledPadding(5, 0));
        assertFalse(BiliTerminal.isAutoFilledPadding(0, 3));
        assertFalse(BiliTerminal.isAutoFilledPadding(10, 10));
        assertFalse(BiliTerminal.isAutoFilledPadding(3, 5));
    }

    @Test
    public void oldUserOnLegacyDefaultIsUpgraded() {
        //老用户：边距是早期版本自动填入的 5%/3%
        sp.edit().putInt(H, 5).putInt(V, 3).commit();
        BiliTerminal.migrateLegacyRoundPadding();
        assertEquals(15, sp.getInt(H, -1));
        assertEquals(15, sp.getInt(V, -1));
        assertTrue(sp.getBoolean(MIGRATED, false));
    }

    @Test
    public void userOnPrevAutoFiveIsUpgraded() {
        //测42~当前版本的老用户：自动填入 5%/5%，同样跟着新默认值走
        sp.edit().putInt(H, 5).putInt(V, 5)
                .putBoolean(OLD_MIGRATED, true).commit();
        BiliTerminal.migrateLegacyRoundPadding();
        assertEquals(15, sp.getInt(H, -1));
        assertEquals(15, sp.getInt(V, -1));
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
    public void marginFollowsUserSettingWithoutForcedRoundFloor() {
        //测42：边距只按用户百分比换算，不再叠加圆内接安全区≈14.6% 的下限。
        //用户设 5% 就应是 5% 的像素，不能被钉到约 15%。
        assertEquals(19, com.RobinNotBad.BiliClient.activity.base.BaseActivity.computeMarginPx(384, 5));
        assertEquals(38, com.RobinNotBad.BiliClient.activity.base.BaseActivity.computeMarginPx(384, 10));
        assertEquals(0, com.RobinNotBad.BiliClient.activity.base.BaseActivity.computeMarginPx(384, 0));
        assertEquals(0, com.RobinNotBad.BiliClient.activity.base.BaseActivity.computeMarginPx(0, 15));
        //负值/非法值不当作强制下限
        assertEquals(0, com.RobinNotBad.BiliClient.activity.base.BaseActivity.computeMarginPx(480, -5));
        //新默认值：384 屏上 15% = 57px（整数截断），占屏宽 14.8%，
        //刚好越过约 13.5% 的圆内接安全区
        assertEquals(57, com.RobinNotBad.BiliClient.activity.base.BaseActivity.computeMarginPx(384, 15));
    }

    @Test
    public void newRoundInstallReceivesFifteenPercentAndSavedValuesRemainIntact() {
        BiliTerminal.migrateLegacyRoundPadding();
        BiliTerminal.initializeRoundPadding();
        assertEquals(15, sp.getInt(H, -1));
        assertEquals(15, sp.getInt(V, -1));
        assertTrue(sp.getBoolean(MIGRATED, false));

        //用户之后手调的 0% / 15% 组合，重启也只补缺失轴、不覆盖已有值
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
        assertEquals(15, sp.getInt(V, -1));
    }

    @Test
    public void switchRestoresIndependentMarginsAndResetClearsThem() {
        UiPadding.switchRound(true, "7", "8");
        assertEquals(15, sp.getInt(H, -1));
        assertEquals(15, sp.getInt(V, -1));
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
        assertEquals(15, sp.getInt(H, -1));
        assertEquals(15, sp.getInt(V, -1));
    }

    @Test
    public void manualRoundPaddingSurvivesStartupMigration() {
        //用户在设置页刚选过边距（switchRound 会置位迁移标记），启动时不得再被归位
        UiPadding.switchRound(true, "0", "0");
        assertTrue(sp.getBoolean("round_legacy_padding_applied", false));
        assertTrue(sp.getBoolean(MIGRATED, false));
        sp.edit().putInt(H, 5).putInt(V, 3).apply();
        BiliTerminal.migrateLegacyRoundPadding();
        assertEquals(5, sp.getInt(H, -1));
        assertEquals(3, sp.getInt(V, -1));
    }

    /**
     * 上游 v1.5.1 的「仅恢复默认边距」：只动当前形态的两个键，另一形态的存档、圆屏开关、
     * 布局模式与 dpi 一律不碰。默认值已改为 15%，所以圆屏分支恢复出 15 而不是原来的 5。
     */
    @Test
    public void restoringCurrentMarginsRetainsModeAndOtherLayout() {
        UiPadding.switchRound(true, "7", "9");
        sp.edit().putInt(H, 15).putInt(V, 15)
                .putString(com.RobinNotBad.BiliClient.util.ScreenProfile.KEY_MODE,
                        com.RobinNotBad.BiliClient.util.ScreenProfile.MODE_NAME_ROUND)
                .putFloat("dpi", 1.25f).apply();
        BiliTerminal.migrateLegacyRoundPadding();
        assertEquals(15, sp.getInt(H, -1));

        assertEquals(15, UiPadding.restoreCurrentDefaults(true));
        assertEquals(15, sp.getInt(H, -1));
        assertEquals(15, sp.getInt(V, -1));
        assertTrue(sp.getBoolean(com.RobinNotBad.BiliClient.util.ScreenProfile.KEY_ROUND_ENABLED, false));
        assertEquals(com.RobinNotBad.BiliClient.util.ScreenProfile.MODE_NAME_ROUND,
                sp.getString(com.RobinNotBad.BiliClient.util.ScreenProfile.KEY_MODE, ""));
        assertEquals(1.25f, sp.getFloat("dpi", 1), 0f);

        UiPadding.switchRound(false, "5", "5");
        assertEquals(7, sp.getInt(H, -1));
        assertEquals(9, sp.getInt(V, -1));
        assertEquals(0, UiPadding.restoreCurrentDefaults(false));
        assertEquals(0, sp.getInt(H, -1));
        assertEquals(0, sp.getInt(V, -1));

        // 再切回圆屏：恢复的是上一步存进 OTHER_* 的 5/5（另一形态的存档），不是 fallback 默认值。
        // 只有从未存过 OTHER_* 的新装设备才会拿到 DEFAULT_ROUND_PADDING_PERCENT。
        UiPadding.switchRound(true, "0", "0");
        assertEquals(5, sp.getInt(H, -1));
        assertEquals(5, sp.getInt(V, -1));
    }

    /**
     * 启动时的边距补/迁只在「真的按圆屏布局走」时执行。
     *
     * <p>回归背景：判据原先只看圆屏适配总开关 {@code player_ui_round}。圆屏设备上把布局
     * 强制成方屏（{@code round_ui_mode=square}）的用户总开关仍是 true，于是迁移照跑、边距被
     * 改成 15%/15%，而 {@code refreshContentPadding} 不看圆/方，方屏布局下所有页面都被压窄。
     */
    @Test
    public void forcedSquareModeSkipsRoundDefaults() {
        sp.edit()
                .putBoolean(com.RobinNotBad.BiliClient.util.ScreenProfile.KEY_ROUND_ENABLED, true)
                .putString(com.RobinNotBad.BiliClient.util.ScreenProfile.KEY_MODE,
                        com.RobinNotBad.BiliClient.util.ScreenProfile.MODE_NAME_SQUARE)
                .commit();
        assertFalse("强制方屏不该补/迁 15% 边距",
                BiliTerminal.shouldApplyRoundPaddingDefaults(
                        ApplicationProvider.getApplicationContext()));
    }

    @Test
    public void roundLayoutStillGetsRoundDefaults() {
        sp.edit()
                .putBoolean(com.RobinNotBad.BiliClient.util.ScreenProfile.KEY_ROUND_ENABLED, true)
                .putString(com.RobinNotBad.BiliClient.util.ScreenProfile.KEY_MODE,
                        com.RobinNotBad.BiliClient.util.ScreenProfile.MODE_NAME_ROUND)
                .commit();
        assertTrue("强制圆屏要拿到 15% 默认边距",
                BiliTerminal.shouldApplyRoundPaddingDefaults(
                        ApplicationProvider.getApplicationContext()));
    }

    @Test
    public void roundSwitchOffSkipsRoundDefaults() {
        sp.edit()
                .putBoolean(com.RobinNotBad.BiliClient.util.ScreenProfile.KEY_ROUND_ENABLED, false)
                .putString(com.RobinNotBad.BiliClient.util.ScreenProfile.KEY_MODE,
                        com.RobinNotBad.BiliClient.util.ScreenProfile.MODE_NAME_ROUND)
                .commit();
        assertFalse("没开圆屏适配就不该动边距",
                BiliTerminal.shouldApplyRoundPaddingDefaults(
                        ApplicationProvider.getApplicationContext()));
    }
}
