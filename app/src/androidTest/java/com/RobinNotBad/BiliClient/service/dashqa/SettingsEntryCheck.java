package com.RobinNotBad.BiliClient.service.dashqa;

import android.app.Activity;
import android.app.Instrumentation;
import android.content.Context;
import android.content.Intent;
import android.os.SystemClock;
import android.view.accessibility.AccessibilityNodeInfo;
import java.lang.reflect.Method;

/** Exercises the real adapter, single-choice dialog and persisted option on an isolated test install. */
public final class SettingsEntryCheck {
    private SettingsEntryCheck() {}

    private static boolean click(Instrumentation inst, String text) {
        long end = SystemClock.elapsedRealtime() + 7000;
        while (SystemClock.elapsedRealtime() < end) {
            AccessibilityNodeInfo root = inst.getUiAutomation().getRootInActiveWindow();
            if (root != null) {
                for (AccessibilityNodeInfo result : root.findAccessibilityNodeInfosByText(text)) {
                    if (!text.contentEquals(result.getText() == null ? "" : result.getText()) || !result.isVisibleToUser()) continue;
                    AccessibilityNodeInfo target = result;
                    while (target != null && !target.isClickable()) target = target.getParent();
                    if (target != null && target.performAction(AccessibilityNodeInfo.ACTION_CLICK)) {
                        inst.waitForIdleSync();
                        return true;
                    }
                }
            }
            SystemClock.sleep(100);
        }
        return false;
    }
    static void run(Instrumentation inst) throws Exception {
        Context ctx = inst.getTargetContext();
        ClassLoader loader = ctx.getClassLoader();
        Class<?> prefs = loader.loadClass("com.RobinNotBad.BiliClient.util.SharedPreferencesUtil");
        Method getInt = prefs.getMethod("getInt", String.class, int.class);
        Method getBool = prefs.getMethod("getBoolean", String.class, boolean.class);
        // This test-only install explicitly declines the unrelated first-run crash prompt;
        // do not allow an optional network upload or let a modal obscure the setting under test.
        String reportKey = (String) prefs.getField("CRASH_REPORT_ENABLE").get(null);
        prefs.getMethod("putBoolean", String.class, boolean.class).invoke(null, reportKey, false);
        Intent open = new Intent().setClassName(ctx, "com.RobinNotBad.BiliClient.activity.settings.SettingTerminalPlayerActivity")
                .putExtra("settings_group", "解码与渲染").addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
        Activity activity = inst.startActivitySync(open);
        try {
            inst.waitForIdleSync();
            if ((Integer) getInt.invoke(null, "player_dash_core", 0) != 0
                    || (Boolean) getBool.invoke(null, "player_dash_manual_v2", false)
                    || (Boolean) getBool.invoke(null, "player_dash_core_diagnostics", false))
                throw new AssertionError("Expected fresh install: MP4, legacy DASH selection, diagnostics off");
            if (!click(inst, "DASH 实现") || !click(inst, "新版 DASH（索引分段）"))
                throw new AssertionError("Could not select indexed DASH through settings dialog");
            long limit = SystemClock.elapsedRealtime() + 3000;
            while ((Integer) getInt.invoke(null, "player_dash_core", 0) != 1 && SystemClock.elapsedRealtime() < limit) SystemClock.sleep(50);
            if ((Integer) getInt.invoke(null, "player_dash_core", 0) != 1
                    || (Boolean) getBool.invoke(null, "player_dash_manual_v2", false)
                    || (Boolean) getBool.invoke(null, "player_dash_core_diagnostics", false))
                throw new AssertionError("Implementation choice must not enable DASH or diagnostics");
            if (!click(inst, "DASH 实现") || !click(inst, "原版 DASH"))
                throw new AssertionError("Rollback via the same dialog unavailable");
            limit = SystemClock.elapsedRealtime() + 3000;
            while ((Integer) getInt.invoke(null, "player_dash_core", 1) != 0 && SystemClock.elapsedRealtime() < limit) SystemClock.sleep(50);
            if ((Integer) getInt.invoke(null, "player_dash_core", 1) != 0) throw new AssertionError("Legacy rollback not persisted");
        } finally {
            inst.runOnMainSync(activity::finish);
        }
    }
}
