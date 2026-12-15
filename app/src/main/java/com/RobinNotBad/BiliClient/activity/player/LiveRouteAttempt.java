package com.RobinNotBad.BiliClient.activity.player;

import java.util.LinkedHashSet;
import java.util.List;

/** Exactly one automatic alternate per manual launch/retry, never a background reconnection loop. */
final class LiveRouteAttempt {
    private final LinkedHashSet<String> trustedAlternates;
    private boolean used;

    LiveRouteAttempt(List<String> trustedAlternates) {
        this.trustedAlternates = new LinkedHashSet<>(trustedAlternates);
    }

    String takeAlternate(String current, boolean prepared) {
        if (used || prepared) return null;
        for (String url : trustedAlternates) {
            if (!url.equals(current)) {
                used = true;
                return url;
            }
        }
        return null;
    }

    static boolean isNativeOpenFailure(int what, int extra) {
        return what == -10000 || extra == -10000;
    }

    void resetForManualRetry() { used = false; }
}
