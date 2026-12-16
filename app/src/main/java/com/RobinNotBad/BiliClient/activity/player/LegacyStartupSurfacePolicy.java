package com.RobinNotBad.BiliClient.activity.player;

/** A missing texture alone is not evidence that the display is unusable. */
final class LegacyStartupSurfacePolicy {
    private LegacyStartupSurfacePolicy() {}

    static boolean shouldFallback(int sdk, boolean attachedVisibleFocused,
                                  boolean hardwareAccelerated, boolean textureAlreadyAvailable) {
        // Android 5 / 5.1 is the reported case. Do not change other Android versions.
        return sdk >= 21 && sdk <= 22 && attachedVisibleFocused
                && !hardwareAccelerated && !textureAlreadyAvailable;
    }
}
