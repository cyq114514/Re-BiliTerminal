package com.RobinNotBad.BiliClient.ui;

import android.app.Activity;
import android.app.Instrumentation;
import android.graphics.Rect;
import android.view.View;
import android.view.accessibility.AccessibilityNodeInfo;

/** API19 only: failure metadata, never a screenshot or permission to interact. */
@android.annotation.TargetApi(19)
final class LegacyEntryFocusFailure {
    private LegacyEntryFocusFailure() {}

    private static String rect(Rect r) {
        return r.left + "," + r.top + "," + r.right + "," + r.bottom;
    }

    private static String describeLocal(Activity owner) {
        // A custom legacy Instrumentation has no trustworthy public resumed-state
        // registry. Window focus is not Activity lifecycle; record it separately.
        String state = "owner=" + owner.hasWindowFocus() + "," + owner.isFinishing()
                + "," + owner.isDestroyed() + ",unknown";
        View decor = owner.getWindow().peekDecorView();
        if (decor == null) return state + " decor=none";
        Rect visible = new Rect(), frame = new Rect();
        boolean global = decor.getGlobalVisibleRect(visible);
        decor.getWindowVisibleDisplayFrame(frame);
        return state + " decor=" + decor.isAttachedToWindow() + "," + decor.isShown()
                + "," + decor.hasWindowFocus() + "," + (decor.getWindowToken() != null)
                + "," + decor.getWidth() + "," + decor.getHeight() + "," + global
                + "," + rect(visible) + "," + rect(frame);
    }

    private static String activeRoot(Instrumentation inst, Activity owner) {
        AccessibilityNodeInfo node = inst.getUiAutomation().getRootInActiveWindow();
        if (node == null) return "none";
        try {
            if (!node.refresh()) return "stale";
            CharSequence pkg = node.getPackageName();
            // Only fixed categories. Do not read or emit root text or raw package.
            String group = pkg == null ? "unknown" : owner.getPackageName().contentEquals(pkg) ? "app"
                    : "android".contentEquals(pkg) ? "android"
                    : "com.android.systemui".contentEquals(pkg) ? "systemui"
                    : ("com.android.launcher".contentEquals(pkg) || "com.android.launcher2".contentEquals(pkg)
                    || "com.android.launcher3".contentEquals(pkg)) ? "launcher" : "other";
            Rect bounds = new Rect();
            node.getBoundsInScreen(bounds);
            return node.getWindowId() + "," + group + "," + node.isVisibleToUser() + "," + rect(bounds);
        } finally {
            node.recycle();
        }
    }

    static void observe(AssertionError rejected, Instrumentation inst, Activity owner,
                        boolean round, boolean[] last) {
        try {
            String[] localState = {"owner=unknown decor=unknown"};
            try {
                inst.runOnMainSync(() -> {
                    try { localState[0] = describeLocal(owner); }
                    catch (Throwable unavailable) { /* main-thread probe must never replace failure */ }
                });
            } catch (Throwable unavailable) { /* original assertion remains authoritative */ }
            String root = "unknown";
            try { root = activeRoot(inst, owner); }
            catch (Throwable unavailable) { /* no active-root claim */ }
            // Last poll is from the original 10s gate. The following metadata is
            // sampled after the failure and cannot identify its exact visible frame.
            // API19 has no public interactive-window registry: root bounds only.
            rejected.addSuppressed(new IllegalStateException(
                    "OFFLINE_ENTRY_FOCUS_EVIDENCE post-failure sdk=19 shape=" + (round ? "round" : "square")
                    + " last=" + last[0] + "," + last[1] + "," + last[2] + "," + last[3]
                    + " " + localState[0] + " activeRoot=" + root + " png=false"));
        } catch (Throwable unavailable) { /* preserve original failure, no raw exception details */ }
    }
}
