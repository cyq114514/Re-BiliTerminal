package com.RobinNotBad.BiliClient.ui;

import android.annotation.TargetApi;
import android.app.Activity;
import android.app.Instrumentation;
import android.content.ComponentName;
import android.content.pm.ApplicationInfo;
import android.content.pm.PackageManager;
import android.content.pm.ServiceInfo;
import android.os.Build;
import android.provider.Settings;
import android.graphics.Bitmap;
import android.graphics.Rect;
import android.os.SystemClock;
import android.util.DisplayMetrics;
import android.view.InputDevice;
import android.view.MotionEvent;
import android.view.accessibility.AccessibilityNodeInfo;
import android.view.accessibility.AccessibilityWindowInfo;
import android.widget.EditText;

import java.io.File;
import java.io.FileOutputStream;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

/** API28 Wear full-screen androidTest-only IME contract. A Back that cancels an IME's separate
 * buffer is not a committed settings edit. Use only the actual visible keyboard
 * controls, actual touchscreen events, and the same app editor after Done. */
@TargetApi(21)
final class LegacyWearRotaryIme {
    private final Instrumentation runner;
    private final Activity owner;
    private final int inputId;
    private final LegacyRotaryGlyphEvidence glyphs;
    private final String stem, selected, selectedPackage, originalAppText;
    // Bounded test-only provenance for the already approved synthetic digits.
    private final List<String> freshKeyTrace = new ArrayList<>();

    LegacyWearRotaryIme(Instrumentation runner, Activity owner, int inputId,
                        LegacyRotaryGlyphEvidence glyphs, String stem) {
        this.runner = runner; this.owner = owner; this.inputId = inputId;
        this.glyphs = glyphs; this.stem = stem;
        selected = currentIme();
        ComponentName service = selected == null ? null : ComponentName.unflattenFromString(selected);
        check(service != null, "missing actual selected test fixture IME");
        selectedPackage = service.getPackageName();
        check(Build.VERSION.SDK_INT == 28 && "com.RobinNotBad.BiliClient.re.test".equals(owner.getPackageName())
                        && (owner.getPackageName() + ".test").equals(selectedPackage)
                        && selectedPackage.equals(runner.getContext().getPackageName())
                        && RotaryFixtureImeService.class.getName().equals(service.getClassName()),
                "selected IME does not belong to the exact androidTest package/service on API28");
        try {
            ApplicationInfo info = owner.getPackageManager().getApplicationInfo(selectedPackage, 0);
            ServiceInfo installed = owner.getPackageManager().getServiceInfo(service, 0);
            check((info.flags & ApplicationInfo.FLAG_SYSTEM) == 0
                            && (info.flags & ApplicationInfo.FLAG_TEST_ONLY) != 0
                            && selectedPackage.equals(installed.packageName) && installed.exported
                            && "android.permission.BIND_INPUT_METHOD".equals(installed.permission)
                            && (owner.getApplicationInfo().flags & ApplicationInfo.FLAG_DEBUGGABLE) != 0,
                    "selected fixture is not the exact installed test-only input method");
        } catch (PackageManager.NameNotFoundException failure) {
            throw new AssertionError("selected androidTest keyboard service is not installed", failure);
        }
        originalAppText = readAppEditor();
        check("50".equals(originalAppText), "initial synthetic editor value not observed before fixture input");
    }

    private String currentIme() {
        return Settings.Secure.getString(owner.getContentResolver(), Settings.Secure.DEFAULT_INPUT_METHOD);
    }

