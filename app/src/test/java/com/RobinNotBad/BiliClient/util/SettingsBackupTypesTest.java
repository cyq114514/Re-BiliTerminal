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
}
