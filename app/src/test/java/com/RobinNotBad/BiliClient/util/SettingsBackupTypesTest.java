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

    @Test public void homeOrderBackupIsBoundedStringOnlyAndNeverUsedAsAnIntent() throws Exception {
        String key = SharedPreferencesUtil.SETTINGS_HOME_LAYOUT;
        String value = "v1;homeGroupAppearance:audioSetting;homeGroupPlayback:playerSetting";
        sp.edit().putString(key, value).commit();
        File file = SettingsBackupUtil.exportToFile(ctx, false);
        assertNotNull(file);
        String json = new String(Files.readAllBytes(file.toPath()), StandardCharsets.UTF_8);
        sp.edit().remove(key).commit();
        assertEquals(1, SettingsBackupUtil.importFromJson(json));
        assertEquals(value, sp.getString(key, null));
        for (Object invalid : new Object[]{true, 123, "other", "v1;g:https://example.invalid"}) {
            assertEquals(0, SettingsBackupUtil.importFromJson(new org.json.JSONObject().put(key, invalid).toString()));
            assertEquals(value, sp.getString(key, null));
        }
    }

    @Test
    public void commentLoadedCountIsOptInAndKeepsItsBooleanThroughBackup() throws Exception {
        String key = SharedPreferencesUtil.FOLDED_REPLY_HINT;
        assertFalse(sp.contains(key));
        assertEquals("false", SettingSchema.defaultText(key, "true"));
        assertEquals(1, SettingsBackupUtil.importFromJson("{\"folded_reply_hint\":true}"));
        assertTrue(sp.getBoolean(key, false));
        File exported = SettingsBackupUtil.exportToFile(ctx, false);
        assertNotNull(exported);
        String json = new String(Files.readAllBytes(exported.toPath()), StandardCharsets.UTF_8);
        sp.edit().remove(key).commit();
        assertEquals(1, SettingsBackupUtil.importFromJson(json));
        assertTrue(sp.getBoolean(key, false));
        assertEquals(1, SettingsBackupUtil.importFromJson("{\"folded_reply_hint\":false}"));
        assertFalse(sp.getBoolean(key, true));
    }

    @Test
    public void roundMoreOrdersAreIndependentReadOnlyAndStringBacked() throws Exception {
        PlayerMoreOrder.Target audio = PlayerMoreOrder.Target.AUDIO, music = PlayerMoreOrder.Target.MUSIC;
        assertEquals("", PlayerMoreOrder.stored(audio));
        assertFalse(sp.contains(audio.key));
        sp.edit().putInt(audio.key, 12).commit();
        assertEquals("", PlayerMoreOrder.stored(audio));
        assertEquals(12, sp.getInt(audio.key, 0));
        assertEquals(2, SettingsBackupUtil.importFromJson(
                "{\"player_audio_more_order\":\"queue,lyric_page\",\"player_music_more_order\":\"gain,play_mode\"}"));
        assertEquals("queue,lyric_page", PlayerMoreOrder.stored(audio));
        assertEquals("gain,play_mode", PlayerMoreOrder.stored(music));
        File file = SettingsBackupUtil.exportToFile(ctx, false);
        assertNotNull(file);
        String json = new String(Files.readAllBytes(file.toPath()), StandardCharsets.UTF_8);
        sp.edit().remove(audio.key).remove(music.key).commit();
        assertEquals(2, SettingsBackupUtil.importFromJson(json));
        assertEquals("queue,lyric_page", PlayerMoreOrder.stored(audio));
        assertEquals("gain,play_mode", PlayerMoreOrder.stored(music));
        assertEquals(0, SettingsBackupUtil.importFromJson("{\"player_audio_more_order\":false,\"player_music_more_order\":12}"));
        assertEquals("queue,lyric_page", PlayerMoreOrder.stored(audio));
        assertEquals("gain,play_mode", PlayerMoreOrder.stored(music));
    }

    @Test
    public void legacyCommentRouteIsSeparatelyOptInAndBackedUpWithoutResettingExistingHint() throws Exception {
        final String legacy = "reply_legacy_paging", hint = SharedPreferencesUtil.FOLDED_REPLY_HINT;
        sp.edit().putBoolean(hint, true).commit();
        assertFalse(sp.contains(legacy));
        assertEquals("false", SettingSchema.defaultText(legacy, "true"));
        assertEquals(1, SettingsBackupUtil.importFromJson("{\"reply_legacy_paging\":true}"));
        assertTrue(sp.getBoolean(hint, false));
        assertTrue(sp.getBoolean(legacy, false));
        File exported = SettingsBackupUtil.exportToFile(ctx, false);
        assertNotNull(exported);
        String json = new String(Files.readAllBytes(exported.toPath()), StandardCharsets.UTF_8);
        sp.edit().remove(legacy).commit();
        assertEquals(2, SettingsBackupUtil.importFromJson(json));
        assertTrue(sp.getBoolean(legacy, false));
        assertTrue(sp.getBoolean(hint, false));
        assertEquals(1, SettingsBackupUtil.importFromJson("{\"reply_legacy_paging\":false}"));
        assertFalse(sp.getBoolean(legacy, true));
        assertTrue(sp.getBoolean(hint, false));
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
    public void legacyRotaryRestoreUsesOnlyImportedKeysAndIsIdempotent() {
        sp.edit().putInt(SharedPreferencesUtil.ROTARY_SENSITIVITY, 80)
                .putFloat("ui_rotatory_recycler", 2f).commit();
        assertEquals(1, SettingsBackupUtil.importFromJson(
                "{\"ui_rotatory_scroll\":1.2}"));
        assertEquals(120, RotaryScrollHelper.sensitivityPercent());
        assertEquals(1, SettingsBackupUtil.importFromJson(
                "{\"ui_rotatory_scroll\":1.2}"));
        assertEquals(120, RotaryScrollHelper.sensitivityPercent());
    }

    @Test
    public void legacyRotaryRestoreUsesRecyclerThenPageAndClamps() {
        assertEquals(2, SettingsBackupUtil.importFromJson(
                "{\"ui_rotatory_scroll\":0.75,\"ui_rotatory_recycler\":2}"));
        assertEquals(150, RotaryScrollHelper.sensitivityPercent());
        assertEquals(2, SettingsBackupUtil.importFromJson(
                "{\"ui_rotatory_recycler\":0,\"ui_rotatory_scroll\":0.75}"));
        assertEquals(75, RotaryScrollHelper.sensitivityPercent());
        assertEquals(1, SettingsBackupUtil.importFromJson(
                "{\"ui_rotatory_recycler\":\"NaN\",\"ui_rotatory_scroll\":0.25}"));
        assertEquals(50, RotaryScrollHelper.sensitivityPercent());
    }

    @Test
    public void rotaryRestoreKeepsLegacyClampAndIndependentTierValues() throws Exception {
        // Import validation remains strict, while already-stored legacy values retain the old clamp.
        assertEquals(1, SettingsBackupUtil.importFromJson("{\"ui_rotatory_sensitivity\":85}"));
        assertEquals(0, SettingsBackupUtil.importFromJson("{\"ui_rotatory_sensitivity\":25}"));
        assertEquals(85, sp.getInt(SharedPreferencesUtil.ROTARY_SENSITIVITY, 0));
        sp.edit().putInt(SharedPreferencesUtil.ROTARY_SENSITIVITY, 25).commit();
        for (RotaryScrollHelper.RotaryPage page : RotaryScrollHelper.RotaryPage.values()) {
            assertEquals(50, RotaryScrollHelper.sensitivityPercent(page));
        }
        assertEquals(25, sp.getInt(SharedPreferencesUtil.ROTARY_SENSITIVITY, 0));
        // Migrated float backups write an in-range legacy fallback, including the former low bound.
        assertEquals(1, SettingsBackupUtil.importFromJson("{\"ui_rotatory_scroll\":0.25}"));
        assertEquals(50, sp.getInt(SharedPreferencesUtil.ROTARY_SENSITIVITY, 0));
        assertEquals(0, SettingsBackupUtil.importFromJson("{\"ui_rotatory_sensitivity_detail\":5,"
                + "\"ui_rotatory_sensitivity_general\":999}"));
        assertEquals(3, SettingsBackupUtil.importFromJson("{\"ui_rotatory_sensitivity_detail\":10,"
                + "\"ui_rotatory_sensitivity_comment\":75,\"ui_rotatory_sensitivity_general\":150}"));
        assertEquals(10, RotaryScrollHelper.sensitivityPercent(RotaryScrollHelper.RotaryPage.DETAIL));
        assertEquals(75, RotaryScrollHelper.sensitivityPercent(RotaryScrollHelper.RotaryPage.COMMENT));
        assertEquals(150, RotaryScrollHelper.sensitivityPercent());
        File exported = SettingsBackupUtil.exportToFile(ctx, false);
        assertNotNull(exported);
        String json = new String(Files.readAllBytes(exported.toPath()), StandardCharsets.UTF_8);
        sp.edit().clear().commit();
        assertEquals(5, SettingsBackupUtil.importFromJson(json));
        assertEquals(50, sp.getInt(SharedPreferencesUtil.ROTARY_SENSITIVITY, 0));
        assertEquals(10, RotaryScrollHelper.sensitivityPercent(RotaryScrollHelper.RotaryPage.DETAIL));
        assertEquals(75, RotaryScrollHelper.sensitivityPercent(RotaryScrollHelper.RotaryPage.COMMENT));
        assertEquals(150, RotaryScrollHelper.sensitivityPercent());
        // An old partial backup only changes the fallback for tiers without an explicit key.
        assertEquals(1, SettingsBackupUtil.importFromJson("{\"ui_rotatory_scroll\":0.25}"));
        assertEquals(10, RotaryScrollHelper.sensitivityPercent(RotaryScrollHelper.RotaryPage.DETAIL));
        assertEquals(50, sp.getInt(SharedPreferencesUtil.ROTARY_SENSITIVITY, 0));
    }

    @Test
    public void legacyRotaryRestoreDoesNotReplaceExplicitModernKey() {
        assertEquals(3, SettingsBackupUtil.importFromJson(
                "{\"ui_rotatory_sensitivity\":85,\"ui_rotatory_recycler\":1.2,\"ui_rotatory_scroll\":1.5}"));
        assertEquals(85, RotaryScrollHelper.sensitivityPercent());
        assertEquals(1, SettingsBackupUtil.importFromJson(
                "{\"ui_rotatory_recycler\":1.2,\"ui_rotatory_sensitivity\":\"invalid\"}"));
        assertEquals(85, RotaryScrollHelper.sensitivityPercent());
    }

    @Test
    public void absentOrUnusableLegacyRotarySettingsKeepCurrentChoice() {
        sp.edit().putInt(SharedPreferencesUtil.ROTARY_SENSITIVITY, 90).commit();
        assertEquals(1, SettingsBackupUtil.importFromJson(
                "{\"ui_rotatory_recycler\":0,\"ui_rotatory_scroll\":21}"));
        assertEquals(90, RotaryScrollHelper.sensitivityPercent());
        assertEquals(1, SettingsBackupUtil.importFromJson(
                "{\"snackbar_enable\":true}"));
        assertEquals(90, RotaryScrollHelper.sensitivityPercent());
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
    public void defaultExportExcludesAllCredentialKeysButKeepsThemWhenAsked() throws Exception {
        //审查 P1：UI 承诺"默认导出不含登录 Cookie"。以下键全是凭据/账号身份/设备指纹，
        //默认导出必须全部排除；只有显式 includeCookie=true 才写入供换机迁移。
        //本清单独立于实现的 SENSITIVE_KEYS 硬编码，防止实现被误删某个键时测试仍通过。
        String[] credentialKeys = {
                "cookies", "mid", "csrf", "access_key", "refresh_token", "cookie_refresh",
                "account_list", "current_account_mid", "bili_ticket", "bili_ticket_expires",
                "dev_catgirl_apikey",
                "privacy_lock_password_hash", "rb_token", "rb_tid", "rb_device",
                "home_app_recommend_access_key", "home_app_recommend_sign", "wbi_mixin_key",
                "_uuid", "buvid3", "buvid4", "buvid_fp", "b_lsid", "b_nut", "app_buvid"
        };
        SharedPreferences.Editor ed = sp.edit();
        for (String k : credentialKeys) ed.putString(k, "SHOULD_NOT_EXPORT_" + k);
        ed.putString("theme_seed_color", "KEEP_ME").commit();

        File def = SettingsBackupUtil.exportToFile(ctx, false);
        assertNotNull("默认导出应成功", def);
        String defJson = new String(Files.readAllBytes(def.toPath()), StandardCharsets.UTF_8);
        assertTrue("普通设置项应被导出", defJson.contains("KEEP_ME"));
        for (String k : credentialKeys)
            assertFalse("默认导出不应包含凭据键 " + k, defJson.contains("SHOULD_NOT_EXPORT_" + k));

        File full = SettingsBackupUtil.exportToFile(ctx, true);
        assertNotNull("含 Cookie 导出应成功", full);
        String fullJson = new String(Files.readAllBytes(full.toPath()), StandardCharsets.UTF_8);
        for (String k : credentialKeys)
            assertTrue("含 Cookie 导出应保留凭据键 " + k, fullJson.contains("SHOULD_NOT_EXPORT_" + k));

        sp.edit().clear().commit();
        assertEquals(credentialKeys.length + 1, SettingsBackupUtil.importFromJson(fullJson));
        for (String k : credentialKeys)
            assertEquals("SHOULD_NOT_EXPORT_" + k, sp.getString(k, null));
    }

    @Test
    public void hiwearSessionAndTrustDoNotTravelInEitherBackupMode() throws Exception {
        File store = new File(ctx.getNoBackupFilesDir(),"hiwear/session-v1");
        assertTrue(store.getParentFile().isDirectory() || store.getParentFile().mkdirs());
        Files.write(store.toPath(),"LOCAL_ONLY_FIXTURE".getBytes(StandardCharsets.UTF_8));
        final String[] local = {"hiwear_login_cookies", "hiwear_login_username",
                "hiwear_login_user_id", "hiwear_login_icon_url", "hiwear_login_display_text", "hiwear_login_post_count",
                "hiwear_login_registration_time", "hiwear_login_trophy_points", "hiwear_login_prompt_shown"};
        for (String key : local) sp.edit().putString(key, "PRIVATE_FIXTURE_" + key).commit();
        sp.edit().putString("theme_seed_color", "KEEP").commit();
        for (boolean full : new boolean[]{false, true}) {
            File file = SettingsBackupUtil.exportToFile(ctx, full);
            assertNotNull(file);
            String raw = new String(Files.readAllBytes(file.toPath()), StandardCharsets.UTF_8);
            org.json.JSONObject exported = new org.json.JSONObject(raw);
            assertEquals("KEEP", exported.getString("theme_seed_color"));
            assertFalse(raw.contains("LOCAL_ONLY_FIXTURE"));
            for (String key : local) {
                assertFalse(exported.has(key));
                assertFalse(exported.getJSONObject("_types").has(key));
                assertFalse(raw.contains("PRIVATE_FIXTURE_" + key));
            }
        }
        // A prior preview backup must not install/replace a local account or trust state.
        org.json.JSONObject incoming = new org.json.JSONObject();
        org.json.JSONObject types = new org.json.JSONObject();
        for (String key : local) { incoming.put(key, "IMPORTED"); types.put(key, "s"); }
        types.put("hiwear_login_future_device_key", "s"); // metadata-only
        incoming.put("_types", types);
        incoming.put("snackbar_enable", true);
        int[] skipped = new int[1];
        assertEquals(1, SettingsBackupUtil.importFromJson(incoming.toString(), skipped));
        assertEquals(local.length, skipped[0]);
        for (String key : local) assertEquals("PRIVATE_FIXTURE_" + key, sp.getString(key, null));
        assertFalse(sp.getString("__backup_types", "").contains("hiwear_login_"));
        assertEquals("LOCAL_ONLY_FIXTURE",new String(Files.readAllBytes(store.toPath()),StandardCharsets.UTF_8));
        assertTrue(sp.getBoolean("snackbar_enable", false));
        // Older/corrupt backups can have no usable type map; no form may restore HiWear.
        for (Object malformed : new Object[]{"hiwear_login_cookies", new org.json.JSONArray().put("hiwear_login_username")}) {
            incoming.put("_types", malformed);
            assertEquals(1,SettingsBackupUtil.importFromJson(incoming.toString(),skipped));
            assertEquals(local.length,skipped[0]);
            assertFalse(sp.contains("__backup_types"));
            for(String key:local)assertEquals("PRIVATE_FIXTURE_"+key,sp.getString(key,null));
            assertEquals("LOCAL_ONLY_FIXTURE",new String(Files.readAllBytes(store.toPath()),StandardCharsets.UTF_8));
        }
    }

    @Test
    public void accountCredentialsRoundTripOnlyInAnExplicitFullBackup() throws Exception {
        AppAuthStore.save(1001L, "test-access-a", "test-refresh-a");
        AppAuthStore.save(1002L, "test-access-b", "test-refresh-b");

        File safe = SettingsBackupUtil.exportToFile(ctx, false);
        assertNotNull(safe);
        String safeJson = new String(Files.readAllBytes(safe.toPath()), StandardCharsets.UTF_8);
        assertFalse(safeJson.contains("app_access_key_"));
        assertFalse(safeJson.contains("app_refresh_token_"));

        File full = SettingsBackupUtil.exportToFile(ctx, true);
        assertNotNull(full);
        String fullJson = new String(Files.readAllBytes(full.toPath()), StandardCharsets.UTF_8);
        sp.edit().clear().commit();
        int[] skipped = new int[1];
        assertEquals(4, SettingsBackupUtil.importFromJson(fullJson, skipped));
        assertEquals(0, skipped[0]);
        assertEquals("test-access-a", AppAuthStore.getAccessKey(1001L));
        assertEquals("test-refresh-a", AppAuthStore.getRefreshToken(1001L));
        assertEquals("test-access-b", AppAuthStore.getAccessKey(1002L));
        assertEquals("test-refresh-b", AppAuthStore.getRefreshToken(1002L));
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

    @Test
    public void upstreamShortVideoFeedKeyIsAcceptedByBackup() {
        //上游 ea8ab4cc 新增的 SP 键：PR 合并到上游后，其 SharedPreferencesUtil 会有这个常量，
        //护栏 everySpKeyConstantIsAcceptedByBackup 要求它在白名单内，否则换机备份丢失该设置、CI 变红。
        assertTrue("上游短视频首页推荐开关应在备份白名单",
                SettingsBackupUtil.isValidKey("short_video_home_feed"));
    }

    @Test
    public void everySpKeyConstantIsAcceptedByBackup() throws Exception {
        //测52 护栏：SharedPreferencesUtil 里每个 public static final String 常量的「值」都必须是
        //备份导入认可的有效键。新增设置项若忘记登记白名单/前缀/敏感表，这条测试立即变红。
        //排除：SPLASH_TEXT_DEFAULT 是默认值文案而非 SP key。
        java.util.List<String> missing = new java.util.ArrayList<>();
        for (java.lang.reflect.Field f : SharedPreferencesUtil.class.getFields()) {
            if (f.getType() != String.class) continue;
            if (!java.lang.reflect.Modifier.isStatic(f.getModifiers())
                    || !java.lang.reflect.Modifier.isFinal(f.getModifiers())) continue;
            if ("SPLASH_TEXT_DEFAULT".equals(f.getName())) continue;
            String key = (String) f.get(null);
            if (key == null) continue;
            //设备同意类键（崩溃上报/使用统计）出于隐私不随备份迁移，isValidKey 会主动排除它们，
            //与生产逻辑同源跳过，否则上游新增同意键会让这条护栏误报。
            if (CrashReportUtil.isDeviceConsentKey(key)) continue;
            if (!SettingsBackupUtil.isValidKey(key)) missing.add(f.getName() + "=" + key);
        }
        assertTrue("以下 SP 常量未进备份白名单，恢复备份会丢失：" + missing, missing.isEmpty());
    }
}
