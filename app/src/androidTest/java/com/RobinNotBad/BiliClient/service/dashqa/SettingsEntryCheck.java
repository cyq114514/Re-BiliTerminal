package com.RobinNotBad.BiliClient.service.dashqa;

import android.app.Activity;
import android.app.Instrumentation;
import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;
import android.graphics.Bitmap;
import android.graphics.Rect;
import android.os.Build;
import android.os.Bundle;
import android.os.SystemClock;
import android.view.View;
import android.view.ViewGroup;
import android.view.accessibility.AccessibilityNodeInfo;
import android.widget.CompoundButton;

import com.RobinNotBad.BiliClient.ui.PlayerMoreSortTouch;

import java.io.File;
import java.io.FileOutputStream;
import java.util.List;
import java.lang.reflect.Method;

/** Exercises the real adapter, single-choice dialog and persisted option on an isolated test install. */
public final class SettingsEntryCheck {
    private SettingsEntryCheck() {}

    private static final String ENGINE = "DASH 实现";
    private static final String LEGACY = "原版 DASH";
    private static final String INDEXED = "新版 DASH（索引分段）";
    private static final long CLICK_TIMEOUT_MS = 7000L;

    private static final class Pick {
        final int window;
        final Rect hit;
        Pick(int window, Rect hit) { this.window = window; this.hit = new Rect(hit); }
        boolean same(Pick other) { return other != null && window == other.window && hit.equals(other.hit); }
    }

    /** Only package/class identifiers from a disposable offline guest, never UI text. */
    private static String safeIdentity(CharSequence value) {
        String text = value == null ? "" : value.toString();
        return text.matches("[A-Za-z0-9_.$]+") ? text : "unknown";
    }

    private static String ownership(Instrumentation inst, Activity activity) {
        String[] local = {"local=unavailable"};
        inst.runOnMainSync(() -> {
            View decor = activity.getWindow().getDecorView();
            AccessibilityNodeInfo node = decor.createAccessibilityNodeInfo();
            try {
                local[0] = "activity=" + safeIdentity(activity.getClass().getName())
                        + " focus=" + activity.hasWindowFocus() + " decorFocus=" + decor.hasWindowFocus()
                        + " attached=" + decor.isAttachedToWindow() + " token=" + (decor.getWindowToken() != null)
                        + " shown=" + decor.isShown() + " finishing=" + activity.isFinishing()
                        + " destroyed=" + activity.isDestroyed() + " decorWindow=" + (node == null ? -1 : node.getWindowId());
            } finally { if (node != null) node.recycle(); }
        });
        AccessibilityNodeInfo root = inst.getUiAutomation().getRootInActiveWindow();
        if (root == null) return local[0] + " activeRoot=null";
        try {
            boolean fresh = root.refresh();
            return local[0] + " rootPkg=" + safeIdentity(root.getPackageName())
                    + " rootClass=" + safeIdentity(root.getClassName()) + " rootWindow=" + root.getWindowId()
                    + " rootVisible=" + root.isVisibleToUser() + " rootFresh=" + fresh;
        } finally { root.recycle(); }
    }

    private static String safeOwnership(Instrumentation inst, Activity activity) {
        try { return ownership(inst, activity); }
        catch (Throwable unavailable) { return "ownership=unavailable:" + unavailable.getClass().getSimpleName(); }
    }

    private static Pick exactPick(AccessibilityNodeInfo root, String label) {
        Pick found = null;
        List<AccessibilityNodeInfo> matches = root.findAccessibilityNodeInfosByText(label);
        Rect window = new Rect(); root.getBoundsInScreen(window);
        try {
            for (AccessibilityNodeInfo node : matches) {
                if (!label.contentEquals(node.getText() == null ? "" : node.getText())
                        || !node.isVisibleToUser() || !node.isEnabled() || node.getWindowId() != root.getWindowId()) continue;
                Rect hit = new Rect(); node.getBoundsInScreen(hit);
                AccessibilityNodeInfo clickable = AccessibilityNodeInfo.obtain(node);
                try {
                    while (clickable != null && !clickable.isClickable()) {
                        AccessibilityNodeInfo parent = clickable.getParent();
                        clickable.recycle(); clickable = parent;
                    }
                    if (clickable == null || !clickable.isEnabled() || !clickable.isVisibleToUser()
                            || clickable.getWindowId() != root.getWindowId()) continue;
                    Rect card = new Rect(); clickable.getBoundsInScreen(card);
                    if (!hit.intersect(card) || !hit.intersect(window) || hit.width() < 8 || hit.height() < 8) continue;
                    if (found != null) return null; // no ambiguous visible target
                    found = new Pick(root.getWindowId(), hit);
                } finally { if (clickable != null) clickable.recycle(); }
            }
            return found;
        } finally { for (AccessibilityNodeInfo match : matches) match.recycle(); }
    }

