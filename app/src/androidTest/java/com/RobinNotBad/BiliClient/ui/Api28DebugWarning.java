package com.RobinNotBad.BiliClient.ui;

import android.app.Instrumentation;
import android.content.Context;
import android.os.Build;
import android.view.accessibility.AccessibilityNodeInfo;

/** Test APK only. Unknown windows, system permissions and consent prompts must never be dismissed. */
public final class Api28DebugWarning {
    private Api28DebugWarning() {}
    // AOSP android-9.0.0_r1 Activity.performStart：Debug 包每进程一次的非 SDK API 提示。
    // 只认这一条原样文案的 OK 按钮，其余弹窗（权限等）一概不碰。
    public static boolean acknowledge(Instrumentation runner) {
        Context target = runner.getTargetContext();
        if (Build.VERSION.SDK_INT != 28 || !"com.RobinNotBad.BiliClient.re.test".equals(target.getPackageName())
                || (target.getApplicationInfo().flags & android.content.pm.ApplicationInfo.FLAG_DEBUGGABLE) == 0) return false;
        AccessibilityNodeInfo root = runner.getUiAutomation().getRootInActiveWindow();
        if (root == null) return false;
        try {
            if (!target.getPackageName().contentEquals(root.getPackageName() == null ? "" : root.getPackageName())) return false;
            String message = "Detected problems with API compatibility\n(visit g.co/dev/appcompat for more info)";
            boolean match = false;
            for (AccessibilityNodeInfo node : root.findAccessibilityNodeInfosByText("Detected problems with API compatibility")) {
                match |= message.contentEquals(node.getText() == null ? "" : node.getText());
                node.recycle();
            }
            if (!match) return false;
            boolean clicked = false;
            String ok = target.getString(android.R.string.ok);
            for (AccessibilityNodeInfo button : root.findAccessibilityNodeInfosByViewId("android:id/button1")) {
                boolean label = ok.equalsIgnoreCase(String.valueOf(button.getText()))
                        || ok.equalsIgnoreCase(String.valueOf(button.getContentDescription()));
                if (!clicked && label && button.isEnabled() && button.isClickable()) {
                    clicked = button.performAction(AccessibilityNodeInfo.ACTION_CLICK);
                }
                button.recycle();
            }
            return clicked;
        } finally {
            root.recycle();
        }
    }
}
