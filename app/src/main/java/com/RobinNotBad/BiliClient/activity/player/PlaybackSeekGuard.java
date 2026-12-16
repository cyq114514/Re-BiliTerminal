package com.RobinNotBad.BiliClient.activity.player;

/** Owns seek grace by generation and measures playback (not seek jumps) after buffering. */
final class PlaybackSeekGuard {
    private long generation;
    private boolean dragging;
    private boolean inGrace;
    private int bufferAnchor = -1;
    private int lastPosition;
    private long lastSampleAt;

    synchronized long generation() { return generation; }
    synchronized boolean isSeeking() { return dragging || inGrace; }
    synchronized boolean isSettled(long sampleGeneration) {
        return generation == sampleGeneration && !dragging && !inGrace;
    }

    synchronized void beginDrag() {
        reset();
        dragging = true;
    }

    synchronized void endDrag() { dragging = false; }

    synchronized long beginGrace() {
        inGrace = true;
        resetBufferProgress();
        return ++generation;
    }

    synchronized void finishGrace(long token) {
        if (token == generation) inGrace = false;
    }

    synchronized void reset() {
        generation++;
        dragging = false;
        inGrace = false;
        resetBufferProgress();
    }

    synchronized void resetBufferProgress() { bufferAnchor = -1; }

    synchronized boolean hasPlaybackProgress(long sampleGeneration, int position, long now, float speed) {
        if (!isSettled(sampleGeneration) || position < 0) return false;
        long elapsed = now - lastSampleAt;
        long step = (long) position - lastPosition;
        // A jump, backwards read or long gap is a new baseline, not playback progress.
        if (bufferAnchor < 0 || elapsed <= 0 || elapsed > 1500 || step < 0
                || step > elapsed * (double) Math.max(1f, speed) + 250L) {
            bufferAnchor = position;
        }
        lastSampleAt = now;
        lastPosition = position;
        return (long) position - bufferAnchor >= 500;
    }
}
