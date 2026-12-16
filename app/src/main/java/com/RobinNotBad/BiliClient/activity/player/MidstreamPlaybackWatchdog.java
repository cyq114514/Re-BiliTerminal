package com.RobinNotBad.BiliClient.activity.player;

/** Detect a stopped media clock independently of IJK's optional buffering callbacks. */
final class MidstreamPlaybackWatchdog {
    static final long STALL_MS = 25_000;
    private static final int MOVEMENT_MS = 250;
    private static final int STARTUP_MS = 1_000;
    private static final int TAIL_MS = 2_000;
    private static final long SAMPLE_GAP_MS = 4_000;

    enum Action { NONE, RELOAD, OFFER_RETRY }

    private Object player;
    private int anchor;
    private long anchorTime;
    private long lastSampleTime;
    private boolean reloaded;

    // Main-thread only. Resetting observation must not refund the automatic retry.
    void resetObservation() {
        player = null;
    }

    Action sample(Object currentPlayer, int position, int duration, long now) {
        if (currentPlayer == null || position < STARTUP_MS
                || duration <= 0 || (long) duration - position <= TAIL_MS) {
            resetObservation();
            return Action.NONE;
        }
        if (player != currentPlayer || now < lastSampleTime || now - lastSampleTime > SAMPLE_GAP_MS
                || Math.abs((long) position - anchor) >= MOVEMENT_MS) {
            player = currentPlayer;
            anchor = position;
            anchorTime = now;
        }
        lastSampleTime = now;
        if (now - anchorTime < STALL_MS) return Action.NONE;
        resetObservation();
        if (reloaded) return Action.OFFER_RETRY;
        reloaded = true;
        return Action.RELOAD;
    }
}
