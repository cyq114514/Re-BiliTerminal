package com.RobinNotBad.BiliClient.ui.widget;

import android.content.Context;
import android.text.Layout;
import android.util.AttributeSet;
import android.view.View;
import android.widget.FrameLayout;
import android.widget.TextView;

import com.RobinNotBad.BiliClient.R;

/**
 * Existing round lyric crossfade layers measured at their natural text height.
 * Each layer has its own stable layout origin centered on the selected logical
 * lyric (which can wrap). Animation translations remain independent of layout.
 */
public final class FocusedLyricFrame extends FrameLayout {
    private int currentStart, currentEnd, oldStart, oldEnd;

    public FocusedLyricFrame(Context context, AttributeSet attrs) {
        super(context, attrs);
        setClipChildren(true);
    }

    public void setFocusRange(TextView layer, int start, int end) {
        if (layer.getId() == R.id.lyricLineOld) {
            oldStart = start;
            oldEnd = end;
        } else {
            currentStart = start;
            currentEnd = end;
        }
        requestLayout();
    }

    @Override
    protected void onMeasure(int widthMeasureSpec, int heightMeasureSpec) {
        // This match-parent viewport has no intrinsic height; use its allotted
        // size directly so long lyrics are laid out once, not measured at a
        // truncated height and then laid out a second time.
        int viewportWidth = MeasureSpec.getMode(widthMeasureSpec) == MeasureSpec.UNSPECIFIED
                ? getSuggestedMinimumWidth() : MeasureSpec.getSize(widthMeasureSpec);
        int viewportHeight = MeasureSpec.getMode(heightMeasureSpec) == MeasureSpec.UNSPECIFIED
                ? getSuggestedMinimumHeight() : MeasureSpec.getSize(heightMeasureSpec);
        setMeasuredDimension(viewportWidth, viewportHeight);
        int width = Math.max(0, viewportWidth - getPaddingLeft() - getPaddingRight());
        int widthSpec = MeasureSpec.makeMeasureSpec(width, MeasureSpec.EXACTLY);
        // A normal wrap-content FrameLayout supplies AT_MOST (the small viewport
        // height) to TextView. That can truncate its Layout before the focus is
        // positioned. Measure the existing text layers naturally; no fixed height.
        int naturalHeight = MeasureSpec.makeMeasureSpec(0, MeasureSpec.UNSPECIFIED);
        for (int i = 0; i < getChildCount(); i++) {
            View child = getChildAt(i);
            if (child.getVisibility() != GONE) child.measure(widthSpec, naturalHeight);
        }
    }

    @Override
    protected void onLayout(boolean changed, int left, int top, int right, int bottom) {
        // Original top/bottom safe padding reserves the tabs. Use the page's
        // actual center in local coordinates, not getLocationOnScreen(), which
        // includes both the page transition and the lyric layer's transient shift.
        float targetY = getParent() instanceof View
                ? ((View) getParent()).getHeight() / 2f - getTop()
                : getHeight() / 2f;
        for (int i = 0; i < getChildCount(); i++) {
            View child = getChildAt(i);
            if (!(child instanceof TextView) || child.getVisibility() == GONE) continue;
            TextView text = (TextView) child;
            boolean old = child.getId() == R.id.lyricLineOld;
            int y = focusTop(text, old ? oldStart : currentStart,
                    old ? oldEnd : currentEnd, targetY);
            child.layout(getPaddingLeft(), y, getPaddingLeft() + child.getMeasuredWidth(),
                    y + child.getMeasuredHeight());
        }
    }

    private int focusTop(TextView text, int start, int end, float targetY) {
        Layout layout = text.getLayout();
        if (layout == null || layout.getLineCount() == 0) return Math.round(targetY - text.getMeasuredHeight() / 2f);
        int length = text.length();
        int first = layout.getLineForOffset(Math.max(0, Math.min(length, start)));
        int last = layout.getLineForOffset(Math.max(0, Math.min(length, Math.max(start, end - 1))));
        float lineBottom = layout.getLineBottom(last);
        // Do not count the gap after the highlighted phrase as part of its height.
        if (last < layout.getLineCount() - 1) lineBottom -= text.getLineSpacingExtra();
        float textOrigin = text.getTotalPaddingTop() - text.getScrollY();
        float focusStart = textOrigin + layout.getLineTop(first);
        float focusEnd = textOrigin + lineBottom;
        float desired = targetY - (focusStart + focusEnd) / 2f;
        float minimum = getPaddingTop() - focusStart;
        float maximum = getHeight() - getPaddingBottom() - focusEnd;
        // Center at the physical page midpoint whenever it fits. For a taller
        // focus, move only as far as needed to keep its entire text above the
        // page tabs / inside the viewport. Exceptionally long single lyrics
        // exceeding the physical viewport are centered within that viewport
        // (clipped at both ends); do not silently shrink the global font.
        if (minimum <= maximum) return Math.max((int)Math.ceil(minimum),
                Math.min((int)Math.floor(maximum), Math.round(desired)));
        return Math.round((minimum + maximum) / 2f);
    }
}
