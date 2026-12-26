package com.RobinNotBad.BiliClient.ui;

import android.app.Instrumentation;
import android.app.UiAutomation;
import android.content.Context;
import android.os.Build;
import android.util.Log;
import android.view.View;
import android.view.ViewGroup;
import android.view.accessibility.AccessibilityNodeInfo;
import android.view.accessibility.AccessibilityWindowInfo;
import android.widget.Button;
import android.widget.TextView;

import com.RobinNotBad.BiliClient.util.DebugWarningPolicy;

import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.atomic.AtomicBoolean;

/** Test APK only. Unknown windows, system permissions and consent prompts must never be dismissed. */
public final class Api28DebugWarning {
    private Api28DebugWarning() {}

    private static final String DIAG_TAG = "AU-QA";
    private static final AtomicBoolean DIAG_LOGGED = new AtomicBoolean();

    // AOSP android-9.0.0_r1 Activity.performStart：Debug 包每进程一次的非 SDK API 提示。
    // 只认目标应用内持有输入焦点的顶层窗口里、与逐字节原文案同一窗口的原样 OK 按钮。
    public static boolean acknowledge(Instrumentation runner) {
        Context target = runner.getTargetContext();
        if (Build.VERSION.SDK_INT != 28 || !"com.RobinNotBad.BiliClient.re.test".equals(target.getPackageName())
                || (target.getApplicationInfo().flags & android.content.pm.ApplicationInfo.FLAG_DEBUGGABLE) == 0) return false;
        if (Build.VERSION.SDK_INT >= 21) {
            return acknowledge28(runner, target);
        }
        return false;
    }

    private static boolean acknowledge28(Instrumentation runner, Context target) {
        // 主路径：Instrumentation 与目标应用同进程，直接遍历本进程 WindowManagerGlobal 的顶层窗口。
        // 不依赖 API28 上会返回空列表的 UiAutomation.getWindows()，也不依赖可能滞后的 active window 缓存。
        if (tryInProcessDialog(runner, target)) return true;

        UiAutomation ui = runner.getUiAutomation();
        List<AccessibilityWindowInfo> windows;
        try {
            windows = ui.getWindows();
        } catch (RuntimeException e) {
            windows = null;
        }

        // 兜底 1：getRootInActiveWindow() 由系统按 active window 解析，天然绑定当前焦点窗口。
        // 仍严格校验目标包名、root/message/button 三者 windowId 完全一致、原文案与 OK 标签；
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

        // 兜底 2：active root 临时不可用时遍历 getWindows()（仅接受 Application 且 active/focused 窗口，
        // 并校验 root/message/button 与 window.getId() 同窗口）。API28 上该列表可能为空，故只作补充。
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
                } finally {
                    if (root != null) root.recycle();
                }
            }
        }
        logDiagnosticOnce(windows, activeRoot, target);
        return false;
    }

    // ==================== 进程内窗口树严格匹配（主路径） ====================

    private interface RootVisitor {
        boolean visit(View root) throws Exception;
    }

    private static boolean walkInProcessRoots(RootVisitor visitor) {
        try {
            Class<?> wmgClass = Class.forName("android.view.WindowManagerGlobal");
            Method getInstance = wmgClass.getDeclaredMethod("getInstance");
            Object wmg = getInstance.invoke(null);
            Field viewsField = wmgClass.getDeclaredField("mViews");
            viewsField.setAccessible(true);
            Object raw = viewsField.get(wmg);
            if (!(raw instanceof List)) return false;
            List<?> snapshot = new ArrayList<>((List<?>) raw);
            for (Object item : snapshot) {
                if (item instanceof View && visitor.visit((View) item)) return true;
            }
        } catch (Throwable ignored) {
            // ROM 隐藏 API 受限时回落无障碍路径，不影响后续严格校验
        }
        return false;
    }

    private static boolean tryInProcessDialog(Instrumentation runner, final Context target) {
        final boolean[] clicked = {false};
        runner.runOnMainSync(() -> {
            try {
                clicked[0] = walkInProcessRoots(root -> {
                    Context ctx = root.getContext();
                    if (ctx == null || ctx.getPackageName() == null) return false;
                    if (!DebugWarningPolicy.isOwnedRootWindow(
                            ctx.getPackageName().toString(), target.getPackageName(),
                            root.isAttachedToWindow(), root.hasWindowFocus())) return false;
                    if (!root.isShown()) return false;
                    View message = findExactTextView(root, DebugWarningPolicy.WARNING_MESSAGE);
                    if (message == null) return false;
                    View button = findOkButton(root, target.getString(android.R.string.ok));
                    if (button == null) return false;
                    // 命中同一顶层窗口内的精确文案与可用 OK 按钮，且该窗口正持有输入焦点
                    return button.performClick();
                });
            } catch (Throwable ignored) {
                clicked[0] = false;
            }
        });
        return clicked[0];
    }

    private static View findExactTextView(View root, String expected) {
        if (root == null) return null;
        if (root instanceof TextView && ((TextView) root).getText() != null
                && expected.contentEquals(((TextView) root).getText())
                && root.isShown()) {
            return root;
        }
        if (root instanceof ViewGroup) {
            ViewGroup group = (ViewGroup) root;
            for (int i = 0; i < group.getChildCount(); i++) {
                View hit = findExactTextView(group.getChildAt(i), expected);
                if (hit != null) return hit;
            }
        }
        return null;
    }

    private static View findOkButton(View root, String okLabel) {
        if (root == null || okLabel == null || okLabel.isEmpty()) return null;
        if (root.getId() == android.R.id.button1
                && (root instanceof Button || root instanceof TextView)
                && root.isEnabled() && root.isClickable() && root.isShown()) {
            CharSequence text = root instanceof TextView ? ((TextView) root).getText() : null;
            CharSequence desc = root.getContentDescription();
            if ((text != null && okLabel.equalsIgnoreCase(text.toString()))
                    || (desc != null && okLabel.equalsIgnoreCase(desc.toString()))) {
                return root;
            }
        }
        if (root instanceof ViewGroup) {
            ViewGroup group = (ViewGroup) root;
            for (int i = 0; i < group.getChildCount(); i++) {
                View hit = findOkButton(group.getChildAt(i), okLabel);
                if (hit != null) return hit;
            }
        }
        return null;
    }

    // ==================== 无障碍节点路径（兜底） ====================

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
    private static void logDiagnosticOnce(List<AccessibilityWindowInfo> windows,
                                          AccessibilityNodeInfo activeRoot, Context target) {
        if (!DIAG_LOGGED.compareAndSet(false, true)) return;
        StringBuilder sb = new StringBuilder("API28_DIAG no strict match pkg=")
                .append(target.getPackageName())
                .append(" activeRoot=").append(activeRoot != null ? activeRoot.getWindowId() : "null")
                .append(" windows=").append(windows == null ? "null" : windows.size());
        if (windows != null) {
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
                    if (r == null) sb.append(" root=null");
                    else sb.append(" rootPkg=").append(r.getPackageName())
                            .append(" rootWid=").append(r.getWindowId());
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
