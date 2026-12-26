package com.RobinNotBad.BiliClient.activity.user;

/** Pure measured geometry used by Watch Later's local layout corrections. */
final class WatchLaterLayoutGeometry {
    private WatchLaterLayoutGeometry() {}

    static boolean needsCompactBand(int viewport, int touchSlop, int lineHeight) {
        return viewport < Math.max(6 * touchSlop, 3 * lineHeight);
    }

    static float coverFraction(int width, int gap, int fullTextWidth, float textSize, int minCover) {
        final float original = .48f;
        if (width <= 0) return original;
        int desired = Math.min(fullTextWidth, Math.max((int)Math.ceil(fullTextWidth / 2f),
                (int)Math.ceil(3f * textSize)));
        return Math.min(original, Math.max(Math.min(original * width, minCover),
                width - gap - desired) / width);
    }

    /** Return a safe Y or -1 when the actual measured text box cannot fit. */
    static int emptyTop(int frameTop,int frameBottom,int centerX,int width,int height,
                        int circleX,int circleY,int radius,boolean round) {
        if(width<=0||height<=0||height>frameBottom-frameTop)return -1;
        int preferred=(round?circleY:(frameTop+frameBottom)/2)-height/2;
        int top=Math.max(frameTop,Math.min(frameBottom-height,preferred));
        if(!round)return top;
        int left=centerX-width/2;
        int dx=Math.max(Math.abs(left-circleX),Math.abs(left+width-circleX));
        int dy=Math.max(Math.abs(top-circleY),Math.abs(top+height-circleY));
        return Math.hypot(dx,dy)<=radius?top:-1;
    }
}
