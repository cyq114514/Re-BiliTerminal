package com.RobinNotBad.BiliClient.activity.video.shortvideo;

/** Finite startup-only transport plan for one resolved playurl. No account or player state. */
final class ShortMediaAttempts {
    private final int nativePasses, decoderPasses;
    private int phase, candidate;
    private boolean exhausted;

    ShortMediaAttempts(boolean preferredProxy, boolean hardwareInitiallyEnabled) {
        decoderPasses = hardwareInitiallyEnabled ? 2 : 1;
        // Marshmallow+ used only the checked relay. Do not add a native path there.
        nativePasses = preferredProxy ? 0 : decoderPasses;
    }

    // Maintain the legacy native+SW path before *any* relay pass: a refused redirect
    // is never followed by trying that URL with the native stack. Relay walks its own list.
    boolean proxy() { return phase >= nativePasses; }
    boolean soft() { return decoderPasses == 2 && phase % 2 == 1; }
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
        if (phase + 1 >= nativePasses + decoderPasses) {
            exhausted = true;
            return false;
        }
        candidate = 0;
        phase++;
        return true;
    }
}