    static final class Frame {
        final int width, height;
        final String sha, component, windowPackage, buffered, appBefore;
        Frame(int width, int height, String sha, String component, String windowPackage,
              String buffered, String appBefore) {
            this.width = width; this.height = height; this.sha = sha;
            this.component = component; this.windowPackage = windowPackage;
            this.buffered = buffered; this.appBefore = appBefore;
        }
        String receipt(String part) { return part + "Frame=" + width + "x" + height + " " + part + "Sha=" + sha; }
        String ownerReceipt(String part) {
            return part + "Component=" + component + " " + part + "WindowPackage=" + windowPackage
                    + " " + part + "Buffered=" + (buffered.isEmpty() ? "empty" : buffered)
                    + " " + part + "AppBefore=" + appBefore;
        }
    }
    static final class CommitProof {
        final String digits;
        final int deletes, x, y;
        final Frame done;
        CommitProof(String digits, int deletes, int x, int y, Frame done) {
            this.digits = digits; this.deletes = deletes; this.x = x; this.y = y; this.done = done;
        }
        String receipt() {
            return "imeDigits=" + digits + " imeDeleteTouches=" + deletes + " imeDone=true imeWindowClosed=true"
                    + " imeCommitted=" + digits + " " + done.receipt("imeDone") + " imeDonePoint=" + x + "," + y + " " + done.ownerReceipt("imeDone");
        }
    }
    private static final class Key {
        final Rect bounds;
        final String text, description, id;
        final boolean cachedEnabled, enabled, actionable;
        Key(Rect bounds, String text, String description, String id, boolean cachedEnabled,
            boolean enabled, boolean actionable) {
            this.bounds = bounds; this.text = text; this.description = description; this.id = id;
            this.cachedEnabled = cachedEnabled; this.enabled = enabled; this.actionable = actionable;
        }
        boolean matches(String role) {
            if (role.matches("[0-9]")) return text.equals(role) || description.equals(role) || description.equals(role + " key");
            if (role.equals("delete")) return oneOf(text, "delete", "backspace", "⌫", "删除")
                    || oneOf(description, "delete", "delete key", "backspace", "backspace key", "删除")
                    || oneOf(id, "delete", "key_delete", "backspace", "key_backspace");
            return oneOf(text, "done", "ok", "enter", "✓", "√", "✔", "完成", "确认", "确定")
                    || oneOf(description, "done", "done key", "ok", "enter", "enter key", "checkmark", "check mark", "完成", "确认", "确定")
                    || oneOf(id, "done", "key_done", "enter", "key_enter", "button_done");
        }
        String diagnostic() { return text + "/" + description + "/" + id + ":" + bounds
                + ":enabled=" + cachedEnabled + "->" + enabled + ":actionable=" + actionable; }
    }
    private static final class Keyboard {
        int windowId = -1, layer = -1, count, refreshedNodes, refreshFailures;
        final List<Rect> higherWindows = new ArrayList<>();
        Rect bounds;
        String windowPackage = "";
        boolean selectedOwner;
        final List<Key> keys = new ArrayList<>();
        final List<String> numericEditors = new ArrayList<>();
        boolean present() { return count == 1 && bounds != null && !bounds.isEmpty() && selectedOwner
                && refreshedNodes > 0 && refreshFailures == 0; }
        boolean clearAt(int x, int y) {
            if (!present() || !bounds.contains(x, y)) return false;
            for (Rect higher : higherWindows) if (higher.contains(x, y)) return false;
            return true;
        }
        String describe() {
            StringBuilder out = new StringBuilder("IME windows=" + count + " owner=" + windowId + " bounds=" + bounds
                    + " package=" + windowPackage + " selectedOwner=" + selectedOwner
                    + " refreshedNodes=" + refreshedNodes + " refreshFailures=" + refreshFailures
                    + " fixtureBuffer=" + numericEditors);
            for (Key key : keys) out.append("; ").append(key.diagnostic());
            return out.toString();
        }
        Key unique(String role) {
            Key matched = null;
            for (Key key : keys) {
                if (!key.enabled || !key.actionable || !key.matches(role)) continue;
                // Duplicate accessibility nodes for the same physical key are
                // harmless; different coordinates for the same role are ambiguous.
                if (matched != null && !matched.bounds.equals(key.bounds)) return null;
                matched = key;
            }
            return matched;
        }
    }

    CommitProof enterAndCommit(String digits) throws Exception {
        check(digits.matches("[0-9]{1,3}"), "synthetic numeric fixture only");
        Throwable primary = null;
        try {
            awaitKeyboard();
            int deletes = clearCurrent();
            String typed = "";
            for (char digit : digits.toCharArray()) {
                press(String.valueOf(digit), false);
                typed += digit;
                requireBufferedState(typed);
            }
            Keyboard keyWindow = awaitKey("done", false);
            Key done = keyWindow.unique("done");
            Frame before = capture(keyWindow, stem + "-ime-done", digits);
            // The screenshot itself may block. Re-read the actual IME window
            // and the exact visible Done key just before real physical input.
            requireBufferedState(digits);
            tap(keyWindow, done, "done");
            awaitCommittedWindowClosed();
            // The caller must now assert the exact actual app-editor text before
            // sending a real activity Back. This helper never writes its text.
            return new CommitProof(digits, deletes, done.bounds.centerX(), done.bounds.centerY(), before);
        } catch (Exception | Error failure) {
            primary = failure; diagnostic(failure); throw failure;
        } finally { writeFreshTrace("done", primary); }
    }

