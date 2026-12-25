package com.RobinNotBad.BiliClient.ui;

import android.annotation.TargetApi;
import android.app.Activity;
import android.app.Instrumentation;
import android.content.ComponentName;
import android.content.pm.ApplicationInfo;
import android.content.pm.PackageManager;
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

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

/** API28 Wear full-screen IME contract. A Back that cancels an IME's separate
 * buffer is not a committed settings edit. Use only the actual visible keyboard
 * controls, actual touchscreen events, and the same app editor after Done. */
@TargetApi(21)
final class LegacyWearRotaryIme {
    private final Instrumentation runner;
    private final Activity owner;
    private final int inputId;
    private final LegacyRotaryGlyphEvidence glyphs;
    private final String stem, selected, selectedPackage;

    LegacyWearRotaryIme(Instrumentation runner, Activity owner, int inputId,
                        LegacyRotaryGlyphEvidence glyphs, String stem) {
        this.runner = runner; this.owner = owner; this.inputId = inputId;
        this.glyphs = glyphs; this.stem = stem;
        selected = currentIme();
        ComponentName service = selected == null ? null : ComponentName.unflattenFromString(selected);
        check(service != null, "missing actual selected stock IME");
        selectedPackage = service.getPackageName();
        check(oneOf(selectedPackage, "com.android.inputmethod.latin", "com.google.android.inputmethod.latin",
                "com.google.android.wearable.input.latin"), "selected IME is not an allowed stock keyboard");
        try {
            ApplicationInfo info = owner.getPackageManager().getApplicationInfo(selectedPackage, 0);
            check((info.flags & ApplicationInfo.FLAG_SYSTEM) != 0, "selected keyboard is not an installed system package");
        } catch (PackageManager.NameNotFoundException failure) {
            throw new AssertionError("selected system keyboard package is not installed", failure);
        }
    }

    private String currentIme() {
        return Settings.Secure.getString(owner.getContentResolver(), Settings.Secure.DEFAULT_INPUT_METHOD);
    }

