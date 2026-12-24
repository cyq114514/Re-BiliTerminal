package com.RobinNotBad.BiliClient.util;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;
import static org.junit.Assert.fail;

import android.content.Context;
import android.content.SharedPreferences;

import androidx.test.core.app.ApplicationProvider;

import org.junit.After;
import org.junit.Before;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.RobolectricTestRunner;

import java.io.File;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;

/**
 * 四个 UI 开关的闭环契约：静音入口样式、评论长按菜单、旧版私信布局、长按标题栏菜单。
 *
 * <p>这些开关的显隐分支都嵌在 Activity/Fragment/Adapter 方法里，无法抽成纯函数直接测，
 * 因此用两层钉住把「设置项写入」与「消费点读取」连成闭环：
 * <ol>
 *   <li>SP 契约：key 字符串值固定、默认值固定、写入能读回（Robolectric 真跑 SP）；</li>
 *   <li>源码契约：key 常量同时出现在设置项声明文件和消费点文件里，且消费点默认值参数一致——
 *       任何一边改了 key 或默认值都会红，避免开关悄悄失效。</li>
 * </ol>
 */
@RunWith(RobolectricTestRunner.class)
public class FeatureSwitchContractTest {

    private SharedPreferences sp;
    private SharedPreferences previous;

    @Before
    public void setUp() {
        Context context = ApplicationProvider.getApplicationContext();
        sp = context.getSharedPreferences("feature_switch_contract_test", Context.MODE_PRIVATE);
        sp.edit().clear().commit();
        previous = SharedPreferencesUtil.sharedPreferences;
        SharedPreferencesUtil.sharedPreferences = sp;
    }

    @After
    public void tearDown() {
        sp.edit().clear().commit();
        SharedPreferencesUtil.sharedPreferences = previous;
    }

    // ---------- 第一层：SP 读写闭环 ----------

    @Test
    public void keyStringValuesAreStable() {
        //key 字符串一旦变动就会读不到老用户已存的值，必须钉死
        assertEquals("refix_mute_entry_style", SharedPreferencesUtil.REFIX_MUTE_ENTRY_STYLE);
        assertEquals("reply_long_click_menu", SharedPreferencesUtil.REPLY_LONG_CLICK_MENU);
        assertEquals("private_msg_legacy_layout", SharedPreferencesUtil.PRIVATE_MSG_LEGACY_LAYOUT);
        assertEquals("home_long_press_menu", SharedPreferencesUtil.HOME_LONG_PRESS_MENU);
    }

    @Test
    public void defaultsAreOff() {
        //四个开关都是「默认维持旧行为」，默认必须关/0
        assertEquals(0, SharedPreferencesUtil.getInt(SharedPreferencesUtil.REFIX_MUTE_ENTRY_STYLE, 0));
        assertFalse(SharedPreferencesUtil.getBoolean(SharedPreferencesUtil.REPLY_LONG_CLICK_MENU, false));
        assertFalse(SharedPreferencesUtil.getBoolean(SharedPreferencesUtil.PRIVATE_MSG_LEGACY_LAYOUT, false));
        assertFalse(SharedPreferencesUtil.getBoolean(SharedPreferencesUtil.HOME_LONG_PRESS_MENU, false));
    }

    @Test
    public void writtenValuesAreReadBack() {
        SharedPreferencesUtil.putInt(SharedPreferencesUtil.REFIX_MUTE_ENTRY_STYLE, 2);
        assertEquals(2, SharedPreferencesUtil.getInt(SharedPreferencesUtil.REFIX_MUTE_ENTRY_STYLE, 0));

        SharedPreferencesUtil.putBoolean(SharedPreferencesUtil.REPLY_LONG_CLICK_MENU, true);
        assertTrue(SharedPreferencesUtil.getBoolean(SharedPreferencesUtil.REPLY_LONG_CLICK_MENU, false));

        SharedPreferencesUtil.putBoolean(SharedPreferencesUtil.PRIVATE_MSG_LEGACY_LAYOUT, true);
        assertTrue(SharedPreferencesUtil.getBoolean(SharedPreferencesUtil.PRIVATE_MSG_LEGACY_LAYOUT, false));

        SharedPreferencesUtil.putBoolean(SharedPreferencesUtil.HOME_LONG_PRESS_MENU, true);
        assertTrue(SharedPreferencesUtil.getBoolean(SharedPreferencesUtil.HOME_LONG_PRESS_MENU, false));
    }

