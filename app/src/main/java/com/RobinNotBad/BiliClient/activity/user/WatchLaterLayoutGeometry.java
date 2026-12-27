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

    // On square displays only, reclaim decoration before adding a scroll
    // container for a row that already fits at the measured label widths.
    static int squareInset(int width, int content, int minimum, int preferred) {
        int spare = width - content;
        if (spare < 2 * minimum) return preferred;
        return Math.min(preferred, spare / 2);
    }

    /** Insets and closest non-overlapping top for a measured full filter row.
     * The complete widest cell (glyphs AND padding) must fit the real chord.
     * The original top is preferred; a lower safe band is used only if needed. */
    static int[] filterBand(int x,int y,int rowWidth,int rowHeight,int left,int right,int widest,
                            int windowLeft,int windowTop,int windowRight,int windowBottom,
                            int cx,int cy,int radius,boolean round) {
        if(rowWidth<=0||rowHeight<=0||widest<=0||rowWidth-left-right<widest)return null;
        int top=Math.max(y,windowTop);
        int bottom=windowBottom;
        int minLeft=Math.max(left,windowLeft-x);
        int minRight=Math.max(right,x+rowWidth-windowRight);
        if(rowWidth-minLeft-minRight<widest)return null;
        if(round){
            // The chord must overlap this *actual* rectangular row by at least
            // widest; at the circle center its available bounds are maximal.
            int availableLeft=x+minLeft,availableRight=x+rowWidth-minRight;
            int labelCenter=Math.max(availableLeft+widest/2,
                    Math.min(availableRight-(widest+1)/2,cx));
            int dx=Math.max(Math.abs(labelCenter-widest/2-cx),
                    Math.abs(labelCenter+(widest+1)/2-cx));
            if(dx>=radius)return null;
            int dy=(int)Math.floor(Math.sqrt((double)radius*radius-(double)dx*dx));
            top=Math.max(top,cy-dy);
            bottom=Math.min(bottom,cy+dy);
        }
        if(top+rowHeight>bottom)return null;
        if(round){
            int dy=Math.max(Math.abs(top-cy),Math.abs(top+rowHeight-cy));
            if(dy>=radius)return null;
            int half=(int)Math.floor(Math.sqrt((double)radius*radius-(double)dy*dy));
            minLeft=Math.max(minLeft,cx-half-x);
            minRight=Math.max(minRight,x+rowWidth-cx-half);
        }
        return rowWidth-minLeft-minRight>=widest?new int[]{minLeft,minRight,top}:null;
    }

    /** Preserve useful viewport height, not an earlier but much taller,
     * severely wrapped filter. At equal cost prefer complete in-place labels
     * and the wider actual label cap. All candidates are already safe bands. */
    static boolean preferFilterBand(int shift,int height,int cap,boolean overflow,
                                    int oldShift,int oldHeight,int oldCap,boolean oldOverflow) {
        int used=shift+height,oldUsed=oldShift+oldHeight;
        if(used!=oldUsed)return used<oldUsed;
        if(overflow!=oldOverflow)return !overflow;
        return cap>oldCap;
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
