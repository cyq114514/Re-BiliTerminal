package com.RobinNotBad.BiliClient.ui;

import android.app.Activity;
import android.app.Instrumentation;
import android.app.UiAutomation;
import android.graphics.Rect;
import android.view.View;
import android.view.accessibility.AccessibilityNodeInfo;
import android.view.accessibility.AccessibilityWindowInfo;

import java.util.concurrent.atomic.AtomicReference;

/** Post-failure geometry and ownership only. Never authorizes input or captures a screen. */
@android.annotation.TargetApi(29)
final class RoundWindowFailure {
    private RoundWindowFailure() {}

    private static String rect(Rect r) {
        return r.left + "," + r.top + "," + r.right + "," + r.bottom;
    }

    private static String root(Activity a, AccessibilityNodeInfo node) {
        if (node == null) return "none";
        try {
            // Never inspect root text/content, even for an apparently owned window.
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

    static void overlap(AssertionError failure, Instrumentation unused, Activity a, Rect path,
                        AccessibilityWindowInfo owner, AccessibilityWindowInfo other, int check) {
        try {
            // Geometry comes from the rejected registry observation; root refreshes
            // happen after failure and may no longer describe that instant.
            // An API30 compositor screenshot can include unseen foreign overlays.
            failure.addSuppressed(new IllegalStateException("WINDOW_EVIDENCE post-failure entry check=" + check
                    + " path=" + rect(path) + " owner=" + window(a, owner) + " other=" + window(a, other)
                    + " png=false"));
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
            // This is a new, post-timeout observation, not the rejected instant.
            failure.addSuppressed(new IllegalStateException("WINDOW_EVIDENCE post-failure sort " + state[0]
                    + " active=" + root(old, ui.getRootInActiveWindow()) + " png=false"));
        } catch (Throwable ignored) { /* diagnostic only, including teardown races */ }
    }
}
