package com.RobinNotBad.BiliClient.activity.player;

/** Keep existing audio controls reachable on very small playback windows. */
final class CacheAudioControls {
    private CacheAudioControls() {}

    static int heightCap(int heightPx, float density) {
        int target = Math.min(Math.round(64f * density), (int) (heightPx * 0.29f));
        return Math.max(Math.round(32f * density), target);
    }

    /** A standalone AU's once/repeat is a primary control, not a folder option.
     * On a 240px watch at 1.8x, the old order put it over 900px down the scroll content. */
    static boolean pinStandaloneFirst(boolean standalone, int widthPx, int heightPx, float density) {
        return standalone && widthPx > 0 && heightPx > 0 && density > 0f
                && widthPx <= 160f * density;
    }

    static boolean pinFirst(String localPath, int widthPx, int heightPx, float density) {
        if (localPath == null || localPath.isEmpty() || widthPx <= 0 || heightPx <= 0 || density <= 0f) {
            return false;
        }
        return heightPx < 340f * density || widthPx > heightPx;
    }
}
