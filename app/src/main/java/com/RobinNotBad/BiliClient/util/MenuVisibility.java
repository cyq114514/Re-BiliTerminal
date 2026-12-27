package com.RobinNotBad.BiliClient.util;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collection;
import java.util.Collections;
import java.util.LinkedHashSet;
import java.util.List;

/** Menu visibility is stored by stable destination key, not the displayed title or order. */
public final class MenuVisibility {
    public static final String KEY_SHOW_MORE = "menu_show_hidden_entries";

    public static final String LAUNCH_MENU = "__launch_menu__";
    public static final String LAUNCH_FOLLOW_ORDER = "";

    // Stored value = this index. Never reorder/remove 0–16; only append future destinations.
    private static final List<String> LAUNCH_KEYS = Collections.unmodifiableList(Arrays.asList(
            LAUNCH_FOLLOW_ORDER, "recommend", "bangumi", "short_video", "popular", "hotsearch",
            "precious", "ranking", "live", "timeline", "search", "dynamic", "myspace", "message",
            "local", "settings", LAUNCH_MENU, "movie", "follow_videos", "music", "announcement"));

    private MenuVisibility() {}

    public static List<String> launchKeys() {
        return LAUNCH_KEYS;
    }

    public static int launchId(String key) {
        return LAUNCH_KEYS.indexOf(key);
    }

    public static String launchKey(int id) {
        return id >= 0 && id < LAUNCH_KEYS.size() ? LAUNCH_KEYS.get(id) : LAUNCH_FOLLOW_ORDER;
    }

    public static List<String> sortedKeys(String stored, Collection<String> available) {
        LinkedHashSet<String> ordered = new LinkedHashSet<>();
        if (stored != null) {
            for (String key : stored.split(";")) {
                if (available.contains(key)) ordered.add(key);
            }
        }
        ordered.addAll(available);
        return new ArrayList<>(ordered);
    }

    public static boolean fixed(String key) {
        return "recommend".equals(key) || "search".equals(key)
                || "local".equals(key) || "settings".equals(key);
    }

    public static boolean allowed(String key, boolean signedIn) {
        return signedIn || !("dynamic".equals(key) || "myspace".equals(key) || "message".equals(key)
                || "follow_videos".equals(key));
    }

    public static boolean defaultEnabled(String key) {
        return !("precious".equals(key) || "ranking".equals(key)
                || "live".equals(key) || "timeline".equals(key) || "movie".equals(key));
    }

    public static boolean selectable(String key, boolean signedIn) {
        return allowed(key, signedIn) && enabled(key);
    }

    public static boolean enabled(String key) {
        // Preserve existing menu_bangumi/menu_live/etc. without migrating or overriding them.
        return fixed(key) || SharedPreferencesUtil.getBoolean("menu_" + key, defaultEnabled(key));
    }

    public static void setEnabled(String key, boolean enabled) {
        if (!fixed(key)) SharedPreferencesUtil.putBoolean("menu_" + key, enabled);
    }
}
