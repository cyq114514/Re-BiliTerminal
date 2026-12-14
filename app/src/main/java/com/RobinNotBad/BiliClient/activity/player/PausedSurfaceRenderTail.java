package com.RobinNotBad.BiliClient.activity.player;

/** Main-thread, one-shot grace for the silent repaint of a foreground local SurfaceView. */
final class PausedSurfaceRenderTail {
    // Same bounded render tail as the existing ordinary paused-seek path.
    static final long DRAIN_MS = 180;

    private boolean waiting;
    private boolean seekSettled;
    private boolean renderAttempted;
    private boolean queued;

    void begin(int api, boolean foregroundPausedLocal, boolean visibleSurface) {
        clear();
        waiting = api >= 24 && foregroundPausedLocal && visibleSurface;
    }

    boolean isActive() { return waiting; }

    boolean afterSeek() {
        seekSettled = true;
        return queueOnce();
    }

    boolean afterRenderAttempt() {
        renderAttempted = true;
        return queueOnce();
    }

    private boolean queueOnce() {
        if (!waiting || !seekSettled || !renderAttempted || queued) return false;
        queued = true;
        return true;
    }

    static boolean isRepaintCompletion(boolean repainting, boolean muteHeld, boolean playing) {
        return repainting || (muteHeld && !playing);
    }

    void clear() {
        waiting = seekSettled = renderAttempted = queued = false;
    }
}
