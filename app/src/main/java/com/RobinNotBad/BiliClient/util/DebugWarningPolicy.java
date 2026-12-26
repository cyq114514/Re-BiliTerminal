package com.RobinNotBad.BiliClient.util;

/**
 * Pure decision rules for the API 28 debug hidden-API warning helper in androidTest.
 * Kept free of Android imports so JVM tests verify window ownership without a device.
 * Only androidTest references it at runtime; the repository's broad
 * {@code -keep class com.RobinNotBad.BiliClient.** {*;}} rule retains this tiny pure class
 * in release builds as well (no Android state, side effects or secrets).
 */
public final class DebugWarningPolicy {
    public static final String WARNING_SEARCH = "Detected problems with API compatibility";
    public static final String WARNING_MESSAGE =
            "Detected problems with API compatibility\n(visit g.co/dev/appcompat for more info)";

    private DebugWarningPolicy() {
    }

    /** Window must be an active/focused application window and root must belong to that exact window. */
    public static boolean isOwnedApplicationWindow(int windowType, int expectedApplicationType,
                                                   boolean active, boolean focused,
                                                   int windowId, int rootWindowId,
                                                   CharSequence rootPackage, String expectedPackage) {
        return expectedPackage != null && !expectedPackage.isEmpty()
                && windowType == expectedApplicationType
                && (active || focused)
                && windowId >= 0
                && rootWindowId == windowId
                && rootPackage != null
                && expectedPackage.contentEquals(rootPackage);
    }

    /** In-process top-level window tree ownership: target package, attached, and this window holds input focus. */
    public static boolean isOwnedRootWindow(String rootPackage, String expectedPackage,
                                            boolean attached, boolean focused) {
        return expectedPackage != null && !expectedPackage.isEmpty()
                && attached && focused
                && rootPackage != null && expectedPackage.contentEquals(rootPackage);
    }

    /**
     * Active-window root already comes from the system's active window. If getWindows() lists that
     * window id, it must be a normal application window; a missing list entry (accessibility cache
     * lag on API 28) is not evidence of a non-application owner because the active-root query and
     * exact target-package checks already passed.
     *
     * @param listedWindowType matching window type from getWindows(), or -1 when absent from the list
     */
    public static boolean isActiveRootOwned(int rootWindowId, int listedWindowType,
                                            int expectedApplicationType) {
        if (rootWindowId < 0) return false;
        return listedWindowType < 0 || listedWindowType == expectedApplicationType;
    }

    /** Root, message node and OK button must all live in the exact same window and match exact AOSP strings. */
    public static boolean isExactDialogButton(int windowId, int rootWindowId, int messageWindowId,
                                              int buttonWindowId, String messageText,
                                              String buttonText, String buttonContentDescription,
                                              String expectedOkLabel, boolean enabled, boolean clickable) {
        if (windowId < 0 || rootWindowId != windowId || messageWindowId != windowId
                || buttonWindowId != windowId) return false;
        if (!WARNING_MESSAGE.equals(messageText)) return false;
        if (expectedOkLabel == null || expectedOkLabel.isEmpty()) return false;
        boolean label = expectedOkLabel.equalsIgnoreCase(buttonText)
                || expectedOkLabel.equalsIgnoreCase(buttonContentDescription);
        return label && enabled && clickable;
    }
}
