package com.RobinNotBad.BiliClient.ui;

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
import android.util.Base64;
import android.util.Base64OutputStream;
import android.view.InputDevice;
import android.view.KeyEvent;
import android.view.accessibility.AccessibilityNodeInfo;
import android.view.MotionEvent;
import android.view.View;
import android.view.ViewGroup;
import android.view.inputmethod.InputMethodManager;
import android.widget.CompoundButton;
import android.widget.EditText;
import android.widget.TextView;

import java.io.File;
import java.io.FileOutputStream;
import java.util.List;

/** Framework-only runner, including Dalvik. See scripts/ui/settings-acceptance.sh.
 * The same test APK drives two independently built versions of the target app.
 * No app classes or resource IDs are linked into the test. Use explicit Runnable classes:
 * the API19 baseline run hit NoClassDefFoundError on a synthetic lambda, whereas this
 * existing framework runner's KitKat suite uses explicit callback classes. */
final class SettingsAcceptance {
    private static final String BASE = "com.RobinNotBad.BiliClient.";
    private static final String TITLE = "启用 DASH 播放";
    private static final String DASH = "player_dash_manual_v2";
    private final Instrumentation runner;
    private final Context target;
    private String prefix;
    private volatile Activity resumedMenu;
    private boolean acknowledgedApiWarning;
    private boolean warningRecorded;
    private int clickTargetPx = 12;
    private void status(String message) {
        Bundle b = new Bundle(); b.putString("stream", "\nSETTINGS " + prefix + " " + message + "\n");
        runner.sendStatus(0, b);
    }
    private final java.util.ArrayDeque<String> lifecycle = new java.util.ArrayDeque<String>();

    private synchronized void record(String event) {
        if (lifecycle.size() >= 10) lifecycle.removeFirst();
        lifecycle.addLast(event);
    }
    private synchronized String recent() { return lifecycle.toString(); }

    private void observeMenu() {
        final android.app.Application application =
                (android.app.Application) target.getApplicationContext();
        if (Build.VERSION.SDK_INT == 19 || Build.VERSION.SDK_INT == 28) {
            android.accessibilityservice.AccessibilityServiceInfo info = runner.getUiAutomation().getServiceInfo();
            info.flags |= android.accessibilityservice.AccessibilityServiceInfo.FLAG_REPORT_VIEW_IDS;
            if (Build.VERSION.SDK_INT == 19)
                info.flags |= android.accessibilityservice.AccessibilityServiceInfo.FLAG_INCLUDE_NOT_IMPORTANT_VIEWS;
            runner.getUiAutomation().setServiceInfo(info);
        }
        application.registerActivityLifecycleCallbacks(new android.app.Application.ActivityLifecycleCallbacks() {
            @Override public void onActivityCreated(Activity a, Bundle state) { record("create:" + a.getLocalClassName()); }
            @Override public void onActivityStarted(Activity a) { }
            @Override public void onActivityResumed(Activity a) {
                record("resume:" + a.getLocalClassName());
                if ((BASE + "activity.MenuActivity").equals(a.getClass().getName())) resumedMenu = a;
            }
            @Override public void onActivityPaused(Activity a) { record("pause:" + a.getLocalClassName()); }
            @Override public void onActivityStopped(Activity a) { }
            @Override public void onActivitySaveInstanceState(Activity a, Bundle state) { }
            @Override public void onActivityDestroyed(Activity a) { record("destroy:" + a.getLocalClassName()); }
        });
        runner.getUiAutomation().setOnAccessibilityEventListener(new android.app.UiAutomation.OnAccessibilityEventListener() {
            @Override public void onAccessibilityEvent(android.view.accessibility.AccessibilityEvent event) {
                if (event.getEventType() != android.view.accessibility.AccessibilityEvent.TYPE_WINDOW_STATE_CHANGED) return;
                if (target.getPackageName().contentEquals(event.getPackageName() == null ? "" : event.getPackageName()))
                    record("window:" + event.getClassName()); // Never capture text, extras, or external windows.
            }
        });
    }

    SettingsAcceptance(Instrumentation runner) {
        this.runner = runner;
        target = runner.getTargetContext();
    }

