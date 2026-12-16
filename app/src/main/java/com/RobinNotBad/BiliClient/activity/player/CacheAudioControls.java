package com.RobinNotBad.BiliClient.activity.player;

/** Keep the existing tap target reachable above artwork for small local audio playback windows. */
final class CacheAudioControls {
    private CacheAudioControls() {}

    static int heightCap(int heightPx, float density) {
        int target = Math.min(Math.round(64f * density), (int) (heightPx * 0.29f));
        return Math.max(Math.round(32f * density), target);
    }

    static boolean pinFirst(String localPath, int widthPx, int heightPx, float density) {
        if (localPath == null || localPath.isEmpty() || widthPx <= 0 || heightPx <= 0 || density <= 0f) {
            return false;
        }
        return heightPx < 340f * density || widthPx > heightPx;
    }
}
