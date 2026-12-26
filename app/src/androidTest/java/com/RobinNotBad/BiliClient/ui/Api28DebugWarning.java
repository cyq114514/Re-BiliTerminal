package com.RobinNotBad.BiliClient.ui;

import android.app.Instrumentation;
import android.app.UiAutomation;
import android.content.Context;
import android.os.Build;
import android.util.Log;
import android.view.accessibility.AccessibilityNodeInfo;
import android.view.accessibility.AccessibilityWindowInfo;

import com.RobinNotBad.BiliClient.util.DebugWarningPolicy;

import java.util.List;
import java.util.concurrent.atomic.AtomicBoolean;

/** Test APK only. Unknown windows, system permissions and consent prompts must never be dismissed. */
public final class Api28DebugWarning {
    private Api28DebugWarning() {}

    private static final String DIAG_TAG = "AU-QA";
    private static final AtomicBoolean DIAG_LOGGED = new AtomicBoolean();

    // AOSP android-9.0.0_r1 Activity.performStart：Debug 包每进程一次的非 SDK API 提示。
    // 只认目标应用内 active/focused 的 Application 窗口里、与 message 同属一个 windowId 的原样 OK 按钮。
    public static boolean acknowledge(Instrumentation runner) {
        Context target = runner.getTargetContext();
        if (Build.VERSION.SDK_INT != 28 || !"com.RobinNotBad.BiliClient.re.test".equals(target.getPackageName())
                || (target.getApplicationInfo().flags & android.content.pm.ApplicationInfo.FLAG_DEBUGGABLE) == 0) return false;
        if (Build.VERSION.SDK_INT >= 21) {
            return Api21Windows.acknowledge(runner.getUiAutomation(), target);
        }
        return false;
    }

    private static final class Api21Windows {
        static boolean acknowledge(UiAutomation ui, Context target) {
            List<AccessibilityWindowInfo> windows;
            try {
                windows = ui.getWindows();
            } catch (RuntimeException e) {
                windows = null;
            }

            // 主路径：getRootInActiveWindow() 由系统按 active window 解析，天然绑定当前获得焦点的窗口。
            // 仍严格校验：目标包名、root/message/button 三者 windowId 完全一致、原文案与 OK 标签；
            // 若 getWindows() 返回了同 id 窗口，额外要求它是 Application 窗口。
            AccessibilityNodeInfo activeRoot = null;
            try {
                activeRoot = ui.getRootInActiveWindow();
                if (activeRoot != null
                        && DebugWarningPolicy.isActiveRootOwned(activeRoot.getWindowId(),
                                listedTypeForWindow(windows, activeRoot.getWindowId()),
                                AccessibilityWindowInfo.TYPE_APPLICATION)
                        && tryClickOk(activeRoot, target, activeRoot.getWindowId())) {
                    return true;
                }
            } catch (RuntimeException ignored) {
            } finally {
                if (activeRoot != null) activeRoot.recycle();
            }

            // 兜底：窗口切换瞬间 active window 缓存未刷新时 activeRoot 可能为 null；
            // 遍历 getWindows() 仅接受 TYPE_APPLICATION 且 active/focused 的窗口，并校验 root/message/button
            // 与 window.getId() 四者同窗口。
            if (windows != null) {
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
            }
            logDiagnosticOnce(windows, target);
            return false;
        }

        private static int listedTypeForWindow(List<AccessibilityWindowInfo> windows, int windowId) {
            if (windows == null) return -1;
            for (AccessibilityWindowInfo w : windows) {
                if (w != null && w.getId() == windowId) return w.getType();
            }
            return -1;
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
            if (root == null || windowId < 0) return false;
            CharSequence rootPackage = root.getPackageName();
            if (rootPackage == null || !target.getPackageName().contentEquals(rootPackage)) return false;
            if (root.getWindowId() != windowId) return false;

            List<AccessibilityNodeInfo> messageNodes = root.findAccessibilityNodeInfosByText(
                    DebugWarningPolicy.WARNING_SEARCH);
            boolean matchedMessageInWindow = false;
            String matchedMessageText = null;
            try {
                for (AccessibilityNodeInfo node : messageNodes) {
                    if (node == null) continue;
                    CharSequence text = node.getText();
                    if (node.getWindowId() == windowId
                            && target.getPackageName().contentEquals(
                                    node.getPackageName() == null ? "" : node.getPackageName())
                            && DebugWarningPolicy.WARNING_MESSAGE.contentEquals(text == null ? "" : text)) {
                        matchedMessageInWindow = true;
                        matchedMessageText = String.valueOf(text);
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
                    if (!clicked && target.getPackageName().contentEquals(
                            button.getPackageName() == null ? "" : button.getPackageName())
                            && DebugWarningPolicy.isExactDialogButton(
                            windowId, root.getWindowId(), windowId, button.getWindowId(),
                            matchedMessageText,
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

        /** One concise diagnostic line per process only if no strict match was found (AU-QA tag scraped by CI). */
        private static void logDiagnosticOnce(List<AccessibilityWindowInfo> windows, Context target) {
            if (!DIAG_LOGGED.compareAndSet(false, true)) return;
            StringBuilder sb = new StringBuilder("API28_DIAG no strict match pkg=")
                    .append(target.getPackageName());
            if (windows == null) {
                sb.append(" windows=null");
            } else {
                sb.append(" windows=").append(windows.size());
                for (int i = 0; i < windows.size() && i < 8; i++) {
                    AccessibilityWindowInfo w = windows.get(i);
                    if (w == null) { sb.append(" [null]"); continue; }
                    sb.append(" [type=").append(w.getType())
                            .append(" id=").append(w.getId())
                            .append(" active=").append(w.isActive())
                            .append(" focused=").append(w.isFocused());
                    AccessibilityNodeInfo r = null;
                    try {
                        r = w.getRoot();
                        if (r == null) {
                            sb.append(" root=null");
                        } else {
                            sb.append(" rootPkg=").append(r.getPackageName())
                                    .append(" rootWid=").append(r.getWindowId());
                        }
                    } catch (RuntimeException e) {
                        sb.append(" root=err:").append(e.getClass().getSimpleName());
                    } finally {
                        if (r != null) r.recycle();
                    }
                    sb.append("]");
                }
            }
            Log.i(DIAG_TAG, sb.toString());
        }
    }
}
