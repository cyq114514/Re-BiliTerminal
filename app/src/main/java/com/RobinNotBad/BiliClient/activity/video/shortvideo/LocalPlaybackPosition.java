package com.RobinNotBad.BiliClient.activity.video.shortvideo;

/** Main-thread, per-clip resume state. An asynchronous seek is not a fresh zero-position sample. */
final class LocalPlaybackPosition {
    private static final int SEEK_SETTLE_TOLERANCE_MS = 750;
    private int savedMs;
    private int pendingMs = -1;
    private boolean reported;

    void newClip() {
        savedMs = 0;
        pendingMs = -1;
        reported = false;
    }

    void seekRequested(int targetMs) {
        savedMs = Math.max(0, targetMs);
        pendingMs = savedMs;
        reported = false;
    }

    void seekReported(int actualMs) {
        if (pendingMs < 0) return;
        reported = true;
        observe(actualMs);
    }

    void observe(int actualMs) {
        if (actualMs < 0) return;
        if (pendingMs >= 0) {
            // A rapid second seek can receive the first seek's callback. Keep the newest
            // target until native is near it, and never replace a positive target with zero.
            if (!reported || (pendingMs > 0 && actualMs == 0)
                    || Math.abs((long) actualMs - pendingMs) > SEEK_SETTLE_TOLERANCE_MS) return;
            pendingMs = -1;
            reported = false;
        }
        savedMs = actualMs;
    }

    void retire(int actualMs) {
        if (pendingMs >= 0) savedMs = pendingMs;
        else if (actualMs >= 0) savedMs = actualMs;
        pendingMs = -1;
        reported = false;
    }

    int resumeMs() { return savedMs; }
    int displayPosition(int actualMs) { return pendingMs >= 0 ? pendingMs : Math.max(0, actualMs); }
}