    private static boolean hasShownTitle(AccessibilityNodeInfo root) {
        List<AccessibilityNodeInfo> matches = root.findAccessibilityNodeInfosByText(ENGINE);
        try {
            for (AccessibilityNodeInfo node : matches) {
                if (ENGINE.contentEquals(node.getText() == null ? "" : node.getText())
                        && node.isVisibleToUser() && node.getWindowId() == root.getWindowId()) return true;
            }
            return false;
        } finally { for (AccessibilityNodeInfo match : matches) match.recycle(); }
    }

    private static Pick observedPick(Instrumentation inst, Activity activity, int hostWindow,
                                     String label, boolean dialog) {
        boolean[] live = {false};
        inst.runOnMainSync(() -> {
            View decor = activity.getWindow().getDecorView();
            live[0] = !activity.isFinishing() && !activity.isDestroyed() && decor.isAttachedToWindow()
                    && decor.getWindowToken() != null && decor.isShown();
        });
        if (!live[0]) return null;
        int owned = dialog ? -1 : PlayerMoreSortTouch.currentWindow(inst, activity);
        if (!dialog && (owned < 0 || (hostWindow >= 0 && owned != hostWindow))) return null;
        AccessibilityNodeInfo root = inst.getUiAutomation().getRootInActiveWindow();
        if (root == null) return null;
        try {
            int window = root.getWindowId();
            if (!root.refresh() || !root.isVisibleToUser() || root.getPackageName() == null
                    || !activity.getPackageName().contentEquals(root.getPackageName())) return null;
            if (dialog) {
                // The product uses an actual AdaptiveDialog window. Never act on a
                // different app, a stale settings card, or a dialog missing either choice.
                if (window < 0 || window == hostWindow || !hasShownTitle(root)
                        || exactPick(root, LEGACY) == null || exactPick(root, INDEXED) == null) return null;
            } else if (window != owned || PlayerMoreSortTouch.currentWindow(inst, activity) != owned) return null;
            return exactPick(root, label);
        } finally { root.recycle(); }
    }

    private static Pick stablePick(Instrumentation inst, Activity activity, int hostWindow,
                                   String label, boolean dialog, long end) {
        Pick previous = null;
        while (SystemClock.elapsedRealtime() < end) {
            Pick now = observedPick(inst, activity, hostWindow, label, dialog);
            if (now != null && now.same(previous) && SystemClock.elapsedRealtime() < end) return now;
            previous = now;
            SystemClock.sleep(100);
        }
        throw new AssertionError((dialog ? "Expected actual DASH dialog with both choices unavailable: "
                : "Focused actual DASH implementation card unavailable: ") + label + " " + safeOwnership(inst, activity));
    }

    private static void trace(Instrumentation inst, String line) {
        android.util.Log.i("DASH-QA", line);
        Bundle status = new Bundle(); status.putString("stream", "\n" + line + "\n");
        inst.sendStatus(2, status);
    }

    /** One real card touch and one real option touch. Each original 7s budget
     * includes the observed result, not simply ACTION_CLICK's return value. */
    private static void chooseEngine(Instrumentation inst, Activity activity, String option) {
        long end = SystemClock.elapsedRealtime() + CLICK_TIMEOUT_MS;
        Pick card = stablePick(inst, activity, -1, ENGINE, false, end);
        trace(inst, "DASH_SETTINGS_CARD actual=true window=" + card.window + " bounds=" + card.hit.toShortString());
        // sendStatus can block; reobserve the exact owner and hit bounds after it.
        if (!card.same(observedPick(inst, activity, card.window, ENGINE, false)) || SystemClock.elapsedRealtime() >= end)
            throw new AssertionError("DASH implementation card owner changed before actual touch " + safeOwnership(inst, activity));
        PlayerMoreSortTouch.tap(inst, card.hit);
        Pick dialog = stablePick(inst, activity, card.window, option, true, end);
        end = SystemClock.elapsedRealtime() + CLICK_TIMEOUT_MS;
        trace(inst, "DASH_SETTINGS_DIALOG bothChoices=true host=" + card.window + " dialog=" + dialog.window);
        Pick choice = stablePick(inst, activity, card.window, option, true, end);
        if (choice.window != dialog.window || !choice.same(observedPick(inst, activity, card.window, option, true))
                || SystemClock.elapsedRealtime() >= end)
            throw new AssertionError("DASH choice dialog changed before actual touch " + safeOwnership(inst, activity));
        PlayerMoreSortTouch.tap(inst, choice.hit);
        int previous = -1;
        while (SystemClock.elapsedRealtime() < end) {
            int current = PlayerMoreSortTouch.currentWindow(inst, activity);
            if (current == card.window && previous == current && SystemClock.elapsedRealtime() < end) {
                trace(inst, "DASH_SETTINGS_RETURN actual=true host=" + current + " option="
                        + (LEGACY.equals(option) ? "legacy" : "indexed") + " twoFocused=true");
                return;
            }
            previous = current;
            SystemClock.sleep(100);
        }
        throw new AssertionError("DASH settings owner did not regain actual focus after option touch " + safeOwnership(inst, activity));
    }

