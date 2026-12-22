package com.RobinNotBad.BiliClient.activity.video.shortvideo;

/** Finite startup-only transport plan for one resolved playurl. No account or player state. */
final class ShortMediaAttempts {
    private final boolean preferredProxy, hardwareInitiallyEnabled;
    private int phase, candidate;
    private boolean exhausted;

    ShortMediaAttempts(boolean preferredProxy, boolean hardwareInitiallyEnabled) {
        this.preferredProxy = preferredProxy;
        this.hardwareInitiallyEnabled = hardwareInitiallyEnabled;
    }

    // Keep the existing SDK default. Try the other transport once, even if hardware decode is off.
    // Last resort: one anonymous relay pass with software decoding. A relay itself walks every URL.
    boolean proxy() { return phase == 2 || (phase == 0 ? preferredProxy : !preferredProxy); }
    boolean soft() { return phase == 2; }
    int candidate() { return candidate; }

    boolean advance(boolean rendered, int candidateCount) {
        if (rendered || exhausted) {
            exhausted = true;
            return false;
        }
        if (!proxy() && candidate + 1 < candidateCount) {
            candidate++;
            return true;
        }
        if (phase == 2 || (phase == 1 && !hardwareInitiallyEnabled)) {
            exhausted = true;
            return false;
        }
        candidate = 0;
        phase++;
        return true;
    }
}
