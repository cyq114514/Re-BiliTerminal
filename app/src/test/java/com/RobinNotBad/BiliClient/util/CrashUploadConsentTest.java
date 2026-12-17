package com.RobinNotBad.BiliClient.util;

import android.app.Application;
import android.content.Context;
import android.content.SharedPreferences;
import androidx.test.core.app.ApplicationProvider;
import org.json.JSONObject;
import org.junit.After;
import org.junit.Before;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.annotation.Config;
import static org.junit.Assert.*;

/**
 * The production consent opt-in tests do not apply to this experimental build.
 * Exercise a stricter invariant: no upload path exists even with prior opt-in.
 */
@RunWith(RobolectricTestRunner.class)
@Config(application = Application.class)
public class CrashUploadConsentTest {
    private SharedPreferences previous, prefs;
    @Before public void setUp() {
        Context app = ApplicationProvider.getApplicationContext();
        previous = SharedPreferencesUtil.sharedPreferences;
        prefs = app.getSharedPreferences("classic-opt-out", Context.MODE_PRIVATE);
        prefs.edit().clear().commit();
        SharedPreferencesUtil.sharedPreferences = prefs;
    }
    @After public void tearDown() { SharedPreferencesUtil.sharedPreferences = previous; }

    private void assertLocalOnly() {
        assertFalse(CrashReportUtil.isEnabled());
        assertFalse(CrashReportUtil.isUsageStatsEnabled());
        for (Class<?> removed : new Class<?>[]{CrashUploader.class, LaunchPing.class}) {
            assertEquals(0, removed.getDeclaredFields().length);
            assertEquals(0, removed.getDeclaredMethods().length);
        }
    }
    @Test public void freshInstallationIsLocalOnly() { assertLocalOnly(); }
    @Test public void legacyAndCurrentOptInBothRemainLocalOnly() {
        prefs.edit().putBoolean("crash_report_enable", true).putBoolean("crash_report_notice_121", true)
            .putBoolean("usage_stats_enable", true).putBoolean(SharedPreferencesUtil.CRASH_REPORT_ENABLE, true)
            .putBoolean(SharedPreferencesUtil.USAGE_STATS_ENABLE, true).commit();
        assertLocalOnly();
    }
    @Test public void settingsImportAndMalformedPreferenceCannotAuthorizeAnySender() throws Exception {
        JSONObject backup = new JSONObject().put(SharedPreferencesUtil.CRASH_REPORT_ENABLE, true)
                .put(SharedPreferencesUtil.USAGE_STATS_ENABLE, true)
                .put(CrashReportUtil.KEY_NOTICE_SHOWN, true);
        assertEquals(0, SettingsBackupUtil.importFromJson(backup.toString()));
        assertFalse(prefs.contains(CrashReportUtil.KEY_NOTICE_SHOWN));
        prefs.edit().putString(SharedPreferencesUtil.CRASH_REPORT_ENABLE, "true").commit();
        assertLocalOnly();
    }
}
