package com.RobinNotBad.BiliClient.util;

import static org.junit.Assert.*;

import org.junit.Test;

public class DebugWarningPolicyTest {
    private static final String PKG = "com.RobinNotBad.BiliClient.re.test";

    @Test public void ownedWindowRequiresApplicationTypeActiveFocusAndMatchingWindowId() {
        assertTrue(DebugWarningPolicy.isOwnedApplicationWindow(
                1, 1, true, false, 42, 42, PKG, PKG));
        assertTrue(DebugWarningPolicy.isOwnedApplicationWindow(
                1, 1, false, true, 42, 42, PKG, PKG));
        // 非 Application 窗口（输入法、系统弹窗等）
        assertFalse(DebugWarningPolicy.isOwnedApplicationWindow(
                3, 1, true, true, 42, 42, PKG, PKG));
        // 非 active 也非 focused：后台窗口或正在移除的窗口不得操作
        assertFalse(DebugWarningPolicy.isOwnedApplicationWindow(
                1, 1, false, false, 42, 42, PKG, PKG));
        // root 属于另一个窗口（陈旧 root / 跨窗口缓存）
        assertFalse(DebugWarningPolicy.isOwnedApplicationWindow(
                1, 1, true, true, 42, 41, PKG, PKG));
        // 包名不符
        assertFalse(DebugWarningPolicy.isOwnedApplicationWindow(
                1, 1, true, true, 42, 42, "android", PKG));
        assertFalse(DebugWarningPolicy.isOwnedApplicationWindow(
                1, 1, true, true, -1, -1, PKG, PKG));
    }

    @Test public void inProcessRootWindowRequiresTargetPackageAttachedAndFocused() {
        assertTrue(DebugWarningPolicy.isOwnedRootWindow(PKG, PKG, true, true));
        assertFalse("unfocused window must not be clicked", DebugWarningPolicy.isOwnedRootWindow(PKG, PKG, true, false));
        assertFalse("detached window must not be clicked", DebugWarningPolicy.isOwnedRootWindow(PKG, PKG, false, true));
        assertFalse("other package must not be clicked", DebugWarningPolicy.isOwnedRootWindow("android", PKG, true, true));
        assertFalse(DebugWarningPolicy.isOwnedRootWindow(null, PKG, true, true));
        assertFalse(DebugWarningPolicy.isOwnedRootWindow(PKG, "wrong", true, true));
    }

    @Test public void buttonAndMessageMustShareExactWindowAndExactLabels() {
        String msg = DebugWarningPolicy.WARNING_MESSAGE;
        assertTrue(DebugWarningPolicy.isActiveRootOwned(42, 1, 1));
        assertTrue("list lag absent entry falls back to active root semantics", DebugWarningPolicy.isActiveRootOwned(42, -1, 1));
        assertFalse("system window listed for same id must reject", DebugWarningPolicy.isActiveRootOwned(42, 3, 1));
        assertFalse("input method window listed for same id must reject", DebugWarningPolicy.isActiveRootOwned(42, 2, 1));
        assertFalse("invalid root window id must reject", DebugWarningPolicy.isActiveRootOwned(-1, -1, 1));
        assertTrue(DebugWarningPolicy.isExactDialogButton(
                42, 42, 42, 42, msg, "OK", null, "OK", true, true));
        assertTrue(DebugWarningPolicy.isExactDialogButton(
                42, 42, 42, 42, msg, null, "ok", "OK", true, true));

        // message 在窗口 42，button1 却在另一个窗口 43：严禁跨窗口误点别的弹窗按钮
        assertFalse(DebugWarningPolicy.isExactDialogButton(
                42, 42, 42, 43, msg, "OK", null, "OK", true, true));
        // message 属于不同窗口
        assertFalse(DebugWarningPolicy.isExactDialogButton(
                42, 42, 43, 42, msg, "OK", null, "OK", true, true));
        // 文案不完全一致（如只匹配子串或多一段内容）
        assertFalse(DebugWarningPolicy.isExactDialogButton(
                42, 42, 42, 42, msg + " extra", "OK", null, "OK", true, true));
        assertFalse(DebugWarningPolicy.isExactDialogButton(
                42, 42, 42, 42, "Detected problems with API compatibility", "OK", null, "OK", true, true));
        // 非 OK 按钮 / 禁用 / 不可点击 / null 文案
        assertFalse(DebugWarningPolicy.isExactDialogButton(
                42, 42, 42, 42, msg, "Cancel", null, "OK", true, true));
        assertFalse(DebugWarningPolicy.isExactDialogButton(
                42, 42, 42, 42, msg, "null", "null", "OK", true, true));
        assertFalse(DebugWarningPolicy.isExactDialogButton(
                42, 42, 42, 42, msg, "OK", null, "OK", false, true));
        assertFalse(DebugWarningPolicy.isExactDialogButton(
                42, 42, 42, 42, msg, "OK", null, "OK", true, false));
    }
}
