package com.RobinNotBad.BiliClient.ui.widget;

import android.content.Context;
import android.util.AttributeSet;
import android.util.TypedValue;
import android.view.View;
import android.view.ViewGroup;
import android.widget.TextView;

import com.RobinNotBad.BiliClient.R;

/** Prioritizes the cache menu title; actions wrap only when they do not fit safely. */
public final class CacheTopBar extends ViewGroup {
    private View title;
    private TextView clock, sort, video;
    private float defaultClockSize;
    private boolean round, centerTime, splitActions;
    private int gap, side, headerHeight, actionHeight, contentWidth;
    private boolean singleHeader, inlineActions;

    public CacheTopBar(Context context, AttributeSet attrs) {
        super(context, attrs);
    }

    @Override
    protected void onFinishInflate() {
        super.onFinishInflate();
        title = findViewById(R.id.pageName);
        clock = findViewById(R.id.timeText);
        defaultClockSize = clock.getTextSize();
        sort = findViewById(R.id.local_sort_btn);
        video = findViewById(R.id.local_video_btn);
    }

    public void setGeometry(boolean round, boolean centerTime) {
        if (this.round == round && this.centerTime == centerTime) return;
        if (this.round != round) {
            clock.setAlpha(round ? .85f : 1f);
            clock.setTextSize(round ? TypedValue.COMPLEX_UNIT_SP : TypedValue.COMPLEX_UNIT_PX,
                    round ? 12 : defaultClockSize);
        }
        this.round = round;
        this.centerTime = centerTime;
        requestLayout();
    }

    @Override
    protected void onMeasure(int widthSpec, int heightSpec) {
        int w = MeasureSpec.getSize(widthSpec);
        side = dp(8);
        gap = dp(6);
        contentWidth = Math.max(0, w - side * 2);
        int actionWidth = round ? Math.round(contentWidth * .94f) : contentWidth;
        measureChildAtMost(title, contentWidth);
        measureChildAtMost(clock, contentWidth);
        measureActionNatural(sort);
        measureActionNatural(video);
        int tw = width(title), cw = width(clock);
        int half = (contentWidth - cw) / 2 - gap;
        singleHeader = !round && (centerTime ? tw <= half : tw + gap + cw <= contentWidth);

        int normalPadding = dp(10);
        int normalIconGap = dp(6);
        int actionCount = (width(sort) > 0 ? 1 : 0) + (width(video) > 0 ? 1 : 0);
        int normalWidth = actionsWidth() + spacingDifference(sort, normalPadding, normalIconGap)
                + spacingDifference(video, normalPadding, normalIconGap);
        inlineActions = singleHeader && actionCount > 0 && (centerTime
                ? normalWidth <= half : tw + gap + normalWidth + gap + cw <= contentWidth);
        int actionPadding = normalPadding;
        int iconGap = normalIconGap;
        if (!inlineActions && normalWidth > actionWidth && actionCount > 0) {
            // Keep the two actions on one row at common watch sizes, while allowing
            // exceptionally narrow windows or enlarged fonts to use separate rows.
            iconGap = dp(3);
            int excess = Math.max(0, normalWidth - actionWidth - (normalIconGap - iconGap) * actionCount);
            int paddingUnits = actionCount * 2;
            actionPadding = Math.max(dp(2), normalPadding - (excess + paddingUnits - 1) / paddingUnits);
        }
        applyActionSpacing(sort, actionPadding, iconGap);
        applyActionSpacing(video, actionPadding, iconGap);
        measureChildAtMost(sort, actionWidth);
        measureChildAtMost(video, actionWidth);
        int aw = actionsWidth();
        splitActions = !inlineActions && aw > actionWidth;
        headerHeight = singleHeader
                ? Math.max(height(title), height(clock)) : height(clock) + dp(2) + height(title);
        if (inlineActions) headerHeight = Math.max(headerHeight, Math.max(height(sort), height(video)));
        actionHeight = aw == 0 || inlineActions ? 0 : gap
                + (splitActions ? height(sort) + gap + height(video) : Math.max(height(sort), height(video)));
        setMeasuredDimension(resolveSize(w, widthSpec), resolveSize(dp(6) + headerHeight + actionHeight, heightSpec));
    }

