package com.RobinNotBad.BiliClient.ui.widget;

import android.content.Context;
import android.graphics.drawable.Drawable;
import android.text.Layout;
import android.util.AttributeSet;
import android.util.TypedValue;
import android.view.View;
import android.view.ViewGroup;
import android.widget.TextView;

import com.RobinNotBad.BiliClient.R;

/** Prioritizes the cache menu title; actions wrap only when they do not fit safely. */
public final class CacheTopBar extends ViewGroup {
    private TextView title;
    private TextView clock, sort, video;
    private Drawable sortIcon, videoIcon;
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
        sortIcon = sort.getCompoundDrawablesRelative()[0];
        videoIcon = video.getCompoundDrawablesRelative()[0];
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
        int titleWidth = desiredLabelWidth(title);
        int clockWidth = desiredLabelWidth(clock);
        measureAtMost(title, titleWidth, contentWidth);
        measureAtMost(clock, clockWidth, contentWidth);
        int half = (contentWidth - clockWidth) / 2 - gap;
        singleHeader = !round && titleWidth <= contentWidth && clockWidth <= contentWidth
                && (centerTime ? titleWidth <= half
                : titleWidth + gap + clockWidth <= contentWidth);

        int padding = dp(10);
        int iconGap = dp(6);
        int sortWidth = desiredActionWidth(sort, sortIcon, padding, iconGap);
        int videoWidth = desiredActionWidth(video, videoIcon, padding, iconGap);
        int normalWidth = combinedActionsWidth(sortWidth, videoWidth);
        inlineActions = singleHeader && normalWidth > 0 && (centerTime
                ? normalWidth <= half
                : titleWidth + gap + normalWidth + gap + clockWidth <= contentWidth);
        if (!inlineActions && normalWidth > actionWidth) {
            // Keep a single action row when reducing decorative padding is sufficient.
            iconGap = dp(3);
            int compactWidth = combinedActionsWidth(
                    desiredActionWidth(sort, sortIcon, padding, iconGap),
                    desiredActionWidth(video, videoIcon, padding, iconGap));
            int units = (sortWidth > 0 && videoWidth > 0) ? 4 : 2;
            int excess = Math.max(0, compactWidth - actionWidth);
            padding = Math.max(dp(2), padding - (excess + units - 1) / units);
        }
        // Choose from unellipsized widths before measurement. Measuring a TextView that
        // already has an ellipsized Layout can otherwise reuse that truncated width.
        sortWidth = measureAction(sort, sortIcon, padding, iconGap, actionWidth);
        videoWidth = measureAction(video, videoIcon, padding, iconGap, actionWidth);
        int aw = actionsWidth();
        splitActions = !inlineActions && combinedActionsWidth(sortWidth, videoWidth) > actionWidth;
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

    private static int textWidth(TextView view) {
        return (int) Math.ceil(Layout.getDesiredWidth(view.getText(), view.getPaint()));
    }

    private static int desiredLabelWidth(TextView view) {
        if (view.getVisibility() == GONE) return 0;
        return Math.max(view.getMinimumWidth(), textWidth(view)
                + view.getCompoundPaddingLeft() + view.getCompoundPaddingRight());
    }

    private static int desiredActionWidth(TextView view, Drawable icon, int padding, int iconGap) {
        if (view.getVisibility() == GONE) return 0;
        int iconWidth = icon == null ? 0 : icon.getBounds().width() + iconGap;
        return Math.max(view.getMinimumWidth(), textWidth(view) + padding * 2 + iconWidth);
    }

    private static int measureAction(TextView view, Drawable icon, int padding, int iconGap, int limit) {
        if (view.getVisibility() == GONE) return 0;
        int desired = desiredActionWidth(view, icon, padding, iconGap);
        // If even a dedicated row cannot contain icon + label, keep the label, not the icon.
        Drawable shown = desired <= limit ? icon : null;
        if (view.getCompoundDrawablesRelative()[0] != shown)
            view.setCompoundDrawablesRelative(shown, null, null, null);
        if (view.getPaddingLeft() != padding || view.getPaddingRight() != padding)
            view.setPadding(padding, view.getPaddingTop(), padding, view.getPaddingBottom());
        if (view.getCompoundDrawablePadding() != iconGap) view.setCompoundDrawablePadding(iconGap);
        desired = desiredActionWidth(view, shown, padding, iconGap);
        measureAtMost(view, desired, limit);
        return desired;
    }

    private static void measureAtMost(View view, int desiredWidth, int limit) {
        if (view.getVisibility() != GONE)
            view.measure(MeasureSpec.makeMeasureSpec(Math.min(desiredWidth, limit), MeasureSpec.EXACTLY),
                    MeasureSpec.makeMeasureSpec(0, MeasureSpec.UNSPECIFIED));
    }

    private int combinedActionsWidth(int sortWidth, int videoWidth) {
        return sortWidth + videoWidth + (sortWidth > 0 && videoWidth > 0 ? gap : 0);
    }

    private int actionsWidth() {
        return combinedActionsWidth(width(sort), width(video));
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
