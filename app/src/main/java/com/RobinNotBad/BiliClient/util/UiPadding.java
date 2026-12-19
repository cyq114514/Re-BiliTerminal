package com.RobinNotBad.BiliClient.util;

import android.content.SharedPreferences;

/** 原有两个 key 始终表示当前边距，另存开关另一侧的值。 */
public final class UiPadding {
    private static final String OTHER_H = "other_paddingH_percent";
    private static final String OTHER_V = "other_paddingV_percent";

    private UiPadding() {}

    public static void switchRound(boolean enabled, String horizontal, String vertical) {
        SharedPreferences prefs = SharedPreferencesUtil.getSharedPreferences();
        if (SharedPreferencesUtil.getBoolean(ScreenProfile.KEY_ROUND_ENABLED, false) == enabled) return;
        prefs.edit()
                .putInt(OTHER_H, parse(horizontal, SharedPreferencesUtil.getInt("paddingH_percent", 0)))
                .putInt(OTHER_V, parse(vertical, SharedPreferencesUtil.getInt("paddingV_percent", 0)))
                .putInt("paddingH_percent", SharedPreferencesUtil.getInt(OTHER_H, 0))
                .putInt("paddingV_percent", SharedPreferencesUtil.getInt(OTHER_V, 0))
                .putBoolean(ScreenProfile.KEY_ROUND_ENABLED, enabled)
                .apply();
    }

    private static int parse(String input, int fallback) {
        try {
            int value = Math.round(Float.parseFloat(input));
            return value >= 0 && value <= 30 ? value : fallback;
        } catch (NumberFormatException ignored) {
            return fallback;
        }
    }

    /** Restore only the active margins. The other layout's saved values stay intact. */
    public static int restoreCurrentDefaults() {
        int value = 0;
        SharedPreferencesUtil.getSharedPreferences().edit()
                .putInt("paddingH_percent", value)
                .putInt("paddingV_percent", value)
                .apply();
        return value;
    }

    public static void reset() {
        SharedPreferencesUtil.getSharedPreferences().edit()
                .remove(OTHER_H).remove(OTHER_V)
                .putInt("paddingH_percent", 0).putInt("paddingV_percent", 0)
                .putBoolean(ScreenProfile.KEY_ROUND_ENABLED, false).apply();
    }
}