    void run(Bundle args) throws Exception {
        // Instrumentation.onCreate starts its thread before Application.onCreate completes.
        runner.waitForIdleSync();
        check((BASE + "re.test").equals(target.getPackageName())
                && ("goldfish".equals(Build.HARDWARE) || "ranchu".equals(Build.HARDWARE)),
                "requires disposable debug emulator");
        String phase = args.getString("phase");
        check("before".equals(phase) || "after".equals(phase) || "cold".equals(phase), "phase");
        boolean before = "before".equals(phase);
        int scale = Integer.parseInt(args.getString("scale"));
        prefix = phase + "-" + scale;
        boolean watch = !"phone".equals(args.getString("shape"));
        boolean round = "round".equals(args.getString("shape"));
        if (watch && !"legacy-square".equals(args.getString("shape"))) {
            check(Build.VERSION.SDK_INT >= 23
                    && target.getResources().getConfiguration().isScreenRound() == round, "Wear shape");
        }

        SharedPreferences prefs = target.getSharedPreferences("default", Context.MODE_PRIVATE);
        check(prefs.getLong("mid", 0L) == 0L, "requires empty account");
        if (before && scale == 100) {
            check(!prefs.contains(DASH), "fresh DASH must be unset");
            // An existing, signed-out user who already declined reporting in the pinned
            // baseline. Keep the current generation disabled too; this is NOT a first-run
            // consent test or a test of resetting an old opt-out to a new default.
            SharedPreferences.Editor seed = prefs.edit();
            for (java.util.Map.Entry<String, Boolean> entry : SettingsUpgradeConsentFixture.declined().entrySet()) {
                seed.putBoolean(entry.getKey(), entry.getValue());
            }
            check(seed.putBoolean("setup", true).putBoolean("crash_report_notice_121", true)
                    .putBoolean("disclaimer_shown", true)
                    .putBoolean("hiwear_announcement_auto_check", false).putBoolean("update_check_on_start", false)
                    .putBoolean("night_reminder_enable", false).putBoolean("ui_rotatory_enable", true)
                    .putInt("update_log_seen_code", Integer.MAX_VALUE).putString("menu_sort", "settings")
                    .putBoolean("player_ui_round", round).putBoolean("player_dash", true)
                    .putInt("player_dash_core", 0).putFloat("dpi", 1f).commit(), "seed");
        }
        check(SettingsUpgradeConsentFixture.isExplicitlyDeclined(prefs.getAll()),
                "signed-out settings fixture must keep both generations explicitly opted out");
        check(prefs.getFloat("dpi", -1f) == scale / 100f, "persisted scale / legacy integer conversion");
        check(prefs.getInt("player_dash_core", -1) == 0, "explicit original engine lost");
        boolean enabled = !before && !"cold".equals(phase) && scale != 150;
        checkDash(prefs, enabled, !before);
        if ("cold".equals(phase)) {
            check(prefs.getBoolean("use_system_image_picker", false), "explicit picker choice lost after process restart");
            return;
        }

        observeMenu();
        Activity menu = runner.startActivitySync(new Intent()
                .setClassName(target, BASE + "activity.MenuActivity")
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_CLEAR_TASK));
        View menuEntry = menuSettings(menu, watch);
        Activity home = open(resumedMenu == null ? menu : resumedMenu, menuEntry, "SettingMainActivity");
        View scroll = await(home, "scrollView", null);
        check(home.getResources().getDisplayMetrics().densityDpi == (int) (160 * (scale / 100f)),
                "app density not applied");
        capture("home", watch);
        if (!before) {
            exerciseScroll(home, scroll);
            capture("scrolled", watch);
            runner.runOnMainSync(new Runnable() {
                @Override public void run() { scroll.scrollTo(0, 0); }
            });
        }
        // Keep the historical high-scale homepage as evidence even if its search layout was cropped.
        if (!before || scale == 100) {
            Activity search = open(home, await(home, "searchSetting", null), "SettingSearchActivity");
            EditText input = (EditText) await(search, "searchInput", null);
            runner.runOnMainSync(new Runnable() {
                @Override public void run() {
                    input.setText(TITLE);
                    input.clearFocus();
                    ((InputMethodManager) search.getSystemService(Context.INPUT_METHOD_SERVICE))
                            .hideSoftInputFromWindow(input.getWindowToken(), 0);
                }
            });
            View result = await(search, "resultTitle", TITLE);
            capture("search", watch);
            Activity player = open(search, result, "SettingTerminalPlayerActivity");
            CompoundButton button = (CompoundButton) await(player, "setting_switch", TITLE);
            check(button.isChecked() == enabled, "incorrect DASH switch");
            capture("player", watch);
            if (!before) {
                tap(button);
                runner.waitForIdleSync();
                checkDash(prefs, !enabled, true);
                check(button.isChecked() != enabled, "unchanged switch");
                capture("toggled", watch);
                exerciseEngineChoice(search, prefs, watch);
                exerciseImagePickerSwitch(search, prefs, scale);
            }
        }

