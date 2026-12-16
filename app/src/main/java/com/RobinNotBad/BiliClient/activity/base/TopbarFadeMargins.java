package com.RobinNotBad.BiliClient.activity.base;

import android.view.View;
import android.view.ViewGroup.MarginLayoutParams;

import com.RobinNotBad.BiliClient.R;

/** Adds a temporary offset without replacing layout-specific or RTL margins. */
final class TopbarFadeMargins {
    // Android uses MIN_VALUE to represent an unspecified start/end margin.
    private static final int UNDEFINED_MARGIN = Integer.MIN_VALUE;
    private final MarginLayoutParams params;
    private final MarginLayoutParams original;
    private final boolean hasStart;
    private final boolean hasEnd;
    private int horizontal;
    private int vertical;

    private TopbarFadeMargins(MarginLayoutParams params) {
        this.params = params;
        this.original = new MarginLayoutParams(params);
        // A copy lets us distinguish "unset" from a public getter's absolute fallback.
        MarginLayoutParams probe = new MarginLayoutParams(params);
        probe.setMarginEnd(UNDEFINED_MARGIN);
        hasStart = probe.isMarginRelative();
        probe = new MarginLayoutParams(params);
        probe.setMarginStart(UNDEFINED_MARGIN);
        hasEnd = probe.isMarginRelative();
    }

    static void apply(View topBar, int horizontal, int vertical) {
        if (!(topBar.getLayoutParams() instanceof MarginLayoutParams)) return;
        MarginLayoutParams params = (MarginLayoutParams) topBar.getLayoutParams();
        TopbarFadeMargins state = (TopbarFadeMargins) topBar.getTag(R.id.topbar_fade_original_margins);
        if (state == null || state.params != params) {
            topBar.setTag(R.id.topbar_fade_original_margins, null);
            if (horizontal == 0 && vertical == 0) return;
            state = new TopbarFadeMargins(params);
            topBar.setTag(R.id.topbar_fade_original_margins, state);
        }
        if (state.horizontal == horizontal && state.vertical == vertical) return;

        MarginLayoutParams original = state.original;
        params.setMargins(original.leftMargin - horizontal, original.topMargin - vertical,
                original.rightMargin - horizontal, original.bottomMargin - vertical);
        if (original.isMarginRelative()) {
            params.setMarginStart(state.hasStart ? original.getMarginStart() - horizontal : UNDEFINED_MARGIN);
            params.setMarginEnd(state.hasEnd ? original.getMarginEnd() - horizontal : UNDEFINED_MARGIN);
        }
        state.horizontal = horizontal;
        state.vertical = vertical;
        if (horizontal == 0 && vertical == 0) {
            topBar.setTag(R.id.topbar_fade_original_margins, null);
        }
        topBar.setLayoutParams(params);
    }
}
