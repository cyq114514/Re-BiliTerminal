package com.RobinNotBad.BiliClient.util;

import android.content.Context;
import android.content.SharedPreferences;
import android.os.Handler;
import android.os.Looper;

/** Only the user-triggered LOCAL crash test remains in this isolated experiment. */
public final class CrashReportUtil {
    private CrashReportUtil() {}
    public static final String KEY_DEBUG_CRASH = "debug_crash_test";
    static final String KEY_NOTICE_SHOWN = "crash_report_opt_in_asked";
    private static SharedPreferences.OnSharedPreferenceChangeListener listener;

    public static boolean isEnabled() { return false; }
    static boolean isUsageStatsEnabled() { return false; }
    static boolean isDeviceConsentKey(String key) {
        return SharedPreferencesUtil.CRASH_REPORT_ENABLE.equals(key)
                || SharedPreferencesUtil.USAGE_STATS_ENABLE.equals(key)
                || SharedPreferencesUtil.LEGACY_CRASH_REPORT_ENABLE.equals(key)
                || "usage_stats_enable".equals(key) || "crash_report_notice_121".equals(key)
                || KEY_DEBUG_CRASH.equals(key) || KEY_NOTICE_SHOWN.equals(key);
    }
    public static void registerPreferenceListener(Context context) {
        SharedPreferences preferences = SharedPreferencesUtil.getSharedPreferences();
        if (listener != null || preferences == null) return;
        listener = (values, key) -> {
            if (KEY_DEBUG_CRASH.equals(key) && values.getBoolean(key, false)) {
                SharedPreferencesUtil.putBoolean(KEY_DEBUG_CRASH, false);
                new Handler(Looper.getMainLooper()).postDelayed(() -> {
                    throw new RuntimeException("Classic Lab local crash test");
                }, 800);
            }
        };
        preferences.registerOnSharedPreferenceChangeListener(listener);
    }
}