    /** A real digit followed by an actual Delete is an intentional empty edit;
     * the caller then uses the unchanged physical Back/IME dismissal contract. */
    Frame prepareDeliberateEmpty() throws Exception {
        Throwable primary = null;
        try {
            awaitKeyboard();
            clearCurrent();
            press("9", false);
            requireBufferedState("9");
            press("delete", false);
            requireBufferedState("");
            return capture(awaitKeyboard(), stem + "-ime-cancel", "");
        } catch (Exception | Error failure) {
            primary = failure; diagnostic(failure); throw failure;
        } finally { writeFreshTrace("cancel", primary); }
    }

    private void writeFreshTrace(String mode, Throwable primary) throws Exception {
        try {
            check(stem.matches("rotary-legacy-(detail|comment|general)") && oneOf(mode, "done", "cancel")
                            && (!mode.equals("cancel") || stem.endsWith("-detail")), "unexpected fixture-only refresh trace name");
            File dir = new File(owner.getFilesDir(), "rotary-sensitivity");
            check(dir.isDirectory() || dir.mkdirs(), "fixture refresh diagnostic directory unavailable");
            File file = new File(dir, stem + "-ime-refresh-" + mode + ".txt");
            try (FileOutputStream output = new FileOutputStream(file)) {
                String header = "ROTARY_IME_REFRESH schema=1 fixture=" + selectedPackage
                        + " tier=" + stem.substring("rotary-legacy-".length()) + " mode=" + mode;
                output.write((header + "\n").getBytes(StandardCharsets.UTF_8));
                for (String witness : freshKeyTrace) output.write((witness + "\n").getBytes(StandardCharsets.UTF_8));
            }
        } catch (Exception | Error failure) {
            if (primary != null) primary.addSuppressed(failure); else throw failure;
        }
    }

    private String readAppEditor() {
        final String[] value = new String[1];
        runner.runOnMainSync(new Runnable() { @Override public void run() {
            EditText input = (EditText) owner.findViewById(inputId);
            value[0] = input == null ? null : input.getText().toString();
        }});
        return value[0];
    }

    private boolean hasBufferedState(Keyboard now, String expected, String appText) {
        return now.present() && sameEditorFocused() && originalAppText.equals(appText)
                && now.numericEditors.size() == 1 && expected.equals(now.numericEditors.get(0));
    }

    private void requireBufferedState(String expected) {
        long deadline = SystemClock.uptimeMillis() + 3000;
        do {
            Keyboard now = readKeyboard();
            if (hasBufferedState(now, expected, readAppEditor())) return;
            runner.waitForIdleSync(); SystemClock.sleep(100);
        } while (SystemClock.uptimeMillis() < deadline);
        throw new AssertionError("actual fixture IME buffer or untouched app editor differs; expected length="
                + expected.length() + " " + readKeyboard().describe());
    }

    private int clearCurrent() throws Exception {
        requireBufferedState(originalAppText);
        for (int n = originalAppText.length(); n > 0; n--) {
            press("delete", false);
            requireBufferedState(originalAppText.substring(0, n - 1));
        }
        return originalAppText.length();
    }

    private boolean press(String role, boolean optional) throws Exception {
        Keyboard keyboard = awaitKey(role, optional);
        if (keyboard == null) return false;
        Key key = keyboard.unique(role);
        tap(keyboard, key, role);
        return true;
    }

    private Keyboard awaitKey(String role, boolean optional) {
        long deadline = SystemClock.uptimeMillis() + (optional ? 550 : 4500);
        Keyboard observed;
        do {
            observed = readKeyboard();
            if (observed.present() && observed.numericEditors.size() == 1
                    && observed.unique(role) != null && sameEditorFocused()) return observed;
            runner.waitForIdleSync(); SystemClock.sleep(100);
        } while (SystemClock.uptimeMillis() < deadline);
        if (optional && observed.present() && sameEditorFocused()) return null;
        throw new AssertionError("no unique visible actual IME key " + role + ": " + observed.describe());
    }

    private Keyboard awaitKeyboard() {
        long deadline = SystemClock.uptimeMillis() + 6000;
        Keyboard observed;
        do {
            observed = readKeyboard();
            if (observed.present() && sameEditorFocused()) return observed;
            runner.waitForIdleSync(); SystemClock.sleep(100);
        } while (SystemClock.uptimeMillis() < deadline);
        throw new AssertionError("actual numeric input method window unavailable: " + observed.describe());
    }