    static final class Frame {
        final int width, height;
        final String sha, component, windowPackage;
        Frame(int width, int height, String sha, String component, String windowPackage) {
            this.width = width; this.height = height; this.sha = sha;
            this.component = component; this.windowPackage = windowPackage;
        }
        String receipt(String part) { return part + "Frame=" + width + "x" + height + " " + part + "Sha=" + sha; }
        String ownerReceipt(String part) {
            return part + "Component=" + component + " " + part + "WindowPackage=" + windowPackage;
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
        final boolean enabled, actionable;
        Key(Rect bounds, String text, String description, String id, boolean enabled, boolean actionable) {
            this.bounds = bounds; this.text = text; this.description = description; this.id = id;
            this.enabled = enabled; this.actionable = actionable;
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
        String diagnostic() { return text + "/" + description + "/" + id + ":" + bounds + ":" + enabled + ":" + actionable; }
    }
    private static final class Keyboard {
        int windowId = -1, count;
        Rect bounds;
        String windowPackage = "";
        boolean selectedOwner;
        final List<Key> keys = new ArrayList<>();
        final List<String> numericEditors = new ArrayList<>();
        boolean present() { return count == 1 && bounds != null && !bounds.isEmpty() && selectedOwner; }
        String describe() {
            StringBuilder out = new StringBuilder("IME windows=" + count + " owner=" + windowId + " bounds=" + bounds
                    + " package=" + windowPackage + " selectedOwner=" + selectedOwner);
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
        try {
            awaitKeyboard();
            int deletes = clearCurrent();
            for (char digit : digits.toCharArray()) press(String.valueOf(digit), false);
            Keyboard keyWindow = awaitKey("done", false);
            Key done = keyWindow.unique("done");
            Frame before = capture(keyWindow, stem + "-ime-done");
            // The screenshot itself may block. Re-read the actual IME window
            // and the exact visible Done key just before real physical input.
            revalidate(keyWindow, done, "done");
            tap(done.bounds);
            awaitCommittedWindowClosed();
            // The caller must now assert the exact actual app-editor text before
            // sending a real activity Back. This helper never writes its text.
            return new CommitProof(digits, deletes, done.bounds.centerX(), done.bounds.centerY(), before);
        } catch (Exception | Error failure) {
            diagnostic(failure); throw failure;
        }
    }

    /** A real digit followed by an actual Delete is an intentional empty edit;
     * the caller then uses the unchanged physical Back/IME dismissal contract. */
    Frame prepareDeliberateEmpty() throws Exception {
        try {
            awaitKeyboard();
            clearCurrent();
            press("9", false);
            requireNumericState("9");
            press("delete", false);
            requireNumericState("");
            return capture(awaitKeyboard(), stem + "-ime-cancel");
        } catch (Exception | Error failure) {
            diagnostic(failure); throw failure;
        }
    }

    private void requireNumericState(final String expected) {
        long deadline = SystemClock.uptimeMillis() + 3000;
        do {
            Keyboard now = readKeyboard();
            final boolean[] actual = new boolean[1];
            runner.runOnMainSync(new Runnable() { @Override public void run() {
                EditText input = (EditText) owner.findViewById(inputId);
                actual[0] = input != null && expected.contentEquals(input.getText());
            }});
            if (now.present() && sameEditorFocused() && (actual[0] || (now.numericEditors.size() == 1
                    && expected.equals(now.numericEditors.get(0))))) return;
            runner.waitForIdleSync(); SystemClock.sleep(100);
        } while (SystemClock.uptimeMillis() < deadline);
        throw new AssertionError("actual IME/app numeric state did not show synthetic deliberate edit length=" + expected.length());
    }

    private int clearCurrent() throws Exception {
        int count = 0;
        // Three digits is the real editor's documented maximum length. A Wear
        // IME may begin empty or disable deletion after the first real touch.
        while (count < 3 && press("delete", true)) count++;
        return count;
    }

    private boolean press(String role, boolean optional) throws Exception {
        Keyboard keyboard = awaitKey(role, optional);
        if (keyboard == null) return false;
        Key key = keyboard.unique(role);
        revalidate(keyboard, key, role);
        tap(key.bounds);
        return true;
    }

    private Keyboard awaitKey(String role, boolean optional) {
        long deadline = SystemClock.uptimeMillis() + (optional ? 550 : 4500);
        Keyboard observed;
        do {
            observed = readKeyboard();
            if (observed.present() && observed.unique(role) != null && sameEditorFocused()) return observed;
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

    private void revalidate(Keyboard previous, Key oldKey, String role) {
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
                && oldKey.bounds.equals(actual.bounds) && safePoint[0], "actual IME owner or key changed before physical touch");
    }

    private static boolean sameWindow(Keyboard a, Keyboard b) {
        return a.present() && b.present() && a.windowId == b.windowId && a.bounds.equals(b.bounds)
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

    private Frame capture(Keyboard keyboard, String file) throws Exception {
        Bitmap actual = runner.getUiAutomation().takeScreenshot();
        check(actual != null, "missing actual IME compositor screenshot");
        try {
            check(sameEditorFocused() && sameWindow(keyboard, readKeyboard())
                            && Rect.intersects(keyboard.bounds, new Rect(0, 0, actual.getWidth(), actual.getHeight())),
                    "actual IME owner/window changed while capturing");
            return new Frame(actual.getWidth(), actual.getHeight(), glyphs.save(actual, file), selected, keyboard.windowPackage);
        } finally { actual.recycle(); }
    }
    private void diagnostic(Throwable primary) {
        try { primary.addSuppressed(new AssertionError(readKeyboard().describe())); } catch (Throwable t) { primary.addSuppressed(t); }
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
                result.count++; result.windowId = window.getId(); result.bounds = r;
                AccessibilityNodeInfo node = window.getRoot();
                if (node != null) try {
                    CharSequence observed = node.getPackageName();
                    result.windowPackage = observed == null ? "" : observed.toString();
                    result.selectedOwner = selectedPackage.equals(result.windowPackage) && selected.equals(currentIme());
                    if (result.selectedOwner) collect(node, result, new int[]{0});
                } finally { node.recycle(); }
            }
        } finally { for (AccessibilityWindowInfo window : windows) window.recycle(); }
        return result;
    }
    private static void collect(AccessibilityNodeInfo node, Keyboard keyboard, int[] visited) {
        if (++visited[0] > 256 || !keyboard.windowPackage.contentEquals(node.getPackageName() == null ? "" : node.getPackageName())) return;
        if (node.isVisibleToUser() && node.isEditable()) {
            Rect editor = new Rect(); node.getBoundsInScreen(editor);
            CharSequence raw = node.getText();
            if (keyboard.bounds.contains(editor) && raw != null && raw.toString().matches("[0-9]{0,3}"))
                keyboard.numericEditors.add(raw.toString());
        }
        if (node.isVisibleToUser() && !node.isEditable()) {
            Rect actual = new Rect(); node.getBoundsInScreen(actual);
            if (keyboard.bounds.contains(actual) && actual.width() >= 8 && actual.height() >= 8) {
                String text = safe(node.getText()), description = safe(node.getContentDescription());
                String id = safe(node.getViewIdResourceName()); int slash = id.lastIndexOf('/');
                if (slash >= 0) id = id.substring(slash + 1);
                if (!text.isEmpty() || !description.isEmpty() || !id.isEmpty())
                    keyboard.keys.add(new Key(actual, text, description, id, node.isEnabled(), node.isClickable()
                            || (node.getActions() & AccessibilityNodeInfo.ACTION_CLICK) != 0));
            }
        }
        for (int i = 0; i < node.getChildCount() && visited[0] < 256; i++) {
            AccessibilityNodeInfo child = node.getChild(i);
            if (child != null) try { collect(child, keyboard, visited); } finally { child.recycle(); }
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
    private void tap(Rect location) {
        long down = SystemClock.uptimeMillis();
        for (int action : new int[]{MotionEvent.ACTION_DOWN, MotionEvent.ACTION_UP}) {
            MotionEvent event = MotionEvent.obtain(down, SystemClock.uptimeMillis(), action, location.centerX(), location.centerY(), 0);
            event.setSource(InputDevice.SOURCE_TOUCHSCREEN);
            try { runner.sendPointerSync(event); } finally { event.recycle(); }
            SystemClock.sleep(80);
        }
        runner.waitForIdleSync(); SystemClock.sleep(100);
    }
    private static void check(boolean ok, String message) { if (!ok) throw new AssertionError(message); }
}