    // ---------- 第二层：设置项声明 + 消费点源码双引用 ----------

    @Test
    public void muteEntryStyleIsDeclaredAndConsumed() {
        assertDeclaredAndConsumed(
                "REFIX_MUTE_ENTRY_STYLE",
                "activity/settings/SettingTerminalPlayerActivity.java",
                "activity/video/info/VideoInfoFragment.java",
                "getInt(SharedPreferencesUtil.REFIX_MUTE_ENTRY_STYLE, 0)");
    }

    @Test
    public void replyLongClickMenuIsDeclaredAndConsumed() {
        assertDeclaredAndConsumed(
                "REPLY_LONG_CLICK_MENU",
                "activity/settings/SettingRepliesActivity.java",
                "adapter/ReplyAdapter.java",
                "getBoolean(SharedPreferencesUtil.REPLY_LONG_CLICK_MENU, false)");
    }

    @Test
    public void foldedReplyHintIsDeclaredAndConsumed() {
        assertDeclaredAndConsumed(
                "FOLDED_REPLY_HINT",
                "activity/settings/SettingRepliesActivity.java",
                "activity/reply/ReplyFragment.java",
                "getBoolean(SharedPreferencesUtil.FOLDED_REPLY_HINT, false)");
    }

    @Test
    public void privateMsgLegacyLayoutIsDeclaredAndConsumed() {
        assertDeclaredAndConsumed(
                "PRIVATE_MSG_LEGACY_LAYOUT",
                "activity/settings/SettingPrefActivity.java",
                "activity/message/PrivateMsgActivity.java",
                "getBoolean(SharedPreferencesUtil.PRIVATE_MSG_LEGACY_LAYOUT, false)");
    }

    @Test
    public void homeLongPressMenuIsDeclaredAndConsumed() {
        assertDeclaredAndConsumed(
                "HOME_LONG_PRESS_MENU",
                "activity/settings/SettingPrefActivity.java",
                "activity/video/info/VideoInfoActivity.java",
                "getBoolean(SharedPreferencesUtil.HOME_LONG_PRESS_MENU, false)");
    }

    @Test
    public void systemNotificationIsDeclaredAndConsumed() {
        assertDeclaredAndConsumed(
                "REFIX_NOTIFY_ENABLE",
                "activity/settings/NotificationBackgroundSettingsActivity.java",
                "util/NotifyHelper.java",
                "getBoolean(SharedPreferencesUtil.REFIX_NOTIFY_ENABLE, false)");
    }

    private static void assertDeclaredAndConsumed(String key, String settingRel,
                                                  String consumerRel, String readExpr) {
        String setting = readSource(settingRel);
        String consumer = readSource(consumerRel);
        String ref = "SharedPreferencesUtil." + key;

        assertTrue("设置项未引用 " + ref + "：" + settingRel, setting.contains(ref));
        assertTrue("消费点未引用 " + ref + "：" + consumerRel, consumer.contains(ref));
        assertTrue("消费点 " + consumerRel + " 的读取默认值与设置项不一致，应为：" + readExpr,
                consumer.contains(readExpr));
    }

    private static String readSource(String relPath) {
        String full = "src/main/java/com/RobinNotBad/BiliClient/" + relPath;
        //从 user.dir 逐级向上找仓库根（根下同时存在 app/src/main/java 与 settings.gradle）。
        //不再假定工作目录恰好是仓库根：CI 换 shell、Gradle 改 workingDir 或改成子目录调用都能命中。
        File dir = new File(System.getProperty("user.dir", ".")).getAbsoluteFile();
        for (int up = 0; up < 6 && dir != null; up++) {
            File direct = new File(dir, full);
            File underApp = new File(dir, "app/" + full);
            File found = direct.isFile() ? direct : (underApp.isFile() ? underApp : null);
            if (found != null) {
                try {
                    return new String(Files.readAllBytes(found.toPath()), StandardCharsets.UTF_8);
                } catch (Exception e) {
                    fail("读取源码失败：" + found + " -> " + e);
                }
            }
            dir = dir.getParentFile();
        }
        fail("找不到源码文件：" + relPath + "，user.dir=" + System.getProperty("user.dir"));
        return "";
    }
}
