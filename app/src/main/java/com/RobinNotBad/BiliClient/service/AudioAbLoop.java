package com.RobinNotBad.BiliClient.service;

/**
 * Session-only A/B repeat. Feature reference: BiliTerminal-RE's AudioAbLoopPolicy
 * (163ebd64a9eb94416670004efb578c72aff3ca69, GPLv3). Independent implementation.
 */
final class AudioAbLoop {
    static final int MIN_SPAN_MS = 1000;
    static final AudioAbLoop OFF = new AudioAbLoop(-1, -1);

    final int start;
    final int end;

    private AudioAbLoop(int start, int end) {
        this.start = start;
        this.end = end;
    }

    boolean isActive() {
        return end >= 0;
    }

    AudioAbLoop next(int position, int duration) {
        if (isActive()) return OFF;
        if (duration <= MIN_SPAN_MS) return this;
        // The final instant is not a seek target. Preserve explicit markers; never invent one.
        int point = Math.max(0, Math.min(position, duration - 1));
        if (start < 0) return new AudioAbLoop(point, -1);
        int a = Math.min(start, point);
        int b = Math.max(start, point);
        return b - a >= MIN_SPAN_MS ? new AudioAbLoop(a, b) : this;
    }

    boolean reachedEnd(long position) {
        return isActive() && position >= end;
    }
}
