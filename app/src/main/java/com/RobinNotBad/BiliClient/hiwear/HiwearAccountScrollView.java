package com.RobinNotBad.BiliClient.hiwear;

import android.content.Context;
import android.os.Build;
import android.util.AttributeSet;
import android.view.View;

import com.RobinNotBad.BiliClient.ui.widget.RotaryScrollView;

/** Only this page adds real vertical safety padding on old round-screen layouts.
 * Android 4.4/5.0 ScrollView's touch interception consults canScrollVertically()
 * at scrollY=0, but its legacy reported range can omit bottom padding.
 * Keep the platform's own touch, fling, rotary and scroll-position handling. */
public final class HiwearAccountScrollView extends RotaryScrollView {
    private boolean unclippedPadding;

    public HiwearAccountScrollView(Context context, AttributeSet attrs) {
        super(context, attrs);
    }

    @Override public void setClipToPadding(boolean clip) {
        super.setClipToPadding(clip);
        // getClipToPadding() is not available on API19. The account activity
        // explicitly sets false only for its physical/selected round profile.
        unclippedPadding = !clip;
    }

    // BEGIN LEGACY ACCOUNT PADDED RANGE
    static int legacyPaddedRange(int sdk, boolean unclipped, boolean laidOut,
                                 int count, int parentHeight, int childHeight,
                                 int padTop, int padBottom, int childTop, int childBottom) {
        if (sdk < 19 || sdk > 21 || !unclipped || !laidOut || count != 1 ||
                parentHeight <= 0 || childHeight <= 0 || padTop < 0 || padBottom < 0 ||
                childTop != padTop || (long) childBottom - childTop != childHeight) return -1;
        long viewport = (long) parentHeight - padTop - padBottom;
        if (viewport <= 0) return -1;
        // Android 5.0's own ScrollView.getScrollRange() uses child height minus
        // its padded viewport. Only correct its inconsistent directional query.
        return (int) Math.max(0L, (long) childHeight - viewport);
    }
    static boolean paddedCanMove(int range, int scrollY, int direction) {
        return range > 0 && (direction > 0 ? scrollY < range : direction < 0 && scrollY > 0);
    }
    // END LEGACY ACCOUNT PADDED RANGE

    @Override public boolean canScrollVertically(int direction) {
        if (Build.VERSION.SDK_INT > 21 || !unclippedPadding || direction == 0 || getChildCount() != 1)
            return super.canScrollVertically(direction);
        View child = getChildAt(0);
        int range = legacyPaddedRange(Build.VERSION.SDK_INT, unclippedPadding, isLaidOut() && child.isLaidOut(),
                getChildCount(), getHeight(), child.getHeight(), getPaddingTop(), getPaddingBottom(),
                child.getTop(), child.getBottom());
        return range < 0 ? super.canScrollVertically(direction) : paddedCanMove(range, getScrollY(), direction);
    }
}
