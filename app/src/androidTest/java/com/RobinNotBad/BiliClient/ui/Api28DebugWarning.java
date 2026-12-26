package com.RobinNotBad.BiliClient.ui;

import android.app.Instrumentation;
import android.app.UiAutomation;
import android.content.Context;
import android.os.Build;
import android.view.accessibility.AccessibilityNodeInfo;
import android.view.accessibility.AccessibilityWindowInfo;

import java.util.List;

/** Test APK only. Unknown windows, system permissions and consent prompts must never be dismissed. */
public final class Api28DebugWarning {
    private Api28DebugWarning() {}
    // AOSP android-9.0.0_r1 Activity.performStart：Debug 包每进程一次的非 SDK API 提示。
    // 只认这一条原样文案的 OK 按钮，其余弹窗（权限等）一概不碰。
    public static boolean acknowledge(Instrumentation runner) {
        Context target = runner.getTargetContext();
        if (Build.VERSION.SDK_INT != 28 || !"com.RobinNotBad.BiliClient.re.test".equals(target.getPackageName())
                || (target.getApplicationInfo().flags & android.content.pm.ApplicationInfo.FLAG_DEBUGGABLE) == 0) return false;
        UiAutomation ui = runner.getUiAutomation();
        AccessibilityNodeInfo root = ui.getRootInActiveWindow();
        try {
            if (tryClickOk(root, target)) return true;
        } finally {
            if (root != null) root.recycle();
        }
        // getRootInActiveWindow() 走 ACTIVE_WINDOW_ID，直接读服务端缓存的 mActiveWindowId / mWindowInfoById，
        // 弹窗窗口已在 WMS 成为焦点而服务端窗口表尚未刷新时，解析出的 windowId 为 INVALID(-1) 从而返回 null。
        // getWindows() 在服务端先执行 ensureWindowsAvailableTimed() 强制同步窗口表并更新 active/focused 窗口；
        // 随后用具体 windowId 调 window.getRoot() 也不依赖 ACTIVE_WINDOW_ID 解析。
        if (Build.VERSION.SDK_INT >= 21) {
            return Api21Windows.acknowledge(ui, target);
        }
        return false;
    }

    private static boolean tryClickOk(AccessibilityNodeInfo root, Context target) {
        if (root == null) return false;
        if (!target.getPackageName().contentEquals(root.getPackageName() == null ? "" : root.getPackageName())) return false;
        String message = "Detected problems with API compatibility\n(visit g.co/dev/appcompat for more info)";
        boolean match = false;
        for (AccessibilityNodeInfo node : root.findAccessibilityNodeInfosByText("Detected problems with API compatibility")) {
            try {
                if (node != null) match |= message.contentEquals(node.getText() == null ? "" : node.getText());
            } finally {
                if (node != null) node.recycle();
            }
        }
        if (!match) return false;
        boolean clicked = false;
        String ok = target.getString(android.R.string.ok);
        for (AccessibilityNodeInfo button : root.findAccessibilityNodeInfosByViewId("android:id/button1")) {
            try {
                if (button == null) continue;
                boolean label = ok.equalsIgnoreCase(String.valueOf(button.getText()))
                        || ok.equalsIgnoreCase(String.valueOf(button.getContentDescription()));
                if (!clicked && label && button.isEnabled() && button.isClickable()) {
                    clicked = button.performAction(AccessibilityNodeInfo.ACTION_CLICK);
                }
            } finally {
                if (button != null) button.recycle();
            }
        }
        return clicked;
    }

    /** Isolates API-21 types so loading this class on API 19 never touches AccessibilityWindowInfo. */
    private static final class Api21Windows {
        static boolean acknowledge(UiAutomation ui, Context target) {
            List<AccessibilityWindowInfo> windows;
            try {
                windows = ui.getWindows();
            } catch (RuntimeException e) {
                return false;
            }
            if (windows == null) return false;
            for (AccessibilityWindowInfo window : windows) {
                if (window == null) continue;
                AccessibilityNodeInfo root = null;
                try {
                    root = window.getRoot();
                    if (tryClickOk(root, target)) return true;
                } catch (RuntimeException ignored) {
                    // 单个窗口节点暂不可读时继续检查其余窗口；下轮重试仍会再试
                } finally {
                    if (root != null) root.recycle();
                }
            }
            return false;
        }
    }
}
