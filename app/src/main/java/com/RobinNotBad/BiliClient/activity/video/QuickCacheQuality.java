package com.RobinNotBad.BiliClient.activity.video;

/** Selects only entries advertised by the server, never synthetic forced options. */
public final class QuickCacheQuality {
    public static final String PREF_KEY = "quick_cache_quality";
    private static final int[] FIXED_QNS = {80, 64, 32, 16};

    private QuickCacheQuality() {}

    public static String[] labels() {
        return new String[]{"每次询问", "最高可用清晰度", "1080P", "720P", "480P", "360P", "仅音频"};
    }

    public static int position(int choice, int[] qns, int audioPosition) {
        if (qns == null || qns.length == 0) return -1;
        if (choice == 6) return audioPosition;
        if (choice == 1) {
            int best = -1;
            for (int i = 0; i < qns.length; i++) {
                if (qns[i] > 0 && (best < 0 || qns[i] > qns[best])) best = i;
            }
            return best;
        }
        if (choice < 2 || choice > 5) return -1;
        for (int i = 0; i < qns.length; i++) {
            if (qns[i] == FIXED_QNS[choice - 2]) return i;
        }
        return -1;
    }
}
