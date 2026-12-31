package com.RobinNotBad.BiliClient.service.dash;

/**
 * Owned by one proxy. Byte gaps track only decoder demands, not speculative
 * reads or local socket writes. Indexed native completion evidence is separate
 * from byte gaps and uses only current-generation playback samples.
 */
public final class DashReadFailure {
    private long generation;
    private int stoppedAt = -1;
    private long videoGap = -1, audioGap = -1;
    private boolean prematureNativeStop;
    // Only Indexed DASH publishes this evidence. Never read native position on the UI thread.
    private static final long MAX_SAMPLE_AGE_MS = 1500, MAX_READ_SPAN_MS = 750;
    private static final long MIN_EARLY_TAIL_MS = 15000;
    private long indexedSeekGeneration = -1, indexedReadStartedAt = -1, indexedSampledAt = -1;
    private int indexedPositionMs = -1;
    private boolean indexedAdvanced;

    public synchronized long generation() { return generation; }

    public synchronized void reset() {
        generation++;
        stoppedAt = -1;
        videoGap = audioGap = -1;
        prematureNativeStop = false;
        clearIndexedPosition();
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

    /**
     * Observe the existing periodic native read, only after the caller has
     * verified the exact core, player and settled seek generation on both sides.
     * A single, backwards, implausibly jumping or delayed read is not playback proof.
     */
    public synchronized void observeIndexedPosition(long ticket, long seekGeneration, int positionMs,
                                                     long readStartedAt, long sampledAt) {
        if (ticket != generation || stoppedAt >= 0) return;
        if (seekGeneration < 0 || positionMs <= 0 || readStartedAt < 0 || sampledAt < readStartedAt
                || sampledAt - readStartedAt > MAX_READ_SPAN_MS) {
            clearIndexedPosition();
            return;
        }
        if (indexedSeekGeneration == seekGeneration && indexedSampledAt >= 0 && sampledAt <= indexedSampledAt) {
            clearIndexedPosition();
            return;
        }
        long elapsed = sampledAt - indexedSampledAt;
        long span = sampledAt - indexedReadStartedAt;
        long step = (long) positionMs - indexedPositionMs;
        // The supported player speeds are at most 3x. Allow sample timing jitter,
        // not a discontinuous seek or restart. A stationary fresh read can retain proof.
        if (indexedSeekGeneration != seekGeneration || indexedPositionMs < 0 || indexedSampledAt < 0
                || elapsed <= 0 || elapsed > MAX_SAMPLE_AGE_MS || readStartedAt < indexedSampledAt
                || step < 0 || step > span * 3L + 500L) {
            indexedAdvanced = false;
        } else if (step > 0) {
            indexedAdvanced = true;
        }
        indexedSeekGeneration = seekGeneration;
        indexedPositionMs = positionMs;
        indexedReadStartedAt = readStartedAt;
        indexedSampledAt = sampledAt;
    }

    public synchronized void discardIndexedPosition(long ticket) {
        if (ticket == generation) clearIndexedPosition();
    }

    private void clearIndexedPosition() {
        indexedSeekGeneration = indexedReadStartedAt = indexedSampledAt = -1;
        indexedPositionMs = -1;
        indexedAdvanced = false;
    }

    /**
     * No-gap native COMPLETED can still be premature. Require recent actual
     * forward playback at a point far from BOTH corroborating durations.
     * This is not evidence of a missing byte or why the demuxer ended.
     */
    public synchronized int stopIfPrematureIndexedCompletion(long ticket, long seekGeneration, int durationMs,
                                                              long declaredMs, long now) {
        if (ticket != generation || stoppedAt >= 0 || videoGap >= 0 || audioGap >= 0
                || indexedSeekGeneration != seekGeneration || !indexedAdvanced || indexedPositionMs < 1000
                || indexedReadStartedAt < 0 || now < indexedSampledAt || now - indexedReadStartedAt > MAX_SAMPLE_AGE_MS
                || durationMs <= 0 || declaredMs <= 0 || declaredMs > Integer.MAX_VALUE) return -1;
        long shorter = Math.min((long) durationMs, declaredMs);
        // Different presentations, uncertain lengths, and near-tail sampling
        // must retain the existing completion path (including normal auto-next).
        if (Math.abs((long) durationMs - declaredMs) > Math.max(2000L, shorter / 50L)
                || durationMs - (long) indexedPositionMs <= Math.max(MIN_EARLY_TAIL_MS, durationMs / 20L)
                || declaredMs - indexedPositionMs <= Math.max(MIN_EARLY_TAIL_MS, declaredMs / 20L)) return -1;
        stoppedAt = indexedPositionMs;
        prematureNativeStop = true;
        return stoppedAt;
    }

    public synchronized boolean isPrematureNativeStop() { return prematureNativeStop; }

    /** Rebuild only on explicit play; any newer paused seek owns its target, including zero. */
    public synchronized long prematureResumeTarget(long pausedSeek, long surfaceTarget) {
        if (!prematureNativeStop) return -1;
        return pausedSeek >= 0 ? pausedSeek : surfaceTarget >= 0 ? surfaceTarget : stoppedAt;
    }

    // A native completion is latched even if a late read subsequently arrives.
    // Keep it separate from the explicit paused seek (including a seek to zero).
    public synchronized boolean stopIfInterrupted(int positionMs, int durationMs, long declaredMs) {
        if (prematureNativeStop || !interrupted(positionMs, durationMs, declaredMs)) return false;
        stoppedAt = positionMs;
        return true;
    }

    // The seek invalidates old transfers before dispatch. If native dispatch
    // throws, keep the recovery separate from the user's paused-seek target.
    public synchronized void seekRejected(int recoveryMs) {
        stoppedAt = recoveryMs;
    }

    public synchronized int resumeTarget(int positionMs, int durationMs, long declaredMs,
                                         long pausedSeek, long surfaceTarget) {
        if (pausedSeek >= 0 || surfaceTarget >= 0) return -1;
        if (stoppedAt >= 0) return stoppedAt;
        return interrupted(positionMs, durationMs, declaredMs) ? positionMs : -1;
    }

    // The progress timer samples every 250 ms. Leave a full second for sampling,
    // playback speed and differences between the track and presentation tails.
    public synchronized boolean interrupted(int positionMs, int durationMs, long declaredMs) {
        return (videoGap >= 0 || audioGap >= 0) && positionMs > 0
                && durationMs - (long) positionMs > 1000
                && (declaredMs <= 0 || declaredMs - positionMs > 1000);
    }
}