    private void revalidate(Keyboard previous, Key oldKey, String role, String phase) {
        Keyboard now = readKeyboard();
        Key actual = now.unique(role);
        final boolean[] safePoint = new boolean[1];
        if (actual != null) runner.runOnMainSync(new Runnable() { @Override public void run() {
            DisplayMetrics dm = new DisplayMetrics(); owner.getWindowManager().getDefaultDisplay().getRealMetrics(dm);
            int x = actual.bounds.centerX(), y = actual.bounds.centerY();
            safePoint[0] = x >= 0 && y >= 0 && x < dm.widthPixels && y < dm.heightPixels;
            if (android.os.Build.VERSION.SDK_INT >= 23 && owner.getResources().getConfiguration().isScreenRound()) {
                double a = x - dm.widthPixels / 2d, b = y - dm.heightPixels / 2d;
                double radius = Math.min(dm.widthPixels, dm.heightPixels) / 2d - 2;
                safePoint[0] &= a*a + b*b < radius*radius;
            }
        }});
        check(sameEditorFocused() && sameWindow(previous, now) && oldKey != null && actual != null
                && oldKey.bounds.equals(actual.bounds) && safePoint[0]
                && previous.numericEditors.size() == 1 && now.numericEditors.equals(previous.numericEditors)
                && now.clearAt(oldKey.bounds.centerX(), oldKey.bounds.centerY()),
                "actual IME owner or key changed before physical touch: " + now.describe());
        // The stale sample is diagnostic only; the check above used the refreshed key.
        check(oneOf(phase, "down", "up"), "unsupported fixture key refresh phase");
        Rect r = actual.bounds;
        String buffered = now.numericEditors.get(0);
        String witness = "phase=" + phase + " role=" + role + " window=" + now.windowId
                + " bounds=" + r.left + "," + r.top + "," + r.right + "," + r.bottom
                + " cachedEnabled=" + actual.cachedEnabled + " refreshedEnabled=" + actual.enabled
                + " actionable=" + actual.actionable + " buffer=" + (buffered.isEmpty() ? "empty" : buffered)
                + " refreshedNodes=" + now.refreshedNodes;
        if (freshKeyTrace.size() == 40) freshKeyTrace.remove(0);
        freshKeyTrace.add(witness);
        android.util.Log.i("ROTARY-IME", witness);
    }

    private static boolean sameWindow(Keyboard a, Keyboard b) {
        return a.present() && b.present() && a.windowId == b.windowId && a.layer == b.layer && a.bounds.equals(b.bounds)
                && a.windowPackage.equals(b.windowPackage);
    }
    private boolean sameEditorFocused() {
        final boolean[] state = new boolean[1];
        runner.runOnMainSync(new Runnable() {
            @Override public void run() {
                EditText input = (EditText) owner.findViewById(inputId);
                state[0] = !owner.isFinishing() && !owner.isDestroyed() && owner.hasWindowFocus()
                        && input != null && input.isFocused() && input.hasFocus();
            }
        });
        return state[0];
    }
    private void awaitCommittedWindowClosed() {
        long deadline = SystemClock.uptimeMillis() + 6000;
        do {
            // A genuinely unavailable window list is not proof of dismissal.
            List<AccessibilityWindowInfo> windows = runner.getUiAutomation().getWindows();
            boolean available = windows != null && !windows.isEmpty(), present = false;
            if (windows != null) try {
                for (AccessibilityWindowInfo window : windows) if (window.getType() == AccessibilityWindowInfo.TYPE_INPUT_METHOD) {
                    Rect bounds = new Rect(); window.getBoundsInScreen(bounds); present |= !bounds.isEmpty();
                }
            } finally { for (AccessibilityWindowInfo window : windows) window.recycle(); }
            final boolean[] active = new boolean[1];
            runner.runOnMainSync(new Runnable() { @Override public void run() {
                active[0] = owner.hasWindowFocus() && !owner.isFinishing() && !owner.isDestroyed()
                        && owner.findViewById(inputId) instanceof EditText;
            }});
            if (available && !present && active[0] && selected.equals(currentIme())) return;
            runner.waitForIdleSync(); SystemClock.sleep(100);
        } while (SystemClock.uptimeMillis() < deadline);
        throw new AssertionError("actual Done did not dismiss its IME and return to same settings owner");
    }

