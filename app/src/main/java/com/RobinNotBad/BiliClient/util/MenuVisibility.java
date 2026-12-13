package com.RobinNotBad.BiliClient.util;

/** Menu visibility is stored by stable destination key, not the displayed title or order. */
public final class MenuVisibility {
    public static final String KEY_SHOW_MORE = "menu_show_hidden_entries";

    private MenuVisibility() {}

    public static boolean fixed(String key) {
        return "recommend".equals(key) || "search".equals(key)
                || "local".equals(key) || "settings".equals(key);
    }

    public static boolean allowed(String key, boolean signedIn) {
        return signedIn || !("dynamic".equals(key) || "myspace".equals(key) || "message".equals(key));
    }

    public static boolean defaultEnabled(String key) {
        return !("precious".equals(key) || "ranking".equals(key)
                || "live".equals(key) || "timeline".equals(key));
    }

    public static boolean enabled(String key) {
        // Preserve existing menu_bangumi/menu_live/etc. without migrating or overriding them.
        return fixed(key) || SharedPreferencesUtil.getBoolean("menu_" + key, defaultEnabled(key));
    }

    public static void setEnabled(String key, boolean enabled) {
        if (!fixed(key)) SharedPreferencesUtil.putBoolean("menu_" + key, enabled);
    }
}
