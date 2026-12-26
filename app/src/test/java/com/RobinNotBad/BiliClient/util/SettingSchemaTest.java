package com.RobinNotBad.BiliClient.util;

import android.app.Application;
import android.content.Context;
import android.content.SharedPreferences;

import com.RobinNotBad.BiliClient.source.SourceManager;
import com.RobinNotBad.BiliClient.source.SourcePreferenceStore;

import androidx.test.core.app.ApplicationProvider;

import org.junit.After;
import org.junit.Before;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.annotation.Config;

import java.util.Map;
import java.util.concurrent.atomic.AtomicInteger;

import static org.junit.Assert.*;

@RunWith(RobolectricTestRunner.class)
@Config(sdk = 33, application = Application.class)
public class SettingSchemaTest {
    private SharedPreferences prefs, previous;

    @Before public void setUp() {
        previous = SharedPreferencesUtil.sharedPreferences;
        Context context = ApplicationProvider.getApplicationContext();
        prefs = context.getSharedPreferences("settings-upgrade", Context.MODE_PRIVATE);
        prefs.edit().clear().commit();
        SharedPreferencesUtil.sharedPreferences = prefs;
    }

    @After public void tearDown() {
        SharedPreferencesUtil.sharedPreferences = previous;
    }

    @Test public void webpageParsingDefaultsOnWithoutOverwritingExplicitOptOut() {
        SourceManager sources = SourceManager.get();
        String key = SourcePreferenceStore.KEY_SNIFF;
        SettingsBackupUtil.repairTypes(prefs);
        assertTrue(sources.sniffEnabled());
        assertFalse(prefs.contains(key));
        sources.setSniffEnabled(false);
        SettingsBackupUtil.repairTypes(prefs);
        assertTrue(prefs.contains(key));
        assertFalse(sources.sniffEnabled());
        sources.setSniffEnabled(true);
        assertTrue(sources.sniffEnabled());
    }

    @Test public void absentDashIsNeverRestoredFromObsoleteFlag() {
        prefs.edit().putBoolean("player_dash", true).commit();
        SettingsBackupUtil.repairTypes(prefs);
        assertFalse(IjkBackend.dashEnabled());
        assertFalse(SharedPreferencesUtil.isSet(IjkBackend.DASH_KEY));
        assertFalse(SharedPreferencesUtil.isSet(IjkBackend.DASH_ENGINE_KEY));
        assertFalse(SharedPreferencesUtil.isSet("dpi"));
    }

    @Test public void legacyValuesConvergeAndSecondPassDoesNotWrite() {
        prefs.edit().putInt("dpi", 1).putInt(SharedPreferencesUtil.PLAYER_MUTE_MODE, 1)
                .putString("player_danmaku_max_visible", "-1")
                .putString(SharedPreferencesUtil.QUICK_SWIPE_ENABLE, "true")
                .putBoolean(SharedPreferencesUtil.QOOKIE_QUICK_ENABLE, false)
                .putBoolean(IjkBackend.DASH_KEY, true).putInt(IjkBackend.DASH_ENGINE_KEY, 0)
                .putBoolean("player_codec", false).putInt("play_qn_wifi", 120).commit();
        SettingsBackupUtil.repairTypes(prefs);
        SharedPreferencesUtil.migrateLegacyQuickPanel();
        assertFalse(prefs.getBoolean(SharedPreferencesUtil.QOOKIE_QUICK_ENABLE, true));
        assertFalse(prefs.getBoolean(SharedPreferencesUtil.PLAYER_MUTE_MODE, true));
        assertEquals(-1, prefs.getInt("player_danmaku_max_visible", 0));
        assertEquals(1f, prefs.getFloat("dpi", 0), 0);
        assertTrue(IjkBackend.dashEnabled());
        assertFalse(IjkBackend.useIndexedDash());
        assertFalse(prefs.getBoolean("player_codec", true));
        assertEquals(120, prefs.getInt("play_qn_wifi", -1));
        AtomicInteger changes = new AtomicInteger();
        Runnable stop = SharedPreferencesUtil.observe((p, k) -> changes.incrementAndGet());
        Map<String, ?> before = prefs.getAll();
        SettingsBackupUtil.repairTypes(prefs);
        SharedPreferencesUtil.migrateLegacyQuickPanel();
        assertEquals(before, prefs.getAll());
        assertEquals(0, changes.get());
        stop.run();
    }

    @Test public void rejectedValuesDoNotReplaceGoodOnesOrGrantConsent() {
        prefs.edit().putFloat("dpi", 1.8f).putInt("play_qn_wifi", 112)
                .putBoolean(SharedPreferencesUtil.CRASH_REPORT_ENABLE, false)
                .putBoolean(SharedPreferencesUtil.USAGE_STATS_ENABLE, false).commit();
        int[] skipped = {0};
        assertEquals(0, SettingsBackupUtil.importFromJson("{\"dpi\":0,\"play_qn_wifi\":34,"
                + "\"player_dash_manual_v2\":1,\"player_dash_core\":0.5,"
                + "\"usage_stats_enabled_v2\":true,\"crash_report_enabled_v2\":true}", skipped));
        assertEquals(6, skipped[0]);
        assertEquals(1.8f, prefs.getFloat("dpi", 0), 0);
        assertEquals(112, prefs.getInt("play_qn_wifi", -1));
        assertFalse(CrashReportUtil.isEnabled());
        assertFalse(CrashReportUtil.isUsageStatsEnabled());
        assertFalse(SharedPreferencesUtil.isSet(IjkBackend.DASH_KEY));
    }

