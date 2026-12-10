package com.RobinNotBad.BiliClient.util;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertTrue;

import android.content.Context;
import android.content.SharedPreferences;

import androidx.test.core.app.ApplicationProvider;

import org.junit.Before;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.annotation.Config;

import java.io.File;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;

/**
 * 测30：导入设置后再也打不开软件的回归。
 *
 * <p>根因：org.json 解析数字只给 Integer/Double，Float 整数值（如 dpi=1.0f）被还原成 Integer，
 * Application 启动读 getFloat("dpi") 时 ClassCastException。这里钉死三道防线：
 * 导出记类型、导入按类型恢复、启动自愈已损坏的安装。
 */
@RunWith(RobolectricTestRunner.class)
@Config(sdk = 33)
public class SettingsBackupTypesTest {

    private Context ctx;
    private SharedPreferences sp;

    @Before
    public void setUp() {
        ctx = ApplicationProvider.getApplicationContext();
        sp = ctx.getSharedPreferences("default", Context.MODE_PRIVATE);
        sp.edit().clear().commit();
        SharedPreferencesUtil.sharedPreferences = sp;
    }

    @Test
    public void exportRecordsTypesAndImportRestoresThem() throws Exception {
        sp.edit()
                .putFloat("dpi", 1.0f)
                .putLong("dynamic_update_baseline", 0L)
                .putString("cookies", "secret-must-not-export")
                .putBoolean("snackbar_enable", true)
                .commit();

        File out = SettingsBackupUtil.exportToFile(ctx, false);
        assertNotNull("导出应成功", out);
        String json = new String(Files.readAllBytes(out.toPath()), StandardCharsets.UTF_8);
        assertTrue("备份应含类型元数据", json.contains("_types"));
        assertTrue("dpi 应标记为 float", json.contains("\"dpi\": \"f\""));
        assertTrue("Long 键应标记为 long", json.contains("\"dynamic_update_baseline\": \"l\""));
        assertFalse("敏感键默认不导出", json.contains("secret-must-not-export"));

        //模拟导出文件被 org.json 读回：数字全部退化成 Integer/Double
        sp.edit().clear().commit();
        assertTrue(SettingsBackupUtil.importFromJson(json) > 0);
        assertTrue("dpi 必须仍是 Float", sp.getAll().get("dpi") instanceof Float);
        assertTrue("Long 键必须仍是 Long", sp.getAll().get("dynamic_update_baseline") instanceof Long);
        assertEquals(1.0f, SharedPreferencesUtil.getFloat("dpi", 2f), 0.0001f);
        assertEquals(0L, SharedPreferencesUtil.getLong("dynamic_update_baseline", -1L));
    }

    @Test
    public void repairTypesFixesAlreadyDamagedInstallation() {
        //模拟用户已经导入过旧备份：dpi / baseline 都被写成了 Integer
        sp.edit().putInt("dpi", 1).putInt("dynamic_update_baseline", 0).commit();
        SettingsBackupUtil.repairTypes(sp);
        assertTrue("自愈后 dpi 应为 Float", sp.getAll().get("dpi") instanceof Float);
        assertTrue("自愈后 baseline 应为 Long", sp.getAll().get("dynamic_update_baseline") instanceof Long);
        assertEquals(1.0f, SharedPreferencesUtil.getFloat("dpi", 2f), 0.0001f);
        assertEquals(0L, SharedPreferencesUtil.getLong("dynamic_update_baseline", -1L));
    }

    @Test
    public void numericGettersSurviveWrongStoredType() {
        sp.edit().putInt("player_volume_gain", 100).commit();
        assertEquals(100f, SharedPreferencesUtil.getFloat("player_volume_gain", 1f), 0.0001f);
        sp.edit().putInt("current_account_mid", 0).commit();
        assertEquals(0L, SharedPreferencesUtil.getLong("current_account_mid", -1L));
    }

    @Test
    public void importSkipsKeysWithNoCounterpart() throws Exception {
        //混合备份：有效键 + 当前版本已删除的废弃键 + 陌生键 + 动态前缀键
        org.json.JSONObject root = new org.json.JSONObject();
        root.put("dpi", 1.0f);                       //有效
        root.put("snackbar_enable", true);           //有效
        root.put("current_account_mid", 123L);       //有效（定义在别的类常量里）
        root.put("bangumi_follow_12345", true);      //有效（动态前缀）
        root.put("obsolete_setting_from_v1", "x");   //废弃键：无对应项
        root.put("some_foreign_app_key", 42);        //陌生键：无对应项
        String json = root.toString();

        int[] skipped = new int[1];
        int imported = SettingsBackupUtil.importFromJson(json, skipped);

        assertEquals(2, skipped[0]);                  //两个无对应项被跳过
        assertEquals(4, imported);                    //4 个有效键导入
        assertTrue(sp.contains("dpi"));
        assertTrue(sp.contains("current_account_mid"));
        assertTrue(sp.contains("bangumi_follow_12345"));
        assertFalse("废弃键不应写入", sp.contains("obsolete_setting_from_v1"));
        assertFalse("陌生键不应写入", sp.contains("some_foreign_app_key"));
    }

    @Test
    public void validKeyRegistryCoversRealSettings() throws Exception {
        //钉死：当前版本真实设置键都在白名单内，避免新增设置项后导入被误跳过
        org.json.JSONObject root = new org.json.JSONObject();
        String[] realKeys = {"dpi", "player_qookie_global_enable", "player_qookie_more_order",
                "private_msg_warn_enable", "audio_playback_speed", "ui_splashtext",
                "search_category_sort", "play_sentinel_start", "privacy_lock_enable",
                "theme_seed_color", "update_last_auto_check_ms", "seat_nonexistent"};
        for (String k : realKeys) root.put(k, 1);
        int[] skipped = new int[1];
        SettingsBackupUtil.importFromJson(root.toString(), skipped);
        //只有最后一个伪造键被跳过，其余 11 个真实键全部导入
        assertEquals("仅伪造键应被跳过，实际 " + skipped[0], 1, skipped[0]);
    }
}
