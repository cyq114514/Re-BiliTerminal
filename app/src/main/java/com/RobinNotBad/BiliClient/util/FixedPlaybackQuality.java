package com.RobinNotBad.BiliClient.util;

/** Fixed quality is separate from (and never writes) the global or per-network defaults. */
public final class FixedPlaybackQuality {
    public static final String KEY = "player_fixed_video_quality";
    public static final String EXTRA = "fixedOnlineVideoQuality";
    // The setting stores the index. Keep existing indices stable when adding options.
    private static final int[] QUALITIES = {0, 16, 32, 64, 74, 80, 112, 116, 120};

    private FixedPlaybackQuality() {}

    public static int qualityForIndex(int index) {
        return index > 0 && index < QUALITIES.length ? QUALITIES[index] : 0;
    }

    public static int savedQuality() {
        return qualityForIndex(SharedPreferencesUtil.getInt(KEY, 0));
    }

    public static String[] labels() {
        String[] labels = new String[QUALITIES.length];
        labels[0] = "关闭（允许自动降档）";
        for (int i = 1; i < labels.length; i++) labels[i] = PlaybackQualityPolicy.qualityLabel(QUALITIES[i]);
        return labels;
    }

    /** Do not just re-open a format that already failed once, even if it is the default. */
    public static int compatibleQuality(int failedTarget, int preferred) {
        int cap = 16;
        for (int quality : QUALITIES) {
            if (quality >= failedTarget) break;
            if (quality > 0) cap = quality;
        }
        return Math.max(16, Math.min(preferred, cap));
    }

    public static boolean matches(int target, int actual) {
        return target > 0 && target == actual;
    }
}
