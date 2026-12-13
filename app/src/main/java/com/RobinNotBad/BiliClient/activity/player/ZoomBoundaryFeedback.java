package com.RobinNotBad.BiliClient.activity.player;

/**
 * Single pulse per encounter with each pinch limit. Feature reference: BiliTerminal-RE
 * ViewScaleGestureListener (163ebd64a9eb94416670004efb578c72aff3ca69, GPLv3).
 */
final class ZoomBoundaryFeedback {
    private int edge;

    void reset() {
        edge = 0;
    }

    boolean shouldPulse(float rawScale, float min, float max) {
        int next = rawScale > max ? 1 : rawScale < min ? -1 : 0;
        if (next == 0 && (rawScale == max && edge == 1 || rawScale == min && edge == -1)) return false;
        boolean pulse = next != 0 && next != edge;
        edge = next;
        return pulse;
    }
}
