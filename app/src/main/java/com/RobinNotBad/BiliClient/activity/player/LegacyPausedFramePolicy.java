package com.RobinNotBad.BiliClient.activity.player;

import android.os.Build;

/** One-shot, seek-free probe for the old local TextureView foreground pause path. */
final class LegacyPausedFramePolicy {
    static final long PROBE_MS = 500;
    // The UI samples the player clock on a 250 ms tick; allow a few frames of drift.
    private static final long POSITION_TOLERANCE_MS = 750;

    private LegacyPausedFramePolicy() {}

    static boolean isEligible(int sdk, boolean foregroundRepaint, boolean localVideo,
                              boolean texture, long explicitSeekMs) {
        return sdk == Build.VERSION_CODES.KITKAT && foregroundRepaint && localVideo && texture
                && explicitSeekMs < 0;
    }

    static boolean isNearTarget(long targetMs, long nativeMs) {
        return targetMs >= 0 && nativeMs >= 0
                && Math.abs(nativeMs - targetMs) <= POSITION_TOLERANCE_MS;
    }
}
