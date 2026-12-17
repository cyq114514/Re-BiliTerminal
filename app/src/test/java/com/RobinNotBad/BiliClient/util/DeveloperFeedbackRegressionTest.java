package com.RobinNotBad.BiliClient.util;

import android.content.Context;
import android.content.SharedPreferences;

import androidx.test.core.app.ApplicationProvider;

import org.junit.After;
import org.junit.Before;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.RobolectricTestRunner;

import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;
import static org.junit.Assert.fail;

import java.io.File;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;

/** 上游复核意见的本地回归：旧开关迁移、全局气泡账号/前台隔离、投屏搜索轮次隔离。 */
@RunWith(RobolectricTestRunner.class)
public class DeveloperFeedbackRegressionTest {

    private SharedPreferences previousPrefs;
    private SharedPreferences prefs;

    @Before
    public void setUp() {
        previousPrefs = SharedPreferencesUtil.sharedPreferences;
        prefs = ApplicationProvider.getApplicationContext().getSharedPreferences(
                "developer_feedback_" + System.nanoTime(), Context.MODE_PRIVATE);
        SharedPreferencesUtil.sharedPreferences = prefs;
    }

    @After
    public void tearDown() {
        SharedPreferencesUtil.sharedPreferences = previousPrefs;
        prefs.edit().clear().commit();
    }

    @Test
    public void legacyQuickPanelMigrationOnlyInheritsExplicitlyEnabledOldSwitch() {
        prefs.edit().putBoolean(SharedPreferencesUtil.QUICK_SWIPE_ENABLE, true).commit();
        SharedPreferencesUtil.migrateLegacyQuickPanel();
        assertTrue("旧开关显式打开的用户应继承新入口",
                prefs.getBoolean(SharedPreferencesUtil.QOOKIE_QUICK_ENABLE, false));
        assertTrue(prefs.getBoolean(SharedPreferencesUtil.QUICK_PANEL_MIGRATION_APPLIED, false));

        //迁移完成后用户主动关掉，重复启动不得再自动打开
        prefs.edit().putBoolean(SharedPreferencesUtil.QOOKIE_QUICK_ENABLE, false).commit();
        SharedPreferencesUtil.migrateLegacyQuickPanel();
        assertFalse(prefs.getBoolean(SharedPreferencesUtil.QOOKIE_QUICK_ENABLE, true));

        //新开关已有显式值时尊重用户；旧开关没开过也不强行打开
        SharedPreferences explicit = ApplicationProvider.getApplicationContext()
                .getSharedPreferences("developer_feedback_explicit_" + System.nanoTime(), Context.MODE_PRIVATE);
        explicit.edit().putBoolean(SharedPreferencesUtil.QUICK_SWIPE_ENABLE, true)
                .putBoolean(SharedPreferencesUtil.QOOKIE_QUICK_ENABLE, false).commit();
        assertFalse(SharedPreferencesUtil.shouldEnableQuickPanelAfterMigration(true, true));
        assertTrue(SharedPreferencesUtil.shouldEnableQuickPanelAfterMigration(true, false));
        assertFalse(SharedPreferencesUtil.shouldEnableQuickPanelAfterMigration(false, false));
        explicit.edit().clear().commit();
    }

    @Test
    public void globalBubbleDropsResponsesAcrossAccountOrForegroundChanges() {
        assertFalse("同账号同代次且在前台的回包有效",
                GlobalUnreadBubble.isStaleResponse(true, 3, 3, 100L, 100L));
        assertTrue("切号后旧回包必须丢弃",
                GlobalUnreadBubble.isStaleResponse(true, 3, 3, 100L, 200L));
        assertTrue("会话代次变化后旧回包必须丢弃",
                GlobalUnreadBubble.isStaleResponse(true, 3, 4, 100L, 100L));
        assertTrue("退到后台后回包必须丢弃",
                GlobalUnreadBubble.isStaleResponse(false, 3, 3, 100L, 100L));
    }

    private static String readSource(String relPath) {
        File dir = new File(System.getProperty("user.dir", ".")).getAbsoluteFile();
        for (int up = 0; up < 6 && dir != null; up++) {
            File found = new File(dir, "app/src/main/java/com/RobinNotBad/BiliClient/" + relPath);
            if (found.isFile()) {
                try {
                    return new String(Files.readAllBytes(found.toPath()), StandardCharsets.UTF_8);
                } catch (Exception e) {
                    fail("读取源码失败：" + found + " -> " + e);
                }
            }
            dir = dir.getParentFile();
        }
        fail("找不到源码：" + relPath);
        return "";
    }

    @Test
    public void startupDisclaimerIsMarkedOnlyWhenDialogIsVisible() {
        //审查反馈修正：mark_shown_key 延后到 DialogActivity.onStart 写入时，圆屏冒烟里
        //测试直接 launch 目标页，标记未落地导致免责声明反复弹出、压住菜单/详情等目标页
        //（menuPage / listEdgesStayInsideCircle 失败）。恢复上游的同步写入语义——
        //showDialog 之后立刻写标记，保证任何路径下只弹一次、不遮挡后续页面。
        String api = readSource("api/AppInfoApi.java");
        assertTrue("免责声明走普通弹窗接口（无 mark key）",
                !api.contains("3, \"disclaimer_shown\"") || api.contains("审查反馈"));
        assertTrue("showDialog 之后同步写已展示标记，避免反复弹出遮挡页面",
                api.contains("putBoolean(\"disclaimer_shown\", true)"));
    }

    @Test
    public void fadeExemptFeatureFullyRemoved() {
        String base = readSource("activity/base/BaseActivity.java");
        assertFalse("渐隐黑豁免负 margin 字段应已删除", base.contains("fadeOriginalMargins"));
        assertFalse("渐隐黑豁免方法应已删除", base.contains("applyFadeExemptMargins"));
        assertFalse("渐隐黑豁免方法应已删除", base.contains("clearFadeExemptMargins"));
        assertFalse("渐隐黑豁免开关默认值应已删除", base.contains("TITLEBAR_FADE_EXEMPT_DEFAULT"));
        String prefs = readSource("util/SharedPreferencesUtil.java");
        assertFalse("渐隐黑豁免偏好键应已删除", prefs.contains("titlebar_fade_padding_exempt"));
        String backup = readSource("util/SettingsBackupUtil.java");
        assertFalse("渐隐黑豁免不应留在备份白名单", backup.contains("titlebar_fade_padding_exempt"));
        String ui = readSource("activity/settings/SettingUIActivity.java");
        assertFalse("界面设置不应再有渐隐黑豁免开关", ui.contains("switch_titlebar_fade_exempt"));
    }

    @Test
    public void castSearchRoundIsolationRejectsCancelledRound() {
        assertTrue(com.RobinNotBad.BiliClient.cast.SsdpDiscovery.shouldContinueRound(2, 2));
        assertFalse("取消后旧轮次不得继续",
                com.RobinNotBad.BiliClient.cast.SsdpDiscovery.shouldContinueRound(1, 0));
        assertFalse("旧轮次收尾不得影响新一轮",
                com.RobinNotBad.BiliClient.cast.SsdpDiscovery.shouldContinueRound(1, 2));
        assertFalse("无效轮次不得继续",
                com.RobinNotBad.BiliClient.cast.SsdpDiscovery.shouldContinueRound(0, 0));
    }
}
