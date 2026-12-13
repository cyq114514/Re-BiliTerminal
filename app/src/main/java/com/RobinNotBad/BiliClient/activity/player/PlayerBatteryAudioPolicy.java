package com.RobinNotBad.BiliClient.activity.player;

/** Low-battery offer reference: BiliTerminal-RE BatteryAudioSavePolicy (163ebd64, GPLv3). */
public final class PlayerBatteryAudioPolicy {
    public static final String KEY_OPT_IN = "player_battery_audio_offer";
    static final long OFFER_MS = 8000L;
    private static final int REARM_MARGIN = 5;
    private boolean offered;

    static int percent(int level, int scale) {
        return level >= 0 && scale > 0 && level <= scale ? Math.round(level * 100f / scale) : -1;
    }

    static boolean canOffer(boolean enabled, boolean eligible, int percent, boolean charging, int threshold) {
        return enabled && eligible && !charging && percent >= 0 && percent <= threshold;
    }

    boolean claim(boolean enabled, boolean eligible, int percent, boolean charging, int threshold) {
        if (charging || percent > threshold + REARM_MARGIN) offered = false;
        if (offered || !canOffer(enabled, eligible, percent, charging, threshold)) return false;
        offered = true;
        return true;
    }

    static long resumeMs(long sampledPosition, long duration) {
        if (duration <= 0) return Math.max(0, sampledPosition);
        return Math.max(0, Math.min(sampledPosition, duration - 1));
    }
}
