package com.RobinNotBad.BiliClient.ui;

import android.app.Activity;
import android.app.Instrumentation;
import android.app.UiAutomation;
import android.graphics.Bitmap;
import android.graphics.Rect;
import android.view.View;
import android.view.accessibility.AccessibilityNodeInfo;
import android.view.accessibility.AccessibilityWindowInfo;

import java.util.concurrent.atomic.AtomicReference;

/** One post-rejection observation on the signed-out Standard emulator. Never authorizes input. */
@android.annotation.TargetApi(29)
final class RoundWindowFailure {
    private RoundWindowFailure() {}

    private static String rect(Rect r) {
        return r.left + "," + r.top + "," + r.right + "," + r.bottom;
    }

    private static String root(Activity a, AccessibilityNodeInfo node) {
        if (node == null) return "none";
        try {
            boolean fresh = node.refresh();
            CharSequence pkg = node.getPackageName();
            String group = pkg == null ? "unknown" : a.getPackageName().contentEquals(pkg) ? "app"
                    : "android".contentEquals(pkg) ? "android"
                    : "com.android.systemui".contentEquals(pkg) ? "systemui" : "other";
            return node.getWindowId() + "," + group + "," + fresh + "," + node.isVisibleToUser();
        } finally {
            node.recycle();
        }
    }

    private static String window(Activity a, AccessibilityWindowInfo w) {
        Rect bounds = new Rect();
        w.getBoundsInScreen(bounds);
        return w.getId() + "," + w.getType() + "," + w.getLayer() + "," + w.isActive()
                + "," + w.isFocused() + "," + rect(bounds) + "," + root(a, w.getRoot());
    }

    private static boolean shot(Instrumentation inst, String name) {
        try {
            Bitmap frame = inst.getUiAutomation().takeScreenshot();
            if (frame == null) return false;
            try {
                PlayerMoreSortTouch.save(inst, name, false, frame);
                return true;
            } finally { frame.recycle(); }
        } catch (Exception | AssertionError | OutOfMemoryError unavailable) {
            return false;
        }
    }

    static void overlap(AssertionError failure, Instrumentation inst, Activity a, Rect path,
                        AccessibilityWindowInfo owner, AccessibilityWindowInfo other, int check) {
        try {
            boolean saved = shot(inst, "round-entry-window-rejected");
            failure.addSuppressed(new IllegalStateException("WINDOW_EVIDENCE entry check=" + check
                    + " path=" + rect(path) + " owner=" + window(a, owner) + " other=" + window(a, other)
                    + " png=" + saved));
        } catch (Throwable ignored) { /* retain original path assertion */ }
    }

    private static String decor(Activity a, View view, Activity resumed) {
        if (view == null) return "none";
        Rect visible = new Rect(), frame = new Rect();
        boolean local = view.getGlobalVisibleRect(visible);
        view.getWindowVisibleDisplayFrame(frame);
        return (a == resumed) + "," + a.isDestroyed() + "," + a.isFinishing() + ","
                + view.isAttachedToWindow() + "," + view.hasWindowFocus() + "," + view.isShown()
                + "," + (view.getWindowToken() != null) + "," + view.getMeasuredWidth() + ","
                + view.getMeasuredHeight() + "," + view.getWidth() + "," + view.getHeight()
                + "," + local + "," + rect(visible) + "," + rect(frame);
    }

    static void retired(AssertionError failure, Instrumentation inst, Activity old, View prior,
                        int oldId, AtomicReference<Activity> resumed) {
        try {
            boolean saved = shot(inst, "round-sort-retirement-rejected");
            String[] state = new String[1];
            inst.runOnMainSync(() -> {
                Activity next = resumed.get();
                View current = next == null ? null : next.getWindow().peekDecorView();
                state[0] = "old=" + oldId + " prior=" + decor(old, prior, next)
                        + " sameClass=" + (next != null && next.getClass() == old.getClass())
                        + " current=" + decor(next, current, next);
            });
            // The primary error retains the actual last registry snapshot. Do not rebind.
            UiAutomation ui = inst.getUiAutomation();
            failure.addSuppressed(new IllegalStateException("WINDOW_EVIDENCE sort " + state[0]
                    + " active=" + root(old, ui.getRootInActiveWindow()) + " png=" + saved));
        } catch (Throwable ignored) { /* diagnostic only, including teardown races */ }
    }
}