    private Frame capture(Keyboard keyboard, String file, String expectedBuffer) throws Exception {
        Bitmap actual = runner.getUiAutomation().takeScreenshot();
        check(actual != null, "missing actual IME compositor screenshot");
        try {
            Keyboard after = readKeyboard();
            String appBefore = readAppEditor();
            check(sameWindow(keyboard, after) && hasBufferedState(after, expectedBuffer, appBefore)
                            && Rect.intersects(keyboard.bounds, new Rect(0, 0, actual.getWidth(), actual.getHeight())),
                    "actual IME owner/buffer or untouched app editor changed while capturing");
            return new Frame(actual.getWidth(), actual.getHeight(), glyphs.save(actual, file), selected, after.windowPackage,
                    after.numericEditors.get(0), appBefore);
        } finally { actual.recycle(); }
    }
    private void diagnostic(Throwable primary) {
        try { primary.addSuppressed(new AssertionError(readKeyboard().describe())); } catch (Throwable t) { primary.addSuppressed(t); }
        if (!freshKeyTrace.isEmpty()) primary.addSuppressed(new AssertionError(
                "Actual fixture key before->fresh accessibility observations: " + freshKeyTrace));
        try {
            Bitmap actual = runner.getUiAutomation().takeScreenshot();
            if (actual != null) try { glyphs.save(actual, stem + "-ime-unavailable"); } finally { actual.recycle(); }
        } catch (Throwable t) { primary.addSuppressed(t); }
    }

