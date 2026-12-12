package com.RobinNotBad.BiliClient.ui.widget;

import android.animation.Animator;
import android.animation.AnimatorListenerAdapter;
import android.animation.ValueAnimator;
import android.content.Context;
import android.text.Layout;
import android.text.TextUtils;
import android.util.AttributeSet;
import android.view.View;
import android.view.animation.LinearInterpolator;
import android.widget.FrameLayout;
import android.widget.TextView;

/** A bounded nickname viewport without the platform marquee's ellipsized fallback. */
public final class PrivateNicknameView extends FrameLayout {
    private static final long PAUSE_MS = 650L;
    private static final float SPEED_DP_PER_SECOND = 32f;
    private TextView text;
    private boolean scrollEnabled;
    private boolean restart = true;
    private int distance;
    private ValueAnimator animation;

    public PrivateNicknameView(Context context, AttributeSet attrs) {
        super(context, attrs);
        setClipChildren(true);
    }

    @Override protected void onFinishInflate() {
        super.onFinishInflate();
        text = (TextView) getChildAt(0);
    }

    public void bind(CharSequence nickname, boolean scroll) {
        if (scroll != scrollEnabled || !TextUtils.equals(text.getText(), nickname)) {
            stopScroll();
            restart = true;
        }
        scrollEnabled = scroll;
        text.setEllipsize(scroll ? null : TextUtils.TruncateAt.END);
        text.setText(nickname);
        requestLayout();
    }

    @Override protected void onMeasure(int widthSpec, int heightSpec) {
        super.onMeasure(widthSpec, heightSpec);
        if (scrollEnabled && getMeasuredWidth() > 0) {
            // Measure the complete, styled string instead of asking TextView to ellipsize it.
            text.measure(MeasureSpec.makeMeasureSpec(0, MeasureSpec.UNSPECIFIED),
                    MeasureSpec.makeMeasureSpec(text.getMeasuredHeight(), MeasureSpec.EXACTLY));
        }
    }

    @Override protected void onLayout(boolean changed, int l, int t, int r, int b) {
        super.onLayout(changed, l, t, r, b);
        int width = getWidth();
        int overflow = scrollEnabled && width > 0 ? Math.max(0, text.getMeasuredWidth() - width) : 0;
        Layout layout = text.getLayout();
        boolean rtl = layout != null && layout.getLineCount() > 0 && layout.getParagraphDirection(0) < 0;
        if (overflow > 0) {
            // Start at the first character, including RTL names on an LTR screen.
            int start = rtl ? -overflow : 0;
            text.layout(start, text.getTop(), start + text.getMeasuredWidth(), text.getBottom());
        }
        int nextDistance = rtl ? overflow : -overflow;
        if (restart || distance != nextDistance) {
            stopScroll();
            distance = nextDistance;
            restart = false;
            startScroll();
        }
    }

    private void startScroll() {
        if (distance == 0 || !isAttachedToWindow() || getWindowVisibility() != VISIBLE || !isShown()) return;
        float density = getResources().getDisplayMetrics().density;
        long travelMs = Math.max(1L, Math.round(1000f * Math.abs(distance) / (SPEED_DP_PER_SECOND * density)));
        ValueAnimator next = ValueAnimator.ofFloat(0f, 1f);
        next.setDuration(travelMs + 2 * PAUSE_MS);
        next.setInterpolator(new LinearInterpolator());
        next.setRepeatCount(2);
        next.addUpdateListener(animator -> {
            float traveled = (animator.getAnimatedFraction() * next.getDuration() - PAUSE_MS) / travelMs;
            text.setTranslationX(distance * Math.max(0f, Math.min(1f, traveled)));
        });
        next.addListener(new AnimatorListenerAdapter() {
            @Override public void onAnimationEnd(Animator ended) {
                if (animation == ended) {
                    animation = null;
                    text.setTranslationX(0f);
                }
            }
        });
        animation = next;
        next.start();
    }

    private void stopScroll() {
        if (animation != null) {
            animation.removeAllUpdateListeners();
            animation.removeAllListeners();
            animation.cancel();
            animation = null;
        }
        if (text != null) text.setTranslationX(0f);
    }

    @Override protected void onAttachedToWindow() {
        super.onAttachedToWindow();
        restart = true;
        requestLayout();
    }

    @Override protected void onDetachedFromWindow() {
        stopScroll();
        super.onDetachedFromWindow();
    }

    @Override protected void onWindowVisibilityChanged(int visibility) {
        super.onWindowVisibilityChanged(visibility);
        updateVisibility();
    }

    @Override protected void onVisibilityChanged(View changedView, int visibility) {
        super.onVisibilityChanged(changedView, visibility);
        updateVisibility();
    }

    private void updateVisibility() {
        if (text == null) return;
        if (getWindowVisibility() != VISIBLE || !isShown()) {
            stopScroll();
            restart = true;
        } else if (restart && isAttachedToWindow()) {
            requestLayout();
        }
    }
}