    @Override
    protected void onLayout(boolean changed, int l, int t, int r, int b) {
        int rowY = dp(3);
        int end = side + contentWidth;
        boolean rtl = getLayoutDirection() == LAYOUT_DIRECTION_RTL;
        if (singleHeader) {
            place(title, side, rowY + (headerHeight - height(title)) / 2, rtl);
            int clockX = centerTime ? side + (contentWidth - width(clock)) / 2 : end - width(clock);
            place(clock, clockX, rowY + (headerHeight - height(clock)) / 2, rtl);
        } else {
            place(clock, side + (contentWidth - width(clock)) / 2, rowY, rtl);
            place(title, round ? side + (contentWidth - width(title)) / 2 : side,
                    rowY + height(clock) + dp(2), rtl);
        }
        if (inlineActions) {
            int x = end - actionsWidth() - (centerTime ? 0 : width(clock) + gap);
            placeActions(x, rowY, headerHeight, rtl);
        } else if (actionHeight > 0) {
            int y = rowY + headerHeight + gap;
            if (splitActions) {
                place(sort, side + (contentWidth - width(sort)) / 2, y, rtl);
                place(video, side + (contentWidth - width(video)) / 2, y + height(sort) + gap, rtl);
            } else {
                placeActions(side + (contentWidth - actionsWidth()) / 2, y,
                        Math.max(height(sort), height(video)), rtl);
            }
        }
    }

    private void placeActions(int x, int y, int rowHeight, boolean rtl) {
        place(sort, x, y + (rowHeight - height(sort)) / 2, rtl);
        if (width(sort) != 0) x += width(sort) + gap;
        place(video, x, y + (rowHeight - height(video)) / 2, rtl);
    }

    private void place(View view, int x, int y, boolean rtl) {
        if (view.getVisibility() == GONE) return;
        int left = rtl ? getWidth() - x - width(view) : x;
        view.layout(left, y, left + width(view), y + height(view));
    }

    private static void measureActionNatural(View view) {
        if (view.getVisibility() == GONE) return;
        int unspecified = MeasureSpec.makeMeasureSpec(0, MeasureSpec.UNSPECIFIED);
        view.measure(unspecified, unspecified);
    }

    private static int spacingDifference(TextView view, int normalPadding, int normalIconGap) {
        return view.getVisibility() == GONE ? 0
                : normalPadding * 2 - view.getPaddingLeft() - view.getPaddingRight()
                + normalIconGap - view.getCompoundDrawablePadding();
    }

    private static void applyActionSpacing(TextView view, int padding, int iconGap) {
        if (view.getVisibility() == GONE) return;
        if (view.getPaddingLeft() != padding || view.getPaddingRight() != padding) {
            view.setPadding(padding, view.getPaddingTop(), padding, view.getPaddingBottom());
        }
        if (view.getCompoundDrawablePadding() != iconGap) view.setCompoundDrawablePadding(iconGap);
    }

    private void measureChildAtMost(View view, int width) {
        if (view.getVisibility() != GONE) {
            view.measure(MeasureSpec.makeMeasureSpec(width, MeasureSpec.AT_MOST),
                    MeasureSpec.makeMeasureSpec(0, MeasureSpec.UNSPECIFIED));
        }
    }

    private int actionsWidth() {
        return width(sort) + width(video) + (width(sort) > 0 && width(video) > 0 ? gap : 0);
    }

    private static int width(View v) {
        return v.getVisibility() == GONE ? 0 : v.getMeasuredWidth();
    }

    private static int height(View v) {
        return v.getVisibility() == GONE ? 0 : v.getMeasuredHeight();
    }

    private int dp(int n) {
        return Math.round(n * getResources().getDisplayMetrics().density);
    }

    @Override
    protected LayoutParams generateDefaultLayoutParams() {
        return new LayoutParams(LayoutParams.WRAP_CONTENT, LayoutParams.WRAP_CONTENT);
    }
}
