package com.RobinNotBad.BiliClient.ui;

import android.app.Instrumentation;
import android.app.UiAutomation;
import android.content.Context;
import android.os.Build;
import android.view.accessibility.AccessibilityNodeInfo;
import android.view.accessibility.AccessibilityWindowInfo;

import com.RobinNotBad.BiliClient.util.DebugWarningPolicy;

import java.util.ArrayList;
import java.util.List;

/** Test APK only. Unknown windows, system permissions and consent prompts must never be dismissed. */
public final class Api28DebugWarning {
    private Api28DebugWarning() {}

    // AOSP android-9.0.0_r1 Activity.performStart：Debug 包每进程一次的非 SDK API 提示。
    // 只认目标应用内处于 active/focused 的 Application 窗口里、与 message 同属一个窗口的那一枚原样 OK 按钮。
    public static boolean acknowledge(Instrumentation runner) {
        Context target = runner.getTargetContext();
        if (Build.VERSION.SDK_INT != 28 || !"com.RobinNotBad.BiliClient.re.test".equals(target.getPackageName())
                || (target.getApplicationInfo().flags & android.content.pm.ApplicationInfo.FLAG_DEBUGGABLE) == 0) return false;
        if (Build.VERSION.SDK_INT >= 21) {
            return Api21Windows.acknowledge(runner.getUiAutomation(), target);
        }
        return false;
    }

    /**
     * getWindows() 在服务端先执行 ensureWindowsAvailableTimed() 强制同步窗口表并更新 active/focused；
     * 随后用具体 window.getId() 调 window.getRoot() 不依赖 ACTIVE_WINDOW_ID 的旧缓存解析。
     * 仅遍历目标包 Application 且 active/focused 的窗口，并校验 root/message/button 三者 windowId 一致。
     */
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
                if (!eligibleWindow(window)) continue;
                AccessibilityNodeInfo root = null;
                try {
                    root = window.getRoot();
                    if (!DebugWarningPolicy.isOwnedApplicationWindow(
                            window.getType(), AccessibilityWindowInfo.TYPE_APPLICATION,
                            window.isActive(), window.isFocused(),
                            window.getId(), root == null ? -1 : root.getWindowId(),
                            root == null ? null : root.getPackageName(), target.getPackageName())) {
                        continue;
                    }
                    if (tryClickOk(root, target, window.getId())) return true;
                } catch (RuntimeException ignored) {
                    // 单个窗口节点暂不可读时继续检查其余窗口；下轮重试仍会再试
                } finally {
                    if (root != null) root.recycle();
                }
            }
            return false;
        }

        private static boolean eligibleWindow(AccessibilityWindowInfo window) {
            if (window == null || window.getType() != AccessibilityWindowInfo.TYPE_APPLICATION) return false;
            try {
                return window.isActive() || window.isFocused();
            } catch (RuntimeException e) {
                return false;
            }
        }

        private static boolean tryClickOk(AccessibilityNodeInfo root, Context target, int windowId) {
            if (root == null) return false;
            List<AccessibilityNodeInfo> messageNodes = root.findAccessibilityNodeInfosByText(DebugWarningPolicy.WARNING_SEARCH);
            boolean matchedMessageInWindow = false;
            try {
                for (AccessibilityNodeInfo node : messageNodes) {
                    if (node == null) continue;
                    CharSequence text = node.getText();
                    if (DebugWarningPolicy.WARNING_MESSAGE.contentEquals(text == null ? "" : text)
                            && node.getWindowId() == windowId
                            && root.getWindowId() == windowId
                            && target.getPackageName().contentEquals(
                                    node.getPackageName() == null ? "" : node.getPackageName())) {
                        matchedMessageInWindow = true;
                    }
                }
            } finally {
                for (AccessibilityNodeInfo node : messageNodes) {
                    if (node != null) node.recycle();
                }
            }
            if (!matchedMessageInWindow) return false;

            String ok = target.getString(android.R.string.ok);
            List<AccessibilityNodeInfo> buttons = root.findAccessibilityNodeInfosByViewId("android:id/button1");
            boolean clicked = false;
            for (AccessibilityNodeInfo button : buttons) {
                if (button == null) continue;
                try {
                    if (!clicked && DebugWarningPolicy.isExactDialogButton(
                            windowId, root.getWindowId(), windowId, button.getWindowId(),
                            DebugWarningPolicy.WARNING_MESSAGE,
                            button.getText() == null ? null : String.valueOf(button.getText()),
                            button.getContentDescription() == null ? null : String.valueOf(button.getContentDescription()),
                            ok, button.isEnabled(), button.isClickable())) {
                        clicked = button.performAction(AccessibilityNodeInfo.ACTION_CLICK);
                    }
                } finally {
                    button.recycle();
                }
            }
            return clicked;
        }
    }
}
