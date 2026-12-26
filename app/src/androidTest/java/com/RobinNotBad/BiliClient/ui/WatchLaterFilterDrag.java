package com.RobinNotBad.BiliClient.ui;

/** Five physical MOVE samples for one already-bounded filter swipe, not a retry.
 * HorizontalScrollView's intercepting MOVE resets its motion origin. A later
 * MOVE must still advance; the UP's location is not a scrolling MOVE. */
final class WatchLaterFilterDrag {
    private WatchLaterFilterDrag() {}

    static int coordinate(int start, int end, int slop, int sample) {
        long span = Math.abs((long) end - start);
        if (slop < 0 || span < (long) slop + 3 || sample < 0 || sample > 5)
            throw new IllegalArgumentException("unusable filter swipe");
        if (sample == 0) return start;
        long crossed = (long) slop + 1;
        long travel = crossed + (span - crossed) * (sample - 1) / 4;
        return (int) (start + (end > start ? travel : -travel));
    }
}
