package com.RobinNotBad.BiliClient.ui.widget;

import android.content.Context;
import android.graphics.Rect;
import android.text.TextUtils.TruncateAt;
import android.util.AttributeSet;
import android.view.View;
import android.view.ViewGroup;
import android.view.ViewTreeObserver;

import com.RobinNotBad.BiliClient.util.SharedPreferencesUtil;

import java.util.ArrayList;
import java.util.List;

/** Limit marquee work to visible labels in the fixed About layout; other pages retain their own policies. */
public final class AboutMarqueeScrollView extends RotaryScrollView {
    private final List<MarqueeTextView> labels = new ArrayList<>();
    private final Rect visible = new Rect();
    private final ViewTreeObserver.OnGlobalLayoutListener layoutListener = this::refresh;
    private ViewTreeObserver registered;
    private boolean active;
    private boolean marqueeEnabled;

    public AboutMarqueeScrollView(Context context, AttributeSet attrs) {
        super(context, attrs);
    }

    @Override protected void onAttachedToWindow() {
        super.onAttachedToWindow();
        labels.clear();
        collectLabels(this);
        marqueeEnabled = SharedPreferencesUtil.getBoolean("marquee_enable", true);
        active = true;
        registered = getViewTreeObserver();
        registered.addOnGlobalLayoutListener(layoutListener);
        refresh();
    }

    private void collectLabels(View view) {
        if (view instanceof MarqueeTextView) labels.add((MarqueeTextView) view);
        if (view instanceof ViewGroup) {
            ViewGroup group = (ViewGroup) view;
            for (int i = 0; i < group.getChildCount(); i++) collectLabels(group.getChildAt(i));
        }
    }

    @Override protected void onDetachedFromWindow() {
        active = false;
        refresh();
        if (registered != null && registered.isAlive()) {
            registered.removeOnGlobalLayoutListener(layoutListener);
        }
        registered = null;
        labels.clear();
        super.onDetachedFromWindow();
    }

    @Override protected void onScrollChanged(int l, int t, int oldl, int oldt) {
        super.onScrollChanged(l, t, oldl, oldt);
        refresh();
    }

    @Override protected void onWindowVisibilityChanged(int visibility) {
        super.onWindowVisibilityChanged(visibility);
        refresh();
    }

    private void refresh() {
        // A superclass callback can precede subclass field initialization.
        if (labels == null || labels.isEmpty()) return;
        boolean pageVisible = active && marqueeEnabled && getWindowVisibility() == VISIBLE && isShown();
        for (MarqueeTextView label : labels) {
            boolean show = pageVisible && label.isShown() && label.getGlobalVisibleRect(visible)
                    && !visible.isEmpty();
            // TextView can marquee when focused as well as selected. END also covers offscreen
            // keyboard/rotary focus, without clearing focus or changing its navigation target.
            TruncateAt target = show ? TruncateAt.MARQUEE : TruncateAt.END;
            if (!show && label.isSelected()) label.setSelected(false);
            if (label.getEllipsize() != target) label.setEllipsize(target);
            if (show && !label.isSelected()) label.setSelected(true);
        }
    }
}
