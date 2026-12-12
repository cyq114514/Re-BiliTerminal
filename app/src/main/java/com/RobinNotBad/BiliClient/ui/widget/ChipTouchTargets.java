package com.RobinNotBad.BiliClient.ui.widget;

import android.graphics.Rect;
import android.view.MotionEvent;
import android.view.TouchDelegate;
import android.view.View;

import java.util.LinkedHashSet;
import java.util.Set;

import com.RobinNotBad.BiliClient.ui.theme.DesignTokens;

/** One delegated touch stream per host, without replacing another component's TouchDelegate. */
final class ChipTouchTargets extends TouchDelegate {
    private final View host;
    private final Set<View> chips = new LinkedHashSet<>();
    private View activeChip;
    private TouchDelegate activeGesture;

    private ChipTouchTargets(View host) {
        super(new Rect(), host);
        this.host = host;
    }

    static boolean install(View host, View chip) {
        TouchDelegate current = host.getTouchDelegate();
        if (current == null) {
            current = new ChipTouchTargets(host);
            host.setTouchDelegate(current);
        }
        if (!(current instanceof ChipTouchTargets)) return false;
        ((ChipTouchTargets) current).chips.add(chip);
        return true;
    }

    static void remove(View host, View chip) {
        TouchDelegate current = host.getTouchDelegate();
        if (!(current instanceof ChipTouchTargets)) return;
        ChipTouchTargets targets = (ChipTouchTargets) current;
        targets.chips.remove(chip);
        if (targets.activeChip == chip) targets.clearGesture();
        if (targets.chips.isEmpty()) host.setTouchDelegate(null);
    }

    @Override
    public boolean onTouchEvent(MotionEvent event) {
        int action = event.getActionMasked();
        if (action == MotionEvent.ACTION_DOWN) {
            clearGesture();
            // Only the chip's own horizontal slot. Actual child hits and scroll interception take priority.
            int x = (int) event.getX();
            int y = (int) event.getY();
            int minHeight = DesignTokens.dp(host.getContext(), DesignTokens.MIN_TOUCH_DP);
            for (View chip : chips) {
                if (chip.getParent() != host || !chip.isShown() || !chip.isEnabled()
                        || !chip.isClickable() || chip.getWidth() <= 0 || chip.getHeight() <= 0
                        || chip.getHeight() >= minHeight) continue;
                Rect hit = new Rect();
                chip.getHitRect(hit);
                int needed = minHeight - hit.height();
                hit.top -= needed / 2;
                hit.bottom += needed - needed / 2;
                // An index row is intentionally compact on narrow watches. Never steal from a
                // neighboring row or scroll viewport, even when there is less than 48dp room.
                if (hit.intersect(0, 0, host.getWidth(), host.getHeight()) && hit.contains(x, y)) {
                    activeChip = chip;
                    activeGesture = new TouchDelegate(hit, chip);
                    break;
                }
            }
        }
        if (activeGesture == null) return false;
        // Android's TouchDelegate changes event coordinates. Avoid leaking them into the scroll host.
        MotionEvent copy = MotionEvent.obtain(event);
        boolean handled;
        try {
            handled = activeGesture.onTouchEvent(copy);
        } finally {
            copy.recycle();
        }
        if (action == MotionEvent.ACTION_UP || action == MotionEvent.ACTION_CANCEL
                || (action == MotionEvent.ACTION_DOWN && !handled)) clearGesture();
        return handled;
    }

    private void clearGesture() {
        activeChip = null;
        activeGesture = null;
    }
}
