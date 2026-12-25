package com.RobinNotBad.BiliClient.service.dashqa;

import android.app.Activity;
import android.app.Instrumentation;
import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;
import android.os.SystemClock;
import android.view.View;
import android.view.ViewGroup;
import android.view.accessibility.AccessibilityNodeInfo;
import android.widget.CompoundButton;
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
    private static CompoundButton findDashSwitch(View view) {
        if (view instanceof CompoundButton && view.isShown()
                && "启用 DASH 播放".contentEquals(((CompoundButton) view).getText()))
            return (CompoundButton) view;
        if (view instanceof ViewGroup) {
            ViewGroup group = (ViewGroup) view;
            for (int i = 0; i < group.getChildCount(); i++) {
                CompoundButton match = findDashSwitch(group.getChildAt(i));
                if (match != null) return match;
            }
        }
        return null;
    }

    // Query and click the actual Android CompoundButton. Older Android accessibility bridges
    // do not consistently expose the checkable state of this Material widget.
    private static boolean dashSwitch(Instrumentation inst, Activity activity, boolean expected, boolean click) {
        long end = SystemClock.elapsedRealtime() + 7000;
        while (SystemClock.elapsedRealtime() < end) {
            final boolean[] done = {false};
            inst.runOnMainSync(() -> {
                CompoundButton toggle = findDashSwitch(activity.getWindow().getDecorView());
                if (toggle == null || toggle.isChecked() != expected) return;
                if (click) toggle.performClick();
                // CompoundButton toggles before returning; View.performClick's boolean only
                // tells us whether an OnClickListener was registered, not whether it toggled.
                done[0] = true;
            });
            if (done[0]) {
                inst.waitForIdleSync();
                return true;
            }
            SystemClock.sleep(100);
        }
        return false;
    }

    static void requireFreshOff(Instrumentation inst) throws Exception {
        ClassLoader loader = inst.getTargetContext().getClassLoader();
        Class<?> helper = loader.loadClass("com.RobinNotBad.BiliClient.util.IjkBackend");
        SharedPreferences prefs = (SharedPreferences) loader
                .loadClass("com.RobinNotBad.BiliClient.util.SharedPreferencesUtil")
                .getMethod("getSharedPreferences").invoke(null);
        if (prefs.contains("player_dash_manual_v2") || prefs.contains("player_dash_core")
                || prefs.getBoolean("player_dash_parallel_prefetch", false)
                || prefs.getBoolean("player_dash_core_diagnostics", false)
                || !Boolean.FALSE.equals(helper.getMethod("dashEnabled").invoke(null))
                || !Boolean.FALSE.equals(helper.getMethod("useIndexedDash").invoke(null))) {
            throw new AssertionError("Expected fresh settings to leave DASH and diagnostics off");
        }
    }

    static boolean run(Instrumentation inst) throws Exception {
        Context ctx = inst.getTargetContext();
        ClassLoader loader = ctx.getClassLoader();
        Class<?> prefs = loader.loadClass("com.RobinNotBad.BiliClient.util.SharedPreferencesUtil");
        Class<?> backend = loader.loadClass("com.RobinNotBad.BiliClient.util.IjkBackend");
        Method dash = backend.getMethod("dashEnabled");
        Method indexed = backend.getMethod("useIndexedDash");
        SharedPreferences stored = (SharedPreferences) prefs.getMethod("getSharedPreferences").invoke(null);
        requireFreshOff(inst);
        // This test-only install explicitly declines the unrelated first-run crash prompt;
        // do not allow an optional network upload or let a modal obscure the setting under test.
        String reportKey = (String) prefs.getField("CRASH_REPORT_ENABLE").get(null);
        prefs.getMethod("putBoolean", String.class, boolean.class).invoke(null, reportKey, false);
        Intent open = new Intent().setClassName(ctx, "com.RobinNotBad.BiliClient.activity.settings.SettingTerminalPlayerActivity")
                .putExtra("settings_group", "解码与渲染").addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
        Activity activity = inst.startActivitySync(open);
        try {
            inst.waitForIdleSync();
            if (!dashSwitch(inst, activity, false, false)) throw new AssertionError("DASH switch does not initially show off");
            requireFreshOff(inst); // Binding the screen may not persist defaults over existing settings.
            if (!dashSwitch(inst, activity, false, true) || !dashSwitch(inst, activity, true, false)
                    || !stored.getBoolean("player_dash_manual_v2", false) || stored.contains("player_dash_core")
                    || !(Boolean) dash.invoke(null) || !(Boolean) indexed.invoke(null))
                throw new AssertionError("Manual opt-in did not select the default indexed engine");
            boolean optedInIndexed = (Boolean) indexed.invoke(null);
            if (!dashSwitch(inst, activity, true, true) || !dashSwitch(inst, activity, false, false)
                    || !stored.contains("player_dash_manual_v2")
                    || (Boolean) dash.invoke(null) || (Boolean) indexed.invoke(null))
                throw new AssertionError("Explicitly disabling DASH did not take effect");
            // Distinguish an unavailable real setting/dialog from actual stored-value
            // corruption. The two original clicks and all assertions remain required.
            boolean engineOpened=click(inst,"DASH 实现");
            boolean legacyChosen=engineOpened&&click(inst,"原版 DASH");
            int legacyCore=stored.getInt("player_dash_core",-1);
            boolean masterAfter=(Boolean)dash.invoke(null);
            if(!engineOpened||!legacyChosen||legacyCore!=0||masterAfter){
                boolean[] focus={false};inst.runOnMainSync(()->focus[0]=activity.hasWindowFocus());
                throw new AssertionError("Selecting legacy DASH changed the master switch: actualEngineOpened="+engineOpened
                        +" actualLegacyChosen="+legacyChosen+" storedCore="+legacyCore+" masterAfter="+masterAfter
                        +" settingWindowFocus="+focus[0]);
            }
            if (!dashSwitch(inst, activity, false, true) || !dashSwitch(inst, activity, true, false)
                    || !(Boolean) dash.invoke(null) || (Boolean) indexed.invoke(null))
                throw new AssertionError("Previously selected legacy DASH was not preserved");
            if (!click(inst, "DASH 实现") || !click(inst, "新版 DASH（索引分段）")
                    || stored.getInt("player_dash_core", -1) != 1 || !(Boolean) indexed.invoke(null)
                    || stored.getBoolean("player_dash_core_diagnostics", false))
                throw new AssertionError("Indexed selection was not restored or enabled diagnostics");
            return optedInIndexed;
        } finally {
            inst.runOnMainSync(activity::finish);
            stored.edit().remove("player_dash_manual_v2").remove("player_dash_core").commit();
        }
    }
}
