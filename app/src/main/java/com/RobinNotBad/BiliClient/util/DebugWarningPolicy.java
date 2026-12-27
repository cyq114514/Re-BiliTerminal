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

    /** AccessibilityNodeInfo uses MAX_VALUE as an undefined window, not a
     * real identity. Zero can be a legitimate first window. */
    private static boolean concreteWindow(int id) {
        return id >= 0 && id != Integer.MAX_VALUE;
    }

    /** Window must be an active/focused application window and root must belong to that exact window. */
    public static boolean isOwnedApplicationWindow(int windowType, int expectedApplicationType,
                                                   boolean active, boolean focused,
                                                   int windowId, int rootWindowId,
                                                   CharSequence rootPackage, String expectedPackage) {
        return expectedPackage != null && !expectedPackage.isEmpty()
                && windowType == expectedApplicationType
                && (active || focused)
                && concreteWindow(windowId)
                && rootWindowId == windowId
                && rootPackage != null
                && expectedPackage.contentEquals(rootPackage);
    }

    /**
     * In-process top-level window ownership: the real WindowManager.LayoutParams must declare the
     * expected application window type, belong to the target package and carry a non-null
     * application window token; the root must also be attached to a real view window token, shown,
     * and hold input focus.
     */
    public static boolean isOwnedInProcessApplicationWindow(int windowType, int expectedWindowType,
                                                            boolean attached, boolean focused,
                                                            boolean shown,
                                                            boolean hasApplicationWindowToken,
                                                            boolean hasViewWindowToken,
                                                            CharSequence windowPackage,
                                                            CharSequence rootPackage,
                                                            String expectedPackage) {
        return expectedPackage != null && !expectedPackage.isEmpty()
                && expectedWindowType >= 0 && windowType == expectedWindowType
                && attached && focused && shown
                && hasApplicationWindowToken && hasViewWindowToken
                && windowPackage != null && expectedPackage.contentEquals(windowPackage)
                && rootPackage != null && expectedPackage.contentEquals(rootPackage);
    }

    /**
     * In-process dialog identity: message and OK button must live on the same window token as the
     * owned root, the button must be the exact AOSP button1 id, both views shown, and the exact
     * warning text plus OK label must match.
     */
    public static boolean isExactInProcessDialog(boolean sameWindowToken, boolean messageShown,
                                                 boolean buttonShown, boolean buttonIdOk,
                                                 boolean enabled, boolean clickable,
                                                 String messageText, String buttonText,
                                                 String buttonContentDescription,
                                                 String expectedOkLabel) {
        if (!sameWindowToken || !messageShown || !buttonShown || !buttonIdOk) return false;
        if (!WARNING_MESSAGE.equals(messageText)) return false;
        if (expectedOkLabel == null || expectedOkLabel.isEmpty()) return false;
        boolean label = expectedOkLabel.equalsIgnoreCase(buttonText)
                || expectedOkLabel.equalsIgnoreCase(buttonContentDescription);
        return label && enabled && clickable;
    }

    /**
     * Active-window root already comes from the system's active window. It is accepted only when
     * getWindows() explicitly lists that id as an application window; unknown/missing list entries
     * (-1) are rejected instead of being treated as owned.
     *
     * @param listedWindowType matching window type from getWindows(), or -1 when absent from the list
     */
    public static boolean isActiveRootOwned(int rootWindowId, int listedWindowType,
                                            int expectedApplicationType) {
        return concreteWindow(rootWindowId)
                && expectedApplicationType >= 0
                && listedWindowType >= 0
                && listedWindowType == expectedApplicationType;
    }

    /** Root, message node and OK button must all live in the exact same window and match exact AOSP strings. */
    public static boolean isExactDialogButton(int windowId, int rootWindowId, int messageWindowId,
                                              int buttonWindowId, String messageText,
                                              String buttonText, String buttonContentDescription,
                                              String expectedOkLabel, boolean enabled, boolean clickable) {
        if (!concreteWindow(windowId) || rootWindowId != windowId || messageWindowId != windowId
                || buttonWindowId != windowId) return false;
        if (!WARNING_MESSAGE.equals(messageText)) return false;
        if (expectedOkLabel == null || expectedOkLabel.isEmpty()) return false;
        boolean label = expectedOkLabel.equalsIgnoreCase(buttonText)
                || expectedOkLabel.equalsIgnoreCase(buttonContentDescription);
        return label && enabled && clickable;
    }
}