    /** Keep the original actual failure frame before finally finishes the Activity. */
    private static boolean failureFrame(Instrumentation inst, Context ctx) {
        if (!"com.RobinNotBad.BiliClient.re.test".equals(ctx.getPackageName())
                || !("goldfish".equals(Build.HARDWARE) || "ranchu".equals(Build.HARDWARE))) return false;
        Bitmap shot = null;
        try {
            shot = inst.getUiAutomation().takeScreenshot();
            if (shot == null) return false;
            try (FileOutputStream file = new FileOutputStream(new File(ctx.getFilesDir(), "dash-settings-failure.png.b64"));
                 android.util.Base64OutputStream encoded = new android.util.Base64OutputStream(file, android.util.Base64.NO_WRAP)) {
                if (!shot.compress(Bitmap.CompressFormat.PNG, 100, encoded)) return false;
            }
            return true;
        } catch (Throwable unavailable) {
            android.util.Log.w("DASH-QA", "DASH settings failure compositor unavailable: " + unavailable.getClass().getSimpleName());
            return false;
        } finally { if (shot != null) shot.recycle(); }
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
    private static boolean dashSwitch(Instrumentation inst, Activity activity, boolean expected, boolean click) throws Exception {
        return dashSwitch(inst,activity,expected,click,null);
    }
    // Only the first initial OFF observation may acknowledge a proved foreign
    // KitKat system HOME or stock Email crash. Every original assertion and its deadline stays.
    private static boolean dashSwitch(Instrumentation inst, Activity activity, boolean expected, boolean click,
                                      KitkatLauncherCrash blocker) throws Exception {
        long end = SystemClock.elapsedRealtime() + CLICK_TIMEOUT_MS;
        while (SystemClock.elapsedRealtime() < end) {
            int owned=PlayerMoreSortTouch.currentWindow(inst, activity);
            if (owned < 0) {
                if (blocker!=null) blocker.whileBlocked(end);
                SystemClock.sleep(100); continue;
            }
            if (blocker!=null) blocker.verifyOwner(owned);
            final boolean[] done = {false};
            inst.runOnMainSync(() -> {
                CompoundButton toggle = findDashSwitch(activity.getWindow().getDecorView());
                if (!activity.hasWindowFocus() || toggle == null || toggle.isChecked() != expected) return;
                if (click) toggle.performClick();
                // CompoundButton toggles before returning; View.performClick's boolean only
                // tells us whether an OnClickListener was registered, not whether it toggled.
                done[0] = true;
            });
            if (done[0]) {
                inst.waitForIdleSync();
                if (blocker!=null && blocker.attempted()) {
                    boolean[] stillOff={false};
                    inst.runOnMainSync(()->{
                        CompoundButton actual=findDashSwitch(activity.getWindow().getDecorView());
                        stillOff[0]=activity.hasWindowFocus()&&actual!=null&&!actual.isChecked();
                    });
                    if(!stillOff[0])throw new AssertionError("original DASH OFF switch changed after known system-app acknowledgement");
                    blocker.originalOffObserved(PlayerMoreSortTouch.currentWindow(inst,activity),end);
                }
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

    static boolean run(Instrumentation inst, boolean launcherAck) throws Exception {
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
        // Close the Activity first and restore preferences even if closing fails.
        // Try-with-resources suppresses cleanup failures onto the original exception,
        // including the failure-frame receipt captured inside the nested catch.
        try (AutoCloseable restore = () -> stored.edit().remove("player_dash_manual_v2").remove("player_dash_core").commit();
             AutoCloseable finish = () -> inst.runOnMainSync(activity::finish)) {
            try {
                inst.waitForIdleSync();
                KitkatLauncherCrash blocker=KitkatLauncherCrash.create(inst,activity,launcherAck);
                if (!dashSwitch(inst, activity, false, false,blocker)) throw new AssertionError("DASH switch does not initially show off");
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
                chooseEngine(inst, activity, LEGACY);
                int legacyCore=stored.getInt("player_dash_core",-1);
                boolean masterAfter=(Boolean)dash.invoke(null);
                if(legacyCore!=0||masterAfter){
                    throw new AssertionError("Selecting legacy DASH changed the master switch: storedCore="+legacyCore
                            +" masterAfter="+masterAfter+" "+safeOwnership(inst,activity));
                }
                if (!dashSwitch(inst, activity, false, true) || !dashSwitch(inst, activity, true, false)
                        || !(Boolean) dash.invoke(null) || (Boolean) indexed.invoke(null))
                    throw new AssertionError("Previously selected legacy DASH was not preserved");
                chooseEngine(inst, activity, INDEXED);
                if (stored.getInt("player_dash_core", -1) != 1 || !(Boolean) indexed.invoke(null)
                        || stored.getBoolean("player_dash_core_diagnostics", false))
                    throw new AssertionError("Indexed selection was not restored or enabled diagnostics");
                return optedInIndexed;
            } catch (Exception | AssertionError firstFailure) {
                String observed = safeOwnership(inst, activity);
                boolean saved = failureFrame(inst, ctx);
                String detail = "DASH_SETTINGS_FAILURE_FRAME saved=" + saved + " " + observed;
                // The raw failure's original cause/message and verdict remain authoritative.
                throw new AssertionError(firstFailure.getMessage() + " | " + detail, firstFailure);
            }
        }
    }
}
