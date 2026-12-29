package com.RobinNotBad.BiliClient.service.dash;

/**
 * Owned by one proxy. Only track bytes demanded by the decoder, not speculative
 * reads or writes to a local socket that IJK may discard on a seek.
 */
public final class DashReadFailure {
    private long generation;
    private long videoGap = -1, audioGap = -1;

    public synchronized long generation() { return generation; }

    public synchronized void reset() {
        generation++;
        videoGap = audioGap = -1;
    }

    public synchronized void missing(long ticket, boolean video, long offset) {
        if (ticket != generation || offset < 0) return;
        if (video) videoGap = offset;
        else audioGap = offset;
    }

    public synchronized void delivered(long ticket, boolean video, long first, long last) {
        if (ticket != generation || first < 0) return;
        long gap = video ? videoGap : audioGap;
        if (first <= gap && gap <= last) {
            if (video) videoGap = -1;
            else audioGap = -1;
        }
    }

    // The progress timer samples every 250 ms. Leave a full second for sampling,
    // playback speed and differences between the track and presentation tails.
    public synchronized boolean interrupted(int positionMs, int durationMs, long declaredMs) {
        return (videoGap >= 0 || audioGap >= 0) && positionMs > 0
                && durationMs - (long) positionMs > 1000
                && (declaredMs <= 0 || declaredMs - positionMs > 1000);
    }
}
