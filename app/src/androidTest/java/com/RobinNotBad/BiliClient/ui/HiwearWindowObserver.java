package com.RobinNotBad.BiliClient.ui;

import android.accessibilityservice.AccessibilityServiceInfo;
import android.app.UiAutomation;

/** Subscribe before a window transition. This is never proof of window ownership. */
public final class HiwearWindowObserver implements AutoCloseable {
    private static final int WINDOWS = AccessibilityServiceInfo.FLAG_RETRIEVE_INTERACTIVE_WINDOWS;
    private final UiAutomation ui;

    private HiwearWindowObserver(UiAutomation ui) { this.ui = ui; }

    private AccessibilityServiceInfo current() {
        AccessibilityServiceInfo info = ui.getServiceInfo();
        if (info == null) throw new AssertionError("window service unavailable");
        return info;
    }

    public static HiwearWindowObserver open(UiAutomation ui) {
        HiwearWindowObserver scope = new HiwearWindowObserver(ui);
        AccessibilityServiceInfo info = scope.current();
        if ((info.flags & WINDOWS) != 0) return null;
        info.flags |= WINDOWS;
        try {
            ui.setServiceInfo(info);
            return scope;
        } catch (RuntimeException | Error failure) {
            // A remote write can take effect even when the call throws.
            try { scope.close(); }
            catch (Throwable cleanup) {
                if (cleanup != failure) failure.addSuppressed(cleanup);
            }
            throw failure;
        }
    }

    /** Re-subscribe once when API 30 holds a stale retired window in the active observer. */
    public static boolean refresh(UiAutomation ui) {
        if (ui == null) return false;
        AccessibilityServiceInfo info = ui.getServiceInfo();
        if (info == null || (info.flags & WINDOWS) == 0) return false;
        try {
            info.flags &= ~WINDOWS;
            ui.setServiceInfo(info);
        } finally {
            info.flags |= WINDOWS;
            ui.setServiceInfo(info);
        }
        return true;
    }

    @Override public void close() {
        AccessibilityServiceInfo info = current();
        if ((info.flags & WINDOWS) != 0) {
            info.flags &= ~WINDOWS;
            ui.setServiceInfo(info);
        }
    }
}
