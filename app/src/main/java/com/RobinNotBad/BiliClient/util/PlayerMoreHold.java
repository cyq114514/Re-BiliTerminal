package com.RobinNotBad.BiliClient.util;

import android.os.SystemClock;
import android.view.HapticFeedbackConstants;
import android.view.MotionEvent;
import android.view.View;
import android.view.ViewConfiguration;

/** One finger owns a More hold only while the current playback page owns input. */
public final class PlayerMoreHold implements View.OnTouchListener, View.OnAttachStateChangeListener {
    public static final long HOLD_MS = 5000L;

    public interface Owner { boolean isCurrent(); }

    // Clock-injected, UI-independent gesture state. A cancelled or previous token cannot fire.
    static final class Gate {
        private long generation, deadline;
        private boolean active, fired;
        long begin(long now) {
            generation++;
            deadline = now + HOLD_MS;
            active = true;
            fired = false;
            return generation;
        }
        void cancel() { generation++; active = false; fired = false; }
        boolean fire(long token, long now, boolean owned) {
            if (!active || fired || token != generation) return false;
            if (!owned) { cancel(); return false; }
            if (now < deadline) return false;
            fired = true;
            return true;
        }
        boolean release(long token, boolean owned) {
            if (token != generation) return false;
            boolean click = active && !fired && owned;
            cancel();
            return click;
        }
    }

    private final View view;
    private final Owner owner;
    private final Runnable open;
    private final int slop;
    private final Gate gate = new Gate();
    private long token;
    private int pointer = -1;
    private float downX, downY, downLocalX, downLocalY;
    private Runnable pending;

    public PlayerMoreHold(View view, Owner owner, Runnable open) {
        this.view = view;
        this.owner = owner;
        this.open = open;
        slop = ViewConfiguration.get(view.getContext()).getScaledTouchSlop();
        view.setOnTouchListener(this);
        view.addOnAttachStateChangeListener(this);
    }

    private boolean owned() {
        return owner.isCurrent() && view.isAttachedToWindow() && view.hasWindowFocus()
                && view.getWindowVisibility() == View.VISIBLE && view.isShown() && view.isEnabled();
    }

    private boolean canFire() { return pointer >= 0 && view.isPressed() && owned(); }

    private void clearPending() {
        if (pending != null) { view.removeCallbacks(pending); pending = null; }
    }

    public void cancel() {
        clearPending();
        gate.cancel();
        pointer = -1;
        view.setPressed(false);
    }

    private boolean inside(MotionEvent e) {
        return e.getX() >= 0 && e.getY() >= 0 && e.getX() < view.getWidth()
                && e.getY() < view.getHeight();
    }

    private boolean samePointer(MotionEvent event) {
        return event.getPointerCount() == 1 && event.getPointerId(0) == pointer;
    }

    private boolean displaced(MotionEvent e) {
        float dx = e.getRawX() - downX, dy = e.getRawY() - downY;
        float limit = (float) slop * slop;
        if (dx * dx + dy * dy > limit) return true;
        for (int i = 0; i < e.getHistorySize(); i++) {
            dx = e.getHistoricalX(i) - downLocalX;
            dy = e.getHistoricalY(i) - downLocalY;
            if (dx * dx + dy * dy > limit) return true;
        }
        return false;
    }

    private void fireIfDue(long expected, long eventTime) {
        if (expected != token) return;
        if (!canFire()) { cancel(); return; }
        if (!gate.fire(expected, eventTime, true)) return;
        clearPending();
        view.setPressed(false);
        view.performHapticFeedback(HapticFeedbackConstants.LONG_PRESS);
        open.run();
    }

    @Override public boolean onTouch(View ignored, MotionEvent event) {
        switch (event.getActionMasked()) {
            case MotionEvent.ACTION_DOWN:
                cancel();
                if (!owned() || event.getPointerCount() != 1 || !inside(event)) return true;
                pointer = event.getPointerId(0);
                downX = event.getRawX();
                downY = event.getRawY();
                downLocalX = event.getX();
                downLocalY = event.getY();
                view.setPressed(true);
                long eventTime = event.getEventTime();
                token = gate.begin(eventTime);
                final long expected = token;
                pending = () -> fireIfDue(expected,SystemClock.uptimeMillis());
                view.postDelayed(pending, Math.max(0L,eventTime+HOLD_MS-SystemClock.uptimeMillis()));
                return true;
            case MotionEvent.ACTION_MOVE:
                if (!samePointer(event) || !inside(event) || displaced(event) || !owned()) cancel();
                return true;
            case MotionEvent.ACTION_UP:
                if (!samePointer(event) || !inside(event) || displaced(event) || !owned()) { cancel(); return true; }
                clearPending();
                // If a busy main thread delivered UP before the posted task, honor the real hold.
                // UP may have queued before the deadline while the main thread was busy.
                // Test the actual release timestamp, not the later delivery to this listener.
                fireIfDue(token,event.getEventTime());
                boolean click = gate.release(token, canFire());
                pointer = -1;
                view.setPressed(false);
                if (click) view.performClick(); // preserve the existing accessibility/short action
                return true;
            case MotionEvent.ACTION_POINTER_DOWN:
            case MotionEvent.ACTION_POINTER_UP:
            case MotionEvent.ACTION_CANCEL:
            case MotionEvent.ACTION_OUTSIDE:
                cancel();
                return true;
            default:
                return true;
        }
    }

    @Override public void onViewAttachedToWindow(View v) { }
    @Override public void onViewDetachedFromWindow(View v) { cancel(); }
}