    private Keyboard readKeyboard() {
        Keyboard result = new Keyboard();
        List<AccessibilityWindowInfo> windows = runner.getUiAutomation().getWindows();
        if (windows == null) return result;
        final DisplayMetrics display = new DisplayMetrics();
        runner.runOnMainSync(new Runnable() { @Override public void run() {
            owner.getWindowManager().getDefaultDisplay().getRealMetrics(display);
        }});
        try {
            for (AccessibilityWindowInfo window : windows) {
                if (window.getType() != AccessibilityWindowInfo.TYPE_INPUT_METHOD) continue;
                Rect r = new Rect(); window.getBoundsInScreen(r);
                if (!r.intersect(0, 0, display.widthPixels, display.heightPixels)) continue;
                result.count++; result.windowId = window.getId(); result.layer = window.getLayer(); result.bounds = r;
                AccessibilityNodeInfo node = window.getRoot();
                if (node != null) try {
                    CharSequence observed = node.getPackageName();
                    result.windowPackage = observed == null ? "" : observed.toString();
                    result.selectedOwner = selectedPackage.equals(result.windowPackage) && selected.equals(currentIme())
                            && ownedNode(node, result);
                    if (result.selectedOwner) {
                        // Refresh the root and every owned descendant, not a second cached getRoot.
                        collect(node, result, new int[]{0});
                        result.selectedOwner = selected.equals(currentIme()) && ownedNode(node, result);
                    }
                } finally { node.recycle(); }
            }
            // No cross-package tap may land under another higher interactive
            // window. UiAutomation reports window layers and actual bounds.
            if (result.present()) for (AccessibilityWindowInfo window : windows) {
                if (window.getId() == result.windowId || window.getLayer() <= result.layer) continue;
                Rect higher = new Rect();
                window.getBoundsInScreen(higher);
                if (higher.intersect(0, 0, display.widthPixels, display.heightPixels))
                    result.higherWindows.add(higher);
            }
        } finally { for (AccessibilityWindowInfo window : windows) window.recycle(); }
        return result;
    }
    private static boolean ownedNode(AccessibilityNodeInfo node, Keyboard keyboard) {
        return node.getWindowId() == keyboard.windowId
                && keyboard.windowPackage.contentEquals(node.getPackageName() == null ? "" : node.getPackageName());
    }
    private static void collect(AccessibilityNodeInfo node, Keyboard keyboard, int[] visited) {
        if (++visited[0] > 256) { keyboard.refreshFailures++; return; }
        if (!ownedNode(node, keyboard)) return;
        // Android 9 Wear can return a cached disabled Delete after the real buffer
        // changes from empty to one digit. Reading that stale value is diagnostic
        // only. No role, visibility, bounds, buffer or enabled acceptance below
        // is taken until this particular actual node refreshes in its owned window.
        boolean cachedEnabled = node.isEnabled();
        if (!node.refresh() || !ownedNode(node, keyboard)) { keyboard.refreshFailures++; return; }
        keyboard.refreshedNodes++;
        // The fixture's actual local EditText is deliberately non-focusable.
        // Match its own static accessibility label and actual visible text,
        // never accept the target application's editor as the pending buffer.
        if (node.isVisibleToUser() && "android.widget.EditText".contentEquals(node.getClassName() == null ? "" : node.getClassName())
                && "Pending digits".contentEquals(node.getContentDescription() == null ? "" : node.getContentDescription())) {
            Rect editor = new Rect(); node.getBoundsInScreen(editor);
            String raw = node.getText() == null ? "" : node.getText().toString();
            if (keyboard.bounds.contains(editor) && !editor.isEmpty() && raw.matches("[0-9]{0,3}"))
                keyboard.numericEditors.add(raw);
        }
        if (node.isVisibleToUser() && !node.isEditable()) {
            Rect actual = new Rect(); node.getBoundsInScreen(actual);
            if (keyboard.bounds.contains(actual) && actual.width() >= 8 && actual.height() >= 8) {
                String text = safe(node.getText()), description = safe(node.getContentDescription());
                String id = safe(node.getViewIdResourceName()); int slash = id.lastIndexOf('/');
                if (slash >= 0) id = id.substring(slash + 1);
                if (!text.isEmpty() || !description.isEmpty() || !id.isEmpty())
                    keyboard.keys.add(new Key(actual, text, description, id, cachedEnabled, node.isEnabled(), node.isClickable()
                            || (node.getActions() & AccessibilityNodeInfo.ACTION_CLICK) != 0));
            }
        }
        int children = node.getChildCount();
        for (int i = 0; i < children; i++) {
            if (visited[0] >= 256) { keyboard.refreshFailures++; break; }
            AccessibilityNodeInfo child = node.getChild(i);
            if (child != null) try { collect(child, keyboard, visited); } finally { child.recycle(); }
            else keyboard.refreshFailures++; // an incomplete snapshot cannot prove a unique real key
        }
    }
    private static String safe(CharSequence value) {
        if (value == null) return "";
        String s = value.toString().trim().toLowerCase(Locale.ROOT);
        return s.length() <= 72 && s.matches("[\\p{L}0-9_ ./:-✓√✔⌫]*") ? s : "";
    }
    private static boolean oneOf(String value, String... candidates) {
        for (String candidate : candidates) if (candidate.equals(value)) return true;
        return false;
    }
    private void tap(Keyboard window, Key key, String role) {
        check(Build.VERSION.SDK_INT == 28 && (role.matches("[0-9]") || oneOf(role, "delete", "done")),
                "only physical fixture keys on the actual Android 9 test guest");
        // UiAutomation is the Android instrumentation API for a real cross-app
        // touch. The IME lives in the separate, exact test APK, not the app
        // under instrumentation. Do not grant INJECT_EVENTS or invoke a click.
        check(originalAppText.equals(readAppEditor()), "target changed before fixture key DOWN");
        revalidate(window, key, role, "down");
        long down = SystemClock.uptimeMillis();
        boolean downAccepted = false;
        try {
            downAccepted = injectFixtureTouch(down, MotionEvent.ACTION_DOWN, key.bounds);
            check(downAccepted, "actual fixture key DOWN injection failed");
            SystemClock.sleep(80);
            check(originalAppText.equals(readAppEditor()), "target changed before fixture key UP");
            revalidate(window, key, role, "up");
            check(injectFixtureTouch(down, MotionEvent.ACTION_UP, key.bounds),
                    "actual fixture key UP injection failed");
            downAccepted = false;
        } catch (RuntimeException | Error failure) {
            // Only terminate an already accepted DOWN with the same pointer
            // coordinates and downTime. CANCEL cannot initiate another click.
            if (downAccepted) try {
                check(injectFixtureTouch(down, MotionEvent.ACTION_CANCEL, key.bounds),
                        "partial fixture key gesture CANCEL failed");
            } catch (RuntimeException | Error cancelFailure) {
                failure.addSuppressed(cancelFailure);
            }
            throw failure;
        }
        runner.waitForIdleSync(); SystemClock.sleep(100);
    }

    private boolean injectFixtureTouch(long down, int action, Rect location) {
        check(action == MotionEvent.ACTION_DOWN || action == MotionEvent.ACTION_UP || action == MotionEvent.ACTION_CANCEL,
                "unsupported fixture touch action");
        MotionEvent event = MotionEvent.obtain(down, SystemClock.uptimeMillis(), action, location.centerX(), location.centerY(), 0);
        event.setSource(InputDevice.SOURCE_TOUCHSCREEN);
        try { return runner.getUiAutomation().injectInputEvent(event, true); }
        finally { event.recycle(); }
    }
    private static void check(boolean ok, String message) { if (!ok) throw new AssertionError(message); }
}