        SharedPreferences.Editor next = prefs.edit();
        if (before && scale == 180) {
            // Simulate an old import which decoded 1.0 as an integer just before upgrading.
            next.putBoolean(DASH, true).putInt("dpi", 1);
        } else {
            next.putFloat("dpi", scale == 100 ? 1.5f : scale == 150 ? 1.8f : 1f);
        }
        check(next.commit(), "persist before process death");
    }

    private void exerciseImagePickerSwitch(Activity search, SharedPreferences prefs, int scale) {
        final String title = "使用系统图片选择器";
        final String key = "use_system_image_picker";
        boolean previous = scale == 150;
        check(prefs.contains(key) == (scale != 100) && prefs.getBoolean(key, false) == previous,
                "legacy install must default to built-in; explicit choices must survive a restart");
        runner.sendKeyDownUpSync(KeyEvent.KEYCODE_BACK);
        final EditText input = (EditText) await(search, "searchInput", null);
        runner.runOnMainSync(new Runnable() {
            @Override public void run() {
                input.setText(title);
                input.clearFocus();
                ((InputMethodManager) search.getSystemService(Context.INPUT_METHOD_SERVICE))
                        .hideSoftInputFromWindow(input.getWindowToken(), 0);
            }
        });
        Activity pref = open(search, await(search, "resultTitle", title), "SettingPrefActivity");
        CompoundButton button = (CompoundButton) await(pref, "setting_switch", title);
        check(button.isChecked() == previous, "picker switch displayed stale state");
        tap(button);
        runner.waitForIdleSync();
        check(button.isChecked() != previous && prefs.getBoolean(key, previous) != previous, "picker switch failed");
        status("image picker switch tapped: optIn=" + !previous);
    }

    /** Navigate back through the actual search list, open the adaptive dialog, physically pick
     * both values and verify the consumer, not just the visible label. Only disposable Debug data. */
    private void exerciseEngineChoice(Activity search, SharedPreferences prefs, boolean watch) throws Exception {
        runner.sendKeyDownUpSync(KeyEvent.KEYCODE_BACK);
        EditText input = (EditText) await(search, "searchInput", null);
        runner.runOnMainSync(new Runnable() {
            @Override public void run() {
                input.setText("DASH 实现");
                input.clearFocus();
                ((InputMethodManager) search.getSystemService(Context.INPUT_METHOD_SERVICE))
                        .hideSoftInputFromWindow(input.getWindowToken(), 0);
            }
        });
        Activity player = open(search, await(search, "resultTitle", "DASH 实现"), "SettingTerminalPlayerActivity");
        View row = await(player, "setting_open_name", "DASH 实现");
        tap(row);
        runner.waitForIdleSync();
        // The dialog has a separate window from the Activity decor.
        clickTargetPx = Math.max(12, Math.round(12f * player.getResources().getDisplayMetrics().density));
        Rect indexed = dialogOption("新版 DASH（索引分段）");
        if (Build.VERSION.SDK_INT >= 29) {
            capture("engine-choice-start", watch);
            assertOptionCanBeRead("新版 DASH（索引分段）");
            indexed = dialogOption("新版 DASH（索引分段）");
        }
        capture("engine-choice", watch);
        // The screen capture waits; RecyclerView may have finished a smooth scroll since the
        // last observation. Never tap a position obtained before a capture/settling interval.
        indexed = dialogOption("新版 DASH（索引分段）");
        status("tap indexed at " + indexed.toShortString());
        gesture(indexed.centerX(), indexed.centerY(), indexed.centerY());
        SystemClock.sleep(450);
        if (!player.hasWindowFocus()) capture("engine-choice-indexed-result", watch);
        await(player, "setting_open_name", "DASH 实现");
        Class<?> backend = target.getClassLoader().loadClass(BASE + "util.IjkBackend");
        check(prefs.getInt("player_dash_core", -1) == 1
                && ((Boolean) backend.getMethod("useIndexedDash").invoke(null)) == prefs.getBoolean(DASH, false),
                "engine choice or disabled-DASH policy not applied: stored=" + prefs.getInt("player_dash_core", -1)
                        + " dash=" + prefs.getBoolean(DASH, false) + " indexed=" + backend.getMethod("useIndexedDash").invoke(null));
        tap(await(player, "setting_open_name", "DASH 实现"));
        Rect original = dialogOption("原版 DASH");
        status("tap original at " + original.toShortString());
        gesture(original.centerX(), original.centerY(), original.centerY());
        SystemClock.sleep(450);
        if (!player.hasWindowFocus()) capture("engine-choice-original-result", watch);
        await(player, "setting_open_name", "DASH 实现");
        check(prefs.getInt("player_dash_core", -1) == 0
                && !(Boolean) backend.getMethod("useIndexedDash").invoke(null), "DASH engine not restored");
    }

    /** The accessibility node may keep its entire text even if only one character is drawn.
     * Count only complete lines actually laid out and visible inside the ancestor clip. If a
     * label scrolls, cover it with real short swipes. Capture the original and final view. */
    @android.annotation.TargetApi(29)
    private void assertOptionCanBeRead(final String label) {
        final java.util.BitSet seen = new java.util.BitSet(label.length());
        final Rect viewport = new Rect();
        int[] best = {0};
        for (int i = 0; i <= 24; i++) {
            runner.waitForIdleSync();
            runner.runOnMainSync(new Runnable() {
                @Override public void run() {
                    Readback29.sample(label, target.getPackageName(), seen, viewport, best);
                }
            });
            if (seen.nextClearBit(0) >= label.length()) return;
            check(!viewport.isEmpty(), "no visible choice viewport");
            int shift = Math.max(2, Math.min(16, viewport.height() / 5));
            int direction = i < 12 ? 1 : -1;
            gesture(viewport.centerX(), viewport.centerY() + direction * shift,
                    viewport.centerY() - direction * shift);
            SystemClock.sleep(120);
        }
        throw new AssertionError("choice not fully readable: " + seen.cardinality() + "/" + label.length()
                + " visible chars; best snapshot " + best[0]);
    }

    // The SDK29 WindowInspector reference is isolated so the API19 verifier never resolves it
    // while loading the instrumented app. No hidden APIs or product instrumentation hooks.
    @android.annotation.TargetApi(29)
    private static final class Readback29 {
        static void sample(String label, String pkg, java.util.BitSet seen, Rect viewport, int[] best) {
            for (View decor : android.view.inspector.WindowInspector.getGlobalWindowViews()) {
                if (!decor.hasWindowFocus() || !pkg.equals(decor.getContext().getPackageName())) continue;
                View v = find(decor, 0, label);
                if (!(v instanceof TextView)) continue;
                TextView text = (TextView) v;
                android.text.Layout layout = text.getLayout();
                Rect visible = new Rect();
                if (layout == null || !text.getLocalVisibleRect(visible)) continue;
                View host = text;
                while (host.getParent() instanceof View) {
                    if (host.canScrollVertically(1) || host.canScrollVertically(-1)) break;
                    host = (View) host.getParent();
                }
                Rect outer = new Rect();
                if (host.getGlobalVisibleRect(outer)) {
                    int[] xy = new int[2];
                    host.getRootView().getLocationOnScreen(xy);
                    outer.offset(xy[0], xy[1]);
                    viewport.set(outer);
                }
                int readable = 0;
                int x = text.getCompoundPaddingLeft() - text.getScrollX();
                int y = text.getTotalPaddingTop() - text.getScrollY();
                for (int line = 0; line < layout.getLineCount(); line++) {
                    if (layout.getEllipsisCount(line) != 0) continue;
                    // Tolerate a single rasterization pixel, not truncation of glyphs or lines.
                    if (layout.getLineLeft(line) + x < visible.left - 1
                            || layout.getLineRight(line) + x > visible.right + 1
                            || layout.getLineTop(line) + y < visible.top - 1
                            || layout.getLineBottom(line) + y > visible.bottom + 1) continue;
                    int a = layout.getLineStart(line), b = layout.getLineEnd(line);
                    if (a >= 0 && b > a && b <= label.length()) {
                        seen.set(a, b);
                        readable += b - a;
                    }
                }
                best[0] = Math.max(best[0], readable);
                return;
            }
        }
    }

    // Reuse the same onscreen target and real touch path in other compact-screen fixtures.
    void tapVisibleChoice(String label) {
        Rect targetRect = dialogOption(label);
        gesture(targetRect.centerX(), targetRect.centerY(), targetRect.centerY());
        runner.waitForIdleSync();
    }

    void setChoiceTouchDensity(float density) {
        clickTargetPx = Math.max(12, Math.round(12f * density));
    }

    void tapVisibleChoice(String label, Activity owner) {
        Rect targetRect = choiceWithinScreen(label, owner);
        gesture(targetRect.centerX(), targetRect.centerY(), targetRect.centerY());
        runner.waitForIdleSync();
    }

    void awaitVisibleChoice(String label, Activity owner) {
        choiceWithinScreen(label, owner);
    }

    private Rect choiceWithinScreen(String label, Activity owner) {
        Rect targetRect = dialogOption(label);
        check(OfflineFeedDeviceEvidence.inside(owner, targetRect.centerX(), targetRect.centerY()),
                "choice touch is outside the actual logical screen: " + label);
        return targetRect;
    }

    /** Observe a choice in an exact previously identified dialog only. Existing
     * baseline runner calls retain their original behavior. No touch is injected here. */
    Rect awaitOwnedChoice(String label, int expectedWindow, int minTargetPx) {
        check(expectedWindow >= 0, "choice dialog owner missing");
        int previous = clickTargetPx;
        clickTargetPx = Math.max(12, minTargetPx);
        try { return dialogOption(label, expectedWindow); }
        finally { clickTargetPx = previous; }
    }

    private Rect dialogOption(String label) {
        return dialogOption(label, -1);
    }

    private Rect dialogOption(String label, int expectedWindow) {
        // Ordinary SettingsAcceptance and the already-accepted image test retain
        // their original scan exactly. This only bounds the new five-choice
        // budget walk, including its optional scrolling heading.
        OwnedBudgetTraversal walk = expectedWindow >= 0 ? new OwnedBudgetTraversal(label, expectedWindow) : null;
        long deadline = SystemClock.uptimeMillis() + (walk == null ? 8500 : 18000);
        Rect last = null, largest = new Rect();
        String geometry = "";
        int settled = 0, pages = 0;
        do {
            SystemClock.sleep(150);
            AccessibilityNodeInfo root = runner.getUiAutomation().getRootInActiveWindow();
            if (root == null) continue;
            try {
                if (!target.getPackageName().contentEquals(root.getPackageName() == null ? "" : root.getPackageName()))
                    continue;
                // Never scroll or return a candidate from a different dialog.
                if (expectedWindow >= 0 && (!root.refresh() || root.getWindowId() != expectedWindow
                        || !root.isVisibleToUser() || !target.getPackageName().contentEquals(
                        root.getPackageName() == null ? "" : root.getPackageName()))) continue;
                // Reject the background Activity while the Dialog is appearing.
                if (!hasDialogCancel(root)) continue;
                Rect clip = new Rect();
                root.getBoundsInScreen(clip);
                if (Build.VERSION.SDK_INT == 19 && geometry.isEmpty()) {
                    StringBuilder boxes = new StringBuilder(" root=").append(clip.toShortString());
                    for (String key : new String[]{"dialog_root", "dialog_card", "dialog_list", "dialog_buttons"}) {
                        Rect got = new Rect();
                        for (AccessibilityNodeInfo v : root.findAccessibilityNodeInfosByViewId(
                                target.getPackageName() + ":id/" + key)) {
                            v.getBoundsInScreen(got); v.recycle();
                        }
                        boxes.append(" ").append(key).append("=").append(got.toShortString());
                    }
                    for (AccessibilityNodeInfo n : root.findAccessibilityNodeInfosByText("取消")) {
                        if ("取消".contentEquals(n.getText()==null ? "" : n.getText())) {
                            Rect c = new Rect(); n.getBoundsInScreen(c); boxes.append(" cancel=").append(c.toShortString());
                        }
                        n.recycle();
                    }
                    geometry = boxes.toString();
                    status("choice geometry" + geometry); // only fixed control bounds; no arbitrary text
                }
                for (AccessibilityNodeInfo cancel : root.findAccessibilityNodeInfosByText("取消")) {
                    Rect c = new Rect(); cancel.getBoundsInScreen(c);
                    if ("取消".contentEquals(cancel.getText() == null ? "" : cancel.getText()) && !c.isEmpty())
                        clip.bottom = Math.min(clip.bottom, c.top - 2);
                    cancel.recycle();
                }
                List<AccessibilityNodeInfo> nodes = root.findAccessibilityNodeInfosByText(label);
                Rect candidate = null;
                for (AccessibilityNodeInfo node : nodes) {
                    Rect bounds = new Rect();
                    node.getBoundsInScreen(bounds);
                    if (label.contentEquals(node.getText() == null ? "" : node.getText())
                            && node.isVisibleToUser() && bounds.intersect(clip)) {
                        // A legacy node reports its un-clipped center even under the fixed cancel
                        // button. Intersect its real scrolling ancestors; partial 1px slivers are
                        // not a touch target. If missing, expose the row and query a fresh tree.
                        AccessibilityNodeInfo parent = node.getParent();
                        while (parent != null) {
                            Rect ancestor = new Rect();
                            parent.getBoundsInScreen(ancestor);
                            boolean drawable = !ancestor.isEmpty() && bounds.intersect(ancestor);
                            AccessibilityNodeInfo next = drawable ? parent.getParent() : null;
                            parent.recycle();
                            parent = next;
                            if (!drawable) { bounds.setEmpty(); break; }
                        }
                        if (bounds.height() > largest.height()) largest.set(bounds);
                        if (bounds.width() >= clickTargetPx && bounds.height() >= clickTargetPx)
                            candidate = bounds;
                    }
                    node.recycle();
                }
                if (candidate != null) {
                    if (candidate.equals(last)) settled++; else { last = new Rect(candidate); settled = 1; }
                    if (settled >= 3) {
                        if (walk != null) walk.reached(candidate);
                        return candidate;
                    }
                } else {
                    last = null; settled = 0;
                    if (walk != null) {
                        if (!walk.advance(root, clip)) break;
                    } else {
                        boolean older = "原版 DASH".equals(label);
                        int action = ((pages++ / 3) % 2 == 0) == older
                                ? AccessibilityNodeInfo.ACTION_SCROLL_BACKWARD : AccessibilityNodeInfo.ACTION_SCROLL_FORWARD;
                        scrollChoices(root, action);
                    }
                }
            } finally {
                root.recycle();
            }
        } while (SystemClock.uptimeMillis() < deadline);
        AssertionError failure = new AssertionError("dialog option not reachable: " + label + " minTouchPx=" + clickTargetPx
                + " maxVisible=" + largest.toShortString() + geometry);
        if (walk != null) {
            // Emit only the fixed synthetic walk state, on a best-effort basis.
            // A diagnostic failure, including OOM, must never replace this
            // original acceptance assertion or attach arbitrary exception text.
            try { walk.receipt("failed " + walk.diagnostic()); }
            catch (Throwable diagnosticUnavailable) { /* preserve the original failure */ }
        }
        throw failure;
    }

    /** Follow actual, observable scrolling of exactly the budget Dialog RecyclerView.
     * No coordinate guesses, direct adapter positioning or preference writes.
     * A supported action with unchanged rows is NOT a successful advance.
     */
    private final class OwnedBudgetTraversal {
        private final String[] fixedLabels = {"音频缓存上限", "自动", "16MB", "32MB", "64MB", "80MB"};
        private final String label;
        private final int windowId;
        private int action = AccessibilityNodeInfo.ACTION_SCROLL_FORWARD;
        private int actions, changes, stableCount, missingCount;
        private boolean reversed;
        private String lastSignature, beforeAction;
        private long sentAt;
        private String lastViewport = "unobserved", lastReason = "not-started";

        OwnedBudgetTraversal(String label, int windowId) {
            this.label = label;
            this.windowId = windowId;
        }

        private void receipt(String message) {
            // Only these fixed synthetic controls and geometry, no arbitrary node text.
            try {
                android.util.Log.i("AU-QA", "AUDIO_BUDGET_CHOICE label=" + label + " dialog="
                        + windowId + " " + message);
            } catch (Throwable diagnosticUnavailable) {
                // Never replace a device assertion or alter the real traversal
                // result when a fixed diagnostic cannot be recorded.
            }
        }

        private String visibleRows(AccessibilityNodeInfo list, Rect viewport) {
            StringBuilder signature = new StringBuilder();
            for (String fixed : fixedLabels) {
                for (AccessibilityNodeInfo node : list.findAccessibilityNodeInfosByText(fixed)) {
                    try {
                        Rect bounds = new Rect();
                        node.getBoundsInScreen(bounds);
                        if (fixed.contentEquals(node.getText() == null ? "" : node.getText())
                                && node.getWindowId() == windowId && node.isVisibleToUser()
                                && bounds.intersect(viewport)) {
                            signature.append(fixed).append('@').append(bounds.toShortString()).append(';');
                        }
                    } finally { node.recycle(); }
                }
            }
            return signature.toString();
        }

        boolean advance(AccessibilityNodeInfo root, Rect clip) {
            List<AccessibilityNodeInfo> lists = root.findAccessibilityNodeInfosByViewId(
                    target.getPackageName() + ":id/dialog_list");
            try {
                AccessibilityNodeInfo exact = null;
                Rect viewport = new Rect();
                for (AccessibilityNodeInfo list : lists) {
                    if (list.getWindowId() != windowId || !list.isVisibleToUser()) continue;
                    Rect bounds = new Rect();
                    list.getBoundsInScreen(bounds);
                    if (!bounds.intersect(clip)) continue;
                    if (exact != null) {
                        lastReason = "ambiguous-list";
                        receipt(lastReason);
                        return false;
                    }
                    exact = list;
                    viewport.set(bounds);
                }
                if (exact == null) {
                    lastViewport = clip.toShortString();
                    lastReason = "no-visible-exact-list";
                    if (++missingCount < 4) return true;
                    try { receipt(lastReason + " clip=" + clip.toShortString()); }
                    catch (Throwable diagnosticUnavailable) { /* no diagnostic, same failure */ }
                    return false;
                }
                String rows = visibleRows(exact, viewport);
                lastViewport = viewport.toShortString();
                if (rows.isEmpty()) {
                    // A stale/squeezed hierarchy is not evidence of an endpoint.
                    lastReason = "no-visible-known-rows";
                    if (++missingCount < 4) return true;
                    try { receipt(lastReason + " viewport=" + lastViewport + " actions=" + actions); }
                    catch (Throwable diagnosticUnavailable) { /* no diagnostic, same failure */ }
                    return false;
                }
                missingCount = 0;
                String signature = lastViewport + ":" + rows;
                if (beforeAction != null) {
                    if (!signature.equals(beforeAction)) {
                        changes++;
                        try { receipt("progress step=" + actions + " viewport=" + lastViewport + " rows=" + rows); }
                        catch (Throwable diagnosticUnavailable) { /* preserve actual progress */ }
                        beforeAction = null;
                        lastSignature = signature;
                        stableCount = 1;
                        return true; // wait for actual layout to settle before the next action
                    }
                    if (SystemClock.uptimeMillis() - sentAt < 900) return true;
                    try { receipt("no-progress step=" + actions + " viewport=" + lastViewport + " rows=" + rows); }
                    catch (Throwable diagnosticUnavailable) { /* preserve actual lack of progress */ }
                    beforeAction = null;
                    if (reversed) {
                        lastReason = "second-direction-no-progress";
                        return false;
                    }
                    // An action that cannot move any further is our bounded turn,
                    // not a claim that the hidden final choice was actually seen.
                    reversed = true;
                    action = AccessibilityNodeInfo.ACTION_SCROLL_BACKWARD;
                    lastSignature = signature;
                    stableCount = 0;
                }
                if (!signature.equals(lastSignature)) {
                    lastSignature = signature;
                    stableCount = 1;
                    return true;
                }
                if (++stableCount < 2) return true;
                if (actions >= 16) {
                    lastReason = "bounded-actions-exhausted";
                    try { receipt(lastReason + " viewport=" + lastViewport + " rows=" + rows); }
                    catch (Throwable diagnosticUnavailable) { /* preserve bounded failure */ }
                    return false;
                }
                if (!root.refresh() || root.getWindowId() != windowId || !root.isVisibleToUser()
                        || !target.getPackageName().contentEquals(root.getPackageName() == null ? "" : root.getPackageName())
                        || !hasDialogCancel(root) || !exact.refresh() || exact.getWindowId() != windowId
                        || !exact.isVisibleToUser() || !target.getPackageName().contentEquals(
                        exact.getPackageName() == null ? "" : exact.getPackageName())) {
                    lastReason = "owner-changed-before-scroll";
                    receipt(lastReason);
                    return false;
                }
                Rect again = new Rect();
                exact.getBoundsInScreen(again);
                if (!again.intersect(clip) || !again.equals(viewport)
                        || !rows.equals(visibleRows(exact, again))) {
                    stableCount = 0;
                    return true;
                }
                // Respect the exact list's advertised real user accessibility action.
                // Never scroll a different root or synthesize a new list position.
                boolean supported = exact.isScrollable() && (exact.getActions() & action) != 0;
                boolean accepted = supported && exact.performAction(action);
                actions++;
                try {
                    receipt("scroll step=" + actions + " direction="
                            + (action == AccessibilityNodeInfo.ACTION_SCROLL_FORWARD ? "forward" : "backward")
                            + " supported=" + supported + " accepted=" + accepted
                            + " rootClip=" + clip.toShortString() + " viewport=" + lastViewport + " rows=" + rows);
                } catch (Throwable diagnosticUnavailable) { /* do not change the action result */ }
                beforeAction = signature;
                sentAt = SystemClock.uptimeMillis();
                stableCount = 0;
                lastReason = "awaiting-scroll-progress";
                return true;
            } finally {
                for (AccessibilityNodeInfo list : lists) list.recycle();
            }
        }

        void reached(Rect targetRect) {
            try {
                receipt("target-reachable actualBounds=" + targetRect.toShortString()
                        + " minTouchPx=" + clickTargetPx + " actions=" + actions
                        + " verifiedInterimChanges=" + changes);
            } catch (Throwable diagnosticUnavailable) { /* preserve the actual verified target */ }
        }

        String diagnostic() {
            return " walkActions=" + actions + " walkChanges=" + changes
                    + " walkReversed=" + reversed + " walkViewport=" + lastViewport + " walkReason=" + lastReason;
        }
    }

    private boolean hasDialogCancel(AccessibilityNodeInfo root) {
        boolean found = false;
        for (AccessibilityNodeInfo node : root.findAccessibilityNodeInfosByText("取消")) {
            if ("取消".contentEquals(node.getText() == null ? "" : node.getText())) found = true;
            node.recycle();
        }
        return found;
    }

    private boolean scrollChoices(AccessibilityNodeInfo parent) {
        return scrollChoices(parent, AccessibilityNodeInfo.ACTION_SCROLL_FORWARD);
    }
    private boolean scrollChoices(AccessibilityNodeInfo parent, int action) {
        if (parent.isScrollable() && parent.performAction(action))
            return true;
        for (int i = 0; i < parent.getChildCount(); i++) {
            AccessibilityNodeInfo child = parent.getChild(i);
            if (child == null) continue;
            try {
                if (scrollChoices(child, action)) return true;
            } finally {
                child.recycle();
            }
        }
        return false;
    }

    private void checkDash(SharedPreferences prefs, boolean value, boolean explicit) throws Exception {
        check(prefs.contains(DASH) == explicit && prefs.getBoolean(DASH, false) == value,
                "missing/explicit DASH mismatch");
        Class<?> backend = target.getClassLoader().loadClass(BASE + "util.IjkBackend");
        check((Boolean) backend.getMethod("dashEnabled").invoke(null) == value, "DASH consumer");
        check(!(Boolean) backend.getMethod("useIndexedDash").invoke(null), "engine consumer");
    }

    private Activity open(Activity from, View view, String name) {
        Instrumentation.ActivityMonitor monitor = runner.addMonitor(BASE + "activity.settings." + name, null, false);
        check(from.hasWindowFocus(), "lost focus opening " + name);
        tap(view);
        Activity opened = runner.waitForMonitorWithTimeout(monitor, 10000);
        check(opened != null, "could not open " + name);
        return opened;
    }

    // AOSP android-9.0.0_r1 Activity.performStart: Debug-only, once-per-process
    // non-SDK API warning. Keep platform enforcement and every permission/other modal intact.
    private void acknowledgeApi28DebugWarning() {
        if (Build.VERSION.SDK_INT != 28 || acknowledgedApiWarning
                || (target.getApplicationInfo().flags & android.content.pm.ApplicationInfo.FLAG_DEBUGGABLE) == 0) return;
        AccessibilityNodeInfo root = runner.getUiAutomation().getRootInActiveWindow();
        if (root == null) return;
        try {
            if (!target.getPackageName().contentEquals(root.getPackageName() == null ? "" : root.getPackageName())) return;
            String message = "Detected problems with API compatibility\n(visit g.co/dev/appcompat for more info)";
            boolean match = false;
            for (AccessibilityNodeInfo node : root.findAccessibilityNodeInfosByText("Detected problems with API compatibility")) {
                match |= message.contentEquals(node.getText() == null ? "" : node.getText());
                node.recycle();
            }
            if (!match) return;
            if (!warningRecorded) {
                warningRecorded = true;
                status("API28 exact AOSP non-SDK warning observed");
                try { capture("platform-api-warning", true); } catch (Exception ex) { throw new AssertionError(ex); }
            }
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
            if (clicked) {
                acknowledgedApiWarning = true;
                status("acknowledged exact AOSP Debug diagnostic, not a runtime permission");
            } else {
                scrollChoices(root); // reveal the one AOSP OK; never acknowledge any other dialog
            }
        } finally { root.recycle(); }
    }

    private View menuSettings(final Activity initial, boolean watch) throws Exception {
        final View[] entry = new View[1];
        final View[] viewport = new View[1];
        final int grid = target.getResources().getIdentifier("menu_grid", "id", target.getPackageName());
        // High-DPI small round screens may initially show the first row's icon but not
        // its label. Exercise real user scrolls, not performClick() or a direct Intent.
        int swipes = 0;
        long until = SystemClock.uptimeMillis() + 20000;
        do {
            runner.runOnMainSync(new Runnable() {
                @Override public void run() {
                    viewport[0] = null;
                    Activity menu = resumedMenu == null ? initial : resumedMenu;
                    if (!menu.hasWindowFocus()) return;
                    View decor = menu.getWindow().getDecorView();
                    entry[0] = find(decor, 0, "设置");
                    if (grid != 0) viewport[0] = find(decor, grid, null);
                }
            });
            if (entry[0] != null) return entry[0];
            if (viewport[0] == null) acknowledgeApi28DebugWarning();
            if (viewport[0] != null && swipes < 16) {
                Rect r = bounds(viewport[0]);
                int direction = swipes++ < 8 ? 1 : -1;
                int shift = Math.max(8, r.height()/8);
                gesture(r.centerX(), r.centerY() + direction*shift, r.centerY() - direction*shift);
            }
            SystemClock.sleep(180);
        } while (SystemClock.uptimeMillis() < until);
        AccessibilityNodeInfo active = runner.getUiAutomation().getRootInActiveWindow();
        String owner = "unknown";
        boolean own = false;
        if (active != null) {
            // No UI text or account information in diagnostics.
            owner = String.valueOf(active.getPackageName()) + "/" + active.getClassName();
            own = target.getPackageName().contentEquals(active.getPackageName() == null ? "" : active.getPackageName());
            active.recycle();
        }
        Activity menu = resumedMenu == null ? initial : resumedMenu;
        if (own) capture("menu-focus-failure", watch); // offline fixture, only the target's active window
        throw new AssertionError("settings menu unreachable after " + swipes + " swipes; focus="
                + menu.hasWindowFocus() + " destroyed=" + menu.isDestroyed() + " active=" + owner
                + " replaced=" + (menu != initial) + " recent=" + recent()
                + (Build.VERSION.SDK_INT >= 21 ? Focus21.components(runner) : ""));
    }

    @android.annotation.TargetApi(21)
    static final class Focus21 {
        static String components(Instrumentation runner) {
            // Capture while the test process owns its windows. A shell dumpsys performed after
            // Instrumentation.finish() normally points to Wear Home and cannot identify this failure.
            StringBuilder s = new StringBuilder();
            java.util.regex.Pattern component = java.util.regex.Pattern.compile(
                    "([a-zA-Z][a-zA-Z0-9_.]*)/([.a-zA-Z][A-Za-z0-9_.$]*)");
            String[] cmds = {"dumpsys window windows", "dumpsys activity activities"};
            for (String cmd : cmds) {
                try (java.io.BufferedReader in = new java.io.BufferedReader(new java.io.InputStreamReader(
                        new android.os.ParcelFileDescriptor.AutoCloseInputStream(
                                runner.getUiAutomation().executeShellCommand(cmd)), "UTF-8"))) {
                    for (String line; (line = in.readLine()) != null;) {
                        String x = line.trim();
                        String key = x.startsWith("mCurrentFocus=") ? "focused" :
                                x.startsWith("mFocusedApp=") ? "focusedApp" :
                                x.startsWith("mResumedActivity:") || x.startsWith("mResumedActivity=") ? "resumed" : null;
                        if (key == null || s.length() > 400) continue;
                        java.util.regex.Matcher m = component.matcher(x);
                        s.append(" ").append(key).append("=").append(m.find() ? m.group() : "none");
                    }
                } catch (Exception ignored) { s.append(" unavailable"); }
            }
            return s.toString(); // component names only; never export raw system dumps
        }
    }

    private View await(Activity activity, String resource, String text) {
        int id = resource == null ? 0 : target.getResources().getIdentifier(resource, "id", target.getPackageName());
        check(resource == null || id != 0, "missing resource " + resource);
        View[] result = new View[1];
        long end = SystemClock.uptimeMillis() + 20000;
        do {
            SystemClock.sleep(100);
            if (!activity.hasWindowFocus()) acknowledgeApi28DebugWarning();
            runner.runOnMainSync(new Runnable() {
                @Override public void run() {
                    if (activity.hasWindowFocus()) result[0] = find(activity.getWindow().getDecorView(), id, text);
                }
            });
        } while (result[0] == null && SystemClock.uptimeMillis() < end);
        check(result[0] != null, "not visible " + activity.getLocalClassName() + "/" + resource);
        SystemClock.sleep(350);
        return result[0];
    }

    private static View find(View root, int id, String text) {
        if (!root.isShown()) return null;
        if ((id == 0 || root.getId() == id)
                && (text == null || (root instanceof TextView && text.contentEquals(((TextView) root).getText())))
                && root.getGlobalVisibleRect(new Rect())) return root;
        if (root instanceof ViewGroup) {
            ViewGroup group = (ViewGroup) root;
            for (int i = 0; i < group.getChildCount(); i++) {
                View result = find(group.getChildAt(i), id, text);
                if (result != null) return result;
            }
        }
        return null;
    }

    private Rect bounds(View view) {
        Rect rect = new Rect();
        runner.runOnMainSync(new Runnable() {
            @Override public void run() {
                if (view.getGlobalVisibleRect(rect)) {
                    int[] offset = new int[2];
                    view.getRootView().getLocationOnScreen(offset);
                    rect.offset(offset[0], offset[1]);
                }
            }
        });
        check(!rect.isEmpty(), "empty touch target");
        return rect;
    }

    private void tap(View view) {
        Rect r = bounds(view);
        gesture(r.centerX(), r.centerY(), r.centerY());
    }

    private void gesture(int x, int startY, int endY) {
        int steps = startY == endY ? 1 : 10;
        long down = SystemClock.uptimeMillis();
        for (int i = 0; i <= steps; i++) {
            int action = i == 0 ? MotionEvent.ACTION_DOWN :
                    (i == steps ? MotionEvent.ACTION_UP : MotionEvent.ACTION_MOVE);
            MotionEvent event = MotionEvent.obtain(down, SystemClock.uptimeMillis(), action,
                    x, startY + (endY - startY) * i / steps, 0);
            event.setSource(InputDevice.SOURCE_TOUCHSCREEN);
            try {
                runner.sendPointerSync(event);
            } finally {
                event.recycle();
            }
            SystemClock.sleep(35);
        }
    }

    private void exerciseScroll(Activity home, View scroll) {
        Rect r = bounds(scroll);
        int initial = scroll.getScrollY();
        gesture(r.centerX(), r.centerY() + r.height() / 4, r.centerY() - r.height() / 4);
        SystemClock.sleep(1000);
        int touched = scroll.getScrollY();
        check(touched > initial, "swipe did not advance");
        if (Build.VERSION.SDK_INT < 26) return;
        // Isolate crown movement from both touch fling and bottom-of-page saturation.
        runner.runOnMainSync(new Runnable() {
            @Override public void run() { scroll.scrollTo(0, 0); }
        });
        runner.waitForIdleSync();
        MotionEvent.PointerCoords axis = new MotionEvent.PointerCoords();
        axis.setAxisValue(MotionEvent.AXIS_SCROLL, -1f);
        long now = SystemClock.uptimeMillis();
        MotionEvent.PointerProperties pointer = new MotionEvent.PointerProperties();
        pointer.id = 0;
        MotionEvent event = MotionEvent.obtain(now, now, MotionEvent.ACTION_SCROLL, 1,
                new MotionEvent.PointerProperties[]{pointer},
                new MotionEvent.PointerCoords[]{axis}, 0, 0, 1f, 1f, 0, 0,
                InputDevice.SOURCE_ROTARY_ENCODER, 0);
        try {
            runner.runOnMainSync(new Runnable() {
                @Override public void run() { home.dispatchGenericMotionEvent(event); }
            });
            long end = SystemClock.uptimeMillis() + 2000;
            int[] position = {0};
            do {
                SystemClock.sleep(40);
                runner.runOnMainSync(new Runnable() {
                    @Override public void run() { position[0] = scroll.getScrollY(); }
                });
            } while (position[0] == 0 && SystemClock.uptimeMillis() < end);
            check(position[0] > 0, "rotary event did not advance");
        } finally {
            event.recycle();
        }
    }

    private void capture(String page, boolean watch) throws Exception {
        runner.waitForIdleSync();
        SystemClock.sleep(250);
        if ("menu-focus-failure".equals(page)) {
            AccessibilityNodeInfo root = runner.getUiAutomation().getRootInActiveWindow();
            if (root == null) return;
            boolean own = target.getPackageName().contentEquals(root.getPackageName() == null ? "" : root.getPackageName());
            root.recycle();
            if (!own) return;
        }
        Bitmap screen = runner.getUiAutomation().takeScreenshot();
        check(screen != null, "no screenshot");
        File directory = new File(target.getFilesDir(), "settings-acceptance");
        check(directory.isDirectory() || directory.mkdir(), "cannot create private screenshot directory");
        try (FileOutputStream file = new FileOutputStream(new File(directory, prefix + "-" + page + ".png.b64"));
             Base64OutputStream out = new Base64OutputStream(file, Base64.NO_WRAP)) {
            if (watch) check(screen.getWidth() == 240 && screen.getHeight() == 240, "Wear resolution");
            check(screen.compress(Bitmap.CompressFormat.PNG, 100, out), "screenshot encoding");
        } finally {
            screen.recycle();
        }
    }

    private static void check(boolean ok, String message) {
        if (!ok) throw new AssertionError(message);
    }
}
