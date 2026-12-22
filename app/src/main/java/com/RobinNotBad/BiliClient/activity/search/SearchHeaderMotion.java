package com.RobinNotBad.BiliClient.activity.search;

/** Scroll-direction hysteresis for the shared results header. Distances are in pixels. */
final class SearchHeaderMotion {
    private float distance;
    private boolean toggled;

    void newGesture() { toggled = false; resetDistance(); }
    void resetDistance() { distance = 0; }

    boolean next(boolean visible, int dy, boolean dragging, boolean atTop, int threshold) {
        if (dy == 0) return visible;  // Includes layout/tab changes with no actual scroll.
        if (!visible && dy < 0 && atTop) {
            toggled = true;
            resetDistance();
            return true;
        }
        if (!dragging) {
            resetDistance();
            return visible;
        }
        if ((distance > 0 && dy < 0) || (distance < 0 && dy > 0)) resetDistance();
        distance += dy;
        boolean show = distance < 0;
        if (!toggled && show != visible && Math.abs(distance) >= threshold) {
            toggled = true;
            resetDistance();
            return show;
        }
        return visible;
    }
}
