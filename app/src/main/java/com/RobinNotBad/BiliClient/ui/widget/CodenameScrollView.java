package com.RobinNotBad.BiliClient.ui.widget;

import android.content.Context;
import android.util.AttributeSet;
import android.view.View;
import android.view.ViewGroup;

/**
 * Local correction for the codename's old-platform fillViewport measurement.
 * On API 19-23 ScrollView compared the natural child height against its full
 * height, then remeasured to a smaller height after subtracting padding. Large
 * round safe-area padding could thereby crush otherwise scrollable wrap-content
 * rows to zero. API 24 compares against the inner viewport before filling.
 *
 * Only the Clannad page opts in on these old SDKs; normal RotaryScrollView and
 * Vinland use their original implementation.
 */
public final class CodenameScrollView extends RotaryScrollView {
    private boolean safeLegacyFill;

    public CodenameScrollView(Context context) {
        super(context);
    }

    public CodenameScrollView(Context context, AttributeSet attrs) {
        super(context, attrs);
    }

    public CodenameScrollView(Context context, AttributeSet attrs, int defStyleAttr) {
        super(context, attrs, defStyleAttr);
    }

    /** Use the natural scroll measurement, then fill only a genuinely short child. */
    public void enableSafeLegacyFill() {
        if (safeLegacyFill) return;
        safeLegacyFill = true;
        // Suppress the old platform's incorrect second measurement.
        setFillViewport(false);
        requestLayout();
    }

    @Override
    protected void onMeasure(int widthSpec, int heightSpec) {
        super.onMeasure(widthSpec, heightSpec);
        if (!safeLegacyFill || MeasureSpec.getMode(heightSpec) == MeasureSpec.UNSPECIFIED
                || getChildCount() != 1) return;

        View child = getChildAt(0);
        if (child.getVisibility() == GONE
                || !(child.getLayoutParams() instanceof ViewGroup.MarginLayoutParams)) return;
        ViewGroup.MarginLayoutParams margins = (ViewGroup.MarginLayoutParams) child.getLayoutParams();

        int innerHeight = Math.max(0, getMeasuredHeight()
                - getPaddingTop() - getPaddingBottom() - margins.topMargin - margins.bottomMargin);
        // Never constrain a naturally taller child to the smaller padded viewport.
        if (child.getMeasuredHeight() >= innerHeight) return;

        int childWidth = getChildMeasureSpec(widthSpec,
                getPaddingLeft() + getPaddingRight() + margins.leftMargin + margins.rightMargin,
                margins.width);
        child.measure(childWidth, MeasureSpec.makeMeasureSpec(innerHeight, MeasureSpec.EXACTLY));
    }
}
