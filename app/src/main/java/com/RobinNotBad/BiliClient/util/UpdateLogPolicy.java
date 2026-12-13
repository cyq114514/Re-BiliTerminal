package com.RobinNotBad.BiliClient.util;

/** Shows release notes once for an upgrade, never as part of a fresh install. */
public final class UpdateLogPolicy {
    private UpdateLogPolicy() {}

    public static boolean isUpgrade(int currentCode, int seenCode, String currentName,
                                    String legacySeenName, boolean packageWasUpdated) {
        if (seenCode > 0) return currentCode > seenCode;
        if (legacySeenName != null && !legacySeenName.isEmpty()) {
            return !currentName.equals(legacySeenName);
        }
        // Very old installs did not persist a display version.
        return packageWasUpdated;
    }
}
