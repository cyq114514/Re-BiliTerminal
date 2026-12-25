package com.RobinNotBad.BiliClient.util;

/** Manual reading anchors an absolute line, not an offset from the moving playhead. */
public final class RoundLyricFocus {
    public static final long REFOCUS_MS = 5000L;
    private static final long SEEK_SETTLE_MS = 2000L;
    private int manual = -1;
    private boolean touching;
    private long deadline;
    private int seekTarget = -1;
    private long seekDeadline, seekObserveAfter;

    public void reset() {
        manual = -1;
        touching = false;
        deadline = 0;
        seekTarget = -1;
    }

    public int center(int current, int size, long now) {
        if (size <= 0) { reset(); return 0; }
        if (manual >= 0 && !touching && now >= deadline) manual = -1;
        return clamp(manual >= 0 ? manual : current, size);
    }

    private int clamp(int index, int size) { return Math.max(0, Math.min(size - 1, index)); }

    public void touch(int current, int size, int steps, long now) {
        if (size <= 0) return;
        int previous = center(current, size, now);
        touching = true;
        manual = clamp(previous + steps, size);
    }

    public void endTouch(long now) {
        if (!touching) return;
        touching = false;
        deadline = now + REFOCUS_MS;
    }

    /** A real non-zero rotary sample is activity, even before a full detent or at an edge. */
    public void crown(int current, int size, int steps, long now) {
        if (size <= 0) return;
        manual = clamp(center(current, size, now) + steps, size);
        deadline = now + REFOCUS_MS;
    }

    /** Only call after the current native player accepts the seek. */
    public void acceptedSeek(int position, long now) {
        reset();
        seekTarget = Math.max(0, position);
        seekDeadline = now + SEEK_SETTLE_MS;
        seekObserveAfter = now + 500L; // service may first publish the requested position
    }

    // Render the requested line immediately, then prefer the observed clock once it reaches
    // the target (or after the bounded UI anticipation period). Never replace the real clock.
    public int position(int actual, long now) {
        if (seekTarget < 0) return actual;
        if (now >= seekDeadline || (now >= seekObserveAfter && Math.abs((long) actual - seekTarget) <= 500L)) {
            seekTarget = -1;
            return actual;
        }
        return seekTarget;
    }

    public boolean isManual(long now) { return manual >= 0 && (touching || now < deadline); }
}