    @Test public void importRestoresNetworkCacheAndEngineDespiteStaleHints() {
        assertEquals(7, SettingsBackupUtil.importFromJson("{\"_types\":{\"dpi\":\"i\",\"play_qn_mobile\":\"f\"},"
                + "\"dpi\":1.5,\"play_qn_mobile\":-1,\"quick_cache_quality\":6,"
                + "\"player_fixed_video_quality\":8,\"player_dash_manual_v2\":true,"
                + "\"player_dash_core\":0,\"player_qookie_more_show_cast\":false}"));
        SettingsBackupUtil.repairTypes(prefs);
        assertEquals(1.5f, prefs.getFloat("dpi", 0), 0);
        assertEquals(-1, prefs.getInt("play_qn_mobile", 0));
        assertEquals(6, prefs.getInt("quick_cache_quality", -1));
        assertEquals(120, FixedPlaybackQuality.savedQuality());
        assertTrue(IjkBackend.dashEnabled());
        assertFalse(IjkBackend.useIndexedDash());
        assertFalse(prefs.getBoolean("player_qookie_more_show_cast", true));
    }

    @Test public void legacyVisualBoundsAreReadWithoutBroadeningImportsOrWritingOnRead() {
        String radius = SharedPreferencesUtil.UI_CARD_RADIUS;
        String alpha = SharedPreferencesUtil.UI_PANEL_ALPHA;
        String stroke = SharedPreferencesUtil.UI_CARD_STROKE;
        String speed = SharedPreferencesUtil.UI_ANIM_SCALE;
        prefs.edit().putLong(radius, 999L).putInt(alpha, 125).putInt(stroke, -1)
                .putInt(speed, 225).commit();
        SettingsBackupUtil.repairTypes(prefs);
        assertEquals(24, SharedPreferencesUtil.getInt(radius, 10));
        assertEquals(100, SharedPreferencesUtil.getInt(alpha, 0));
        assertEquals(0, SharedPreferencesUtil.getInt(stroke, 100));
        assertEquals(225, SharedPreferencesUtil.getInt(speed, 100));
        assertEquals(999L, prefs.getLong(radius, 0));
        assertEquals(0, SettingsBackupUtil.importFromJson("{\"ui_card_radius\":999,\"ui_anim_scale\":225}"));
        assertEquals(225, prefs.getInt(speed, 0));
        prefs.edit().putFloat(radius, 15.5f).commit();
        assertEquals(10, SharedPreferencesUtil.getInt(radius, 10));
    }

    @Test public void malformedValuesFailClosedWithoutDestroyingEvidence() {
        prefs.edit().putFloat("dpi", Float.NaN).putString("player_codec", "bad")
                .putLong("play_qn", 4294967312L).putString("crash_report_enabled_v2", "true").commit();
        SettingsBackupUtil.repairTypes(prefs);
        assertEquals(1f, SharedPreferencesUtil.getFloat("dpi", 1f), 0);
        assertTrue(SharedPreferencesUtil.getBoolean("player_codec", true));
        assertEquals(64, SharedPreferencesUtil.getInt("play_qn", 64));
        assertFalse(CrashReportUtil.isEnabled());
        assertTrue(Float.isNaN(prefs.getFloat("dpi", 0)));
    }

    @Test public void wordByWordLyricSwitchDefaultsOnAndAppearsInAudioSection() {
        assertEquals("true", SettingSchema.defaultText(SharedPreferencesUtil.AUDIO_LYRIC_WORD_BY_WORD, "false"));
        assertEquals(Boolean.TRUE, SettingSchema.rule(SharedPreferencesUtil.AUDIO_LYRIC_WORD_BY_WORD).normalize(
                SharedPreferencesUtil.AUDIO_LYRIC_WORD_BY_WORD, true));
        assertFalse(SharedPreferencesUtil.isSet(SharedPreferencesUtil.AUDIO_LYRIC_WORD_BY_WORD));
        assertTrue(SharedPreferencesUtil.getBoolean(SharedPreferencesUtil.AUDIO_LYRIC_WORD_BY_WORD,
                SharedPreferencesUtil.AUDIO_LYRIC_WORD_BY_WORD_DEFAULT));

        java.util.List<com.RobinNotBad.BiliClient.model.SettingSection> sections =
                com.RobinNotBad.BiliClient.activity.settings.SettingTerminalPlayerActivity
                        .buildSections(ApplicationProvider.getApplicationContext());
        boolean inAudioSection = false;
        boolean foundSwitch = false;
        for (com.RobinNotBad.BiliClient.model.SettingSection section : sections) {
            if ("title".equals(section.type)) {
                inAudioSection = "音量与音频".equals(section.name);
            } else if (inAudioSection && SharedPreferencesUtil.AUDIO_LYRIC_WORD_BY_WORD.equals(section.id)) {
                foundSwitch = true;
                assertEquals("switch", section.type);
                assertEquals("true", section.defaultValue);
            }
        }
        assertTrue(foundSwitch);
    }
}
