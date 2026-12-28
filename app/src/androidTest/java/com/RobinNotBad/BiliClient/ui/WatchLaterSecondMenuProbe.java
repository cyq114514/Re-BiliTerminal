package com.RobinNotBad.BiliClient.ui;

import android.app.Dialog;
import android.app.Instrumentation;
import android.view.MotionEvent;
import android.view.View;
import android.view.Window;

import androidx.appcompat.view.WindowCallbackWrapper;

import com.RobinNotBad.BiliClient.R;
import com.RobinNotBad.BiliClient.activity.user.WatchLaterActivity;

import java.lang.reflect.Field;

/** Red-only observations for the API19 round 1.8x second-menu repro.
 * No listener replacement, product callback invocation, or extra touch. The
 * temporary window observer delegates each actual event once and is retired
 * before awaiting the distinct menu. A missing observation is unknown. */
final class WatchLaterSecondMenuProbe {
    private final Instrumentation inst;
    private final WatchLaterActivity activity;
    private final View host;
    private Dialog oldMenu;
    private Field menuField;
    private boolean oldExact, installed, restored;
    private Window.Callback original, wrapper;
    private volatile long downTime = -1;
    private int x, y;
    private View row;
    private int downs, ups, cancels, wrongPoint, handledDown, handledUp;
    private int downPressed = 2, heldPressed = 2;
    private int nullRoot, hostRoot, otherRoot, matched;
    private boolean awaiting;
    // kind:flags. Kind 0 absent, 1 prior exact menu, 2 another menu, 3 unknown.
    // Flags: showing, attached, visible, token, focus, visible/tokened list.
    private String before = "3:0", downState = "3:0", held = "3:0", upState = "3:0",
            after = "3:0", end = "3:0";

    WatchLaterSecondMenuProbe(Instrumentation inst, WatchLaterActivity activity, View lastRoot) {
        this.inst = inst;
        this.activity = activity;
        host = activity.getWindow().getDecorView();
        main(() -> {
            try {
                menuField = WatchLaterActivity.class.getDeclaredField("itemMenu");
                menuField.setAccessible(true); // app-owned field, never mutate it
                Dialog prior = (Dialog) menuField.get(activity);
                if (prior != null && prior.getWindow() != null
                        && prior.getWindow().peekDecorView() == lastRoot) {
                    oldMenu = prior;
                    oldExact = true;
                }
            } catch (ReflectiveOperationException | RuntimeException unavailable) {
                menuField = null;
            }
        });
    }

    private void main(Runnable read) {
        try { inst.runOnMainSync(read); }
        catch (RuntimeException unavailable) { /* Diagnostic remains unknown. */ }
    }

    private String sample() {
        if (menuField == null) return "3:0";
        try {
            Dialog menu = (Dialog) menuField.get(activity);
            if (menu == null) return "0:0";
            View decor = menu.getWindow() == null ? null : menu.getWindow().peekDecorView();
            View list = decor == null ? null : decor.findViewById(R.id.dialog_list);
            int flags = menu.isShowing() ? 1 : 0;
            if (decor != null) {
                if (decor.isAttachedToWindow()) flags |= 2;
                if (decor.isShown()) flags |= 4;
                if (decor.getWindowToken() != null) flags |= 8;
                if (decor.hasWindowFocus()) flags |= 16;
                if (list != null && list.isShown() && list.getWindowToken() != null) flags |= 32;
            }
            return (oldExact && menu == oldMenu ? "1:" : "2:") + flags;
        } catch (ReflectiveOperationException | RuntimeException unavailable) {
            return "3:0";
        }
    }

    void begin(View targetRow, int expectedX, int expectedY) {
        row = targetRow;
        x = expectedX;
        y = expectedY;
        main(() -> {
            before = sample();
            Window window = activity.getWindow();
            original = window.getCallback();
            if (original == null) return;
            wrapper = new WindowCallbackWrapper(original) {
                @Override public boolean dispatchTouchEvent(MotionEvent event) {
                    int action = event.getActionMasked();
                    boolean ours = event.getDownTime() == downTime;
                    if (ours && (action == MotionEvent.ACTION_DOWN || action == MotionEvent.ACTION_UP
                            || action == MotionEvent.ACTION_CANCEL)) {
                        if (event.getPointerCount() != 1 || Math.abs(event.getRawX() - x) > 1
                                || Math.abs(event.getRawY() - y) > 1) wrongPoint++;
                        if (action == MotionEvent.ACTION_DOWN) downs++;
                        else if (action == MotionEvent.ACTION_UP) ups++;
                        else cancels++;
                    }
                    boolean handled = super.dispatchTouchEvent(event);
                    if (ours && action == MotionEvent.ACTION_DOWN) {
                        if (handled) handledDown++;
                        downPressed = row != null && row.isPressed() ? 1 : 0;
                        downState = sample();
                    } else if (ours && action == MotionEvent.ACTION_UP) {
                        if (handled) handledUp++;
                        upState = sample();
                    }
                    return handled;
                }
            };
            window.setCallback(wrapper);
            installed = window.getCallback() == wrapper;
        });
    }

    void arm(long expectedDownTime) { downTime = expectedDownTime; }

    void held() {
        main(() -> {
            heldPressed = row != null && row.isPressed() ? 1 : 0;
            held = sample();
        });
    }

    void finishGesture() {
        inst.runOnMainSync(() -> {
            Window window = activity.getWindow();
            if (wrapper != null && window.getCallback() == wrapper) {
                window.setCallback(original);
                if (window.getCallback() != original)
                    throw new AssertionError("second-menu observer could not retire");
            }
            restored = installed && window.getCallback() == original;
            after = sample();
        });
    }

    void awaiting() { awaiting = true; }
    void poll(View root) {
        if (root == null) nullRoot++;
        else if (root == host) hostRoot++;
        else otherRoot++;
    }
    void matched() { matched++; }

    // Called only while propagating the existing failure. No evidence for a pass.
    String failure(String prefix) {
        if (!awaiting) return null;
        main(() -> end = sample());
        return "WL_SECOND_MENU " + prefix + " old=" + flag(oldExact)
                + " install=" + flag(installed) + " restore=" + flag(restored)
                + " before=" + before + " down=" + downState + " held=" + held
                + " up=" + upState + " after=" + after + " end=" + end
                + " pressed=" + downPressed + "," + heldPressed
                + " events=" + downs + "," + ups + "," + cancels + "," + wrongPoint
                + "," + handledDown + "," + handledUp
                + " polls=" + nullRoot + "," + hostRoot + "," + otherRoot + "," + matched;
    }

    private static int flag(boolean yes) { return yes ? 1 : 0; }
}
