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

    @Test public void undefinedWindowSentinelIsNotAnOwnedApplicationWindow() {
        int invalid=Integer.MAX_VALUE;
        String msg=DebugWarningPolicy.WARNING_MESSAGE;
        assertFalse(DebugWarningPolicy.isOwnedApplicationWindow(1,1,true,true,invalid,invalid,PKG,PKG));
        assertFalse(DebugWarningPolicy.isActiveRootOwned(invalid,1,1));
        assertFalse(DebugWarningPolicy.isExactDialogButton(invalid,invalid,invalid,invalid,msg,"OK",null,"OK",true,true));
        assertTrue(DebugWarningPolicy.isOwnedApplicationWindow(1,1,true,true,0,0,PKG,PKG));
        assertTrue(DebugWarningPolicy.isActiveRootOwned(0,1,1));
        assertTrue(DebugWarningPolicy.isExactDialogButton(0,0,0,0,msg,"OK",null,"OK",true,true));
    }

    @Test public void inProcessRootWindowRequiresRealApplicationTypeTokenAndFocus() {
        // android.view.WindowManager.LayoutParams.TYPE_APPLICATION == 2
        assertTrue(DebugWarningPolicy.isOwnedInProcessApplicationWindow(
                2, 2, true, true, true, true, true, PKG, PKG, PKG));
        assertFalse("unknown window type must be rejected",
                DebugWarningPolicy.isOwnedInProcessApplicationWindow(
                        0, 2, true, true, true, true, true, PKG, PKG, PKG));
        assertFalse("base application/activity window type must not match dialog app type",
                DebugWarningPolicy.isOwnedInProcessApplicationWindow(
                        1, 2, true, true, true, true, true, PKG, PKG, PKG));
        assertFalse("system/input-method window type must be rejected",
                DebugWarningPolicy.isOwnedInProcessApplicationWindow(
                        3, 2, true, true, true, true, true, PKG, PKG, PKG));
        assertFalse("unfocused window must not be clicked",
                DebugWarningPolicy.isOwnedInProcessApplicationWindow(
                        2, 2, true, false, true, true, true, PKG, PKG, PKG));
        assertFalse("detached window must not be clicked",
                DebugWarningPolicy.isOwnedInProcessApplicationWindow(
                        2, 2, false, true, true, true, true, PKG, PKG, PKG));
        assertFalse("hidden window must not be clicked",
                DebugWarningPolicy.isOwnedInProcessApplicationWindow(
                        2, 2, true, true, false, true, true, PKG, PKG, PKG));
        assertFalse("missing application window token must be rejected",
                DebugWarningPolicy.isOwnedInProcessApplicationWindow(
                        2, 2, true, true, true, false, true, PKG, PKG, PKG));
        assertFalse("missing view window token must be rejected",
                DebugWarningPolicy.isOwnedInProcessApplicationWindow(
                        2, 2, true, true, true, true, false, PKG, PKG, PKG));
        assertFalse("params package must match target package",
                DebugWarningPolicy.isOwnedInProcessApplicationWindow(
                        2, 2, true, true, true, true, true, "android", PKG, PKG));
        assertFalse("null params package must be rejected",
                DebugWarningPolicy.isOwnedInProcessApplicationWindow(
                        2, 2, true, true, true, true, true, null, PKG, PKG));
        assertFalse("other root package must not be clicked",
                DebugWarningPolicy.isOwnedInProcessApplicationWindow(
                        2, 2, true, true, true, true, true, PKG, "android", PKG));
        assertFalse(DebugWarningPolicy.isOwnedInProcessApplicationWindow(
                2, 2, true, true, true, true, true, PKG, null, PKG));
        assertFalse(DebugWarningPolicy.isOwnedInProcessApplicationWindow(
                2, 2, true, true, true, true, true, PKG, PKG, "wrong"));
        assertFalse("missing expected type must be rejected",
                DebugWarningPolicy.isOwnedInProcessApplicationWindow(
                        2, -1, true, true, true, true, true, PKG, PKG, PKG));
    }

    @Test public void inProcessDialogRequiresSameTokenShownViewsAndExactIdentity() {
        String msg = DebugWarningPolicy.WARNING_MESSAGE;
        assertTrue(DebugWarningPolicy.isExactInProcessDialog(
                true, true, true, true, true, true, msg, "OK", null, "OK"));
        assertTrue(DebugWarningPolicy.isExactInProcessDialog(
                true, true, true, true, true, true, msg, null, "ok", "OK"));
        assertFalse("different window token must reject",
                DebugWarningPolicy.isExactInProcessDialog(
                        false, true, true, true, true, true, msg, "OK", null, "OK"));
        assertFalse("hidden message must reject",
                DebugWarningPolicy.isExactInProcessDialog(
                        true, false, true, true, true, true, msg, "OK", null, "OK"));
        assertFalse("hidden button must reject",
                DebugWarningPolicy.isExactInProcessDialog(
                        true, true, false, true, true, true, msg, "OK", null, "OK"));
        assertFalse("wrong button id must reject",
                DebugWarningPolicy.isExactInProcessDialog(
                        true, true, true, false, true, true, msg, "OK", null, "OK"));
        assertFalse("disabled button must reject",
                DebugWarningPolicy.isExactInProcessDialog(
                        true, true, true, true, false, true, msg, "OK", null, "OK"));
        assertFalse("unclickable button must reject",
                DebugWarningPolicy.isExactInProcessDialog(
                        true, true, true, true, true, false, msg, "OK", null, "OK"));
        assertFalse("inexact message must reject",
                DebugWarningPolicy.isExactInProcessDialog(
                        true, true, true, true, true, true,
                        "Detected problems with API compatibility", "OK", null, "OK"));
        assertFalse("wrong button label must reject",
                DebugWarningPolicy.isExactInProcessDialog(
                        true, true, true, true, true, true, msg, "Cancel", null, "OK"));
        assertFalse(DebugWarningPolicy.isExactInProcessDialog(
                true, true, true, true, true, true, msg, null, null, "OK"));
    }

    @Test public void buttonAndMessageMustShareExactWindowAndExactLabels() {
        String msg = DebugWarningPolicy.WARNING_MESSAGE;
        assertTrue(DebugWarningPolicy.isActiveRootOwned(42, 1, 1));
        assertFalse("unknown window type must be rejected, never treated as owned",
                DebugWarningPolicy.isActiveRootOwned(42, -1, 1));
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
