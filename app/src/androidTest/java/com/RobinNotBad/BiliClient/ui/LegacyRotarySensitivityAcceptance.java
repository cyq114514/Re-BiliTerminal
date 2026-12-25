package com.RobinNotBad.BiliClient.ui;

import android.app.Activity;
import android.app.Application;
import android.app.Instrumentation;
import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;
import android.graphics.Bitmap;
import android.graphics.Rect;
import android.os.Build;
import android.os.Bundle;
import android.os.SystemClock;
import android.text.Layout;
import android.util.Base64;
import android.util.Base64OutputStream;
import android.util.Xml;
import android.view.InputDevice;
import android.view.KeyEvent;
import android.view.MotionEvent;
import android.view.View;
import android.view.ViewGroup;
import android.view.ViewConfiguration;
import android.widget.EditText;
import android.widget.ScrollView;
import android.widget.TextView;

import org.xmlpull.v1.XmlPullParser;

import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;

/** Framework-only acceptance on isolated legacy API19/21/28 AVDs.
 * On API19 the compositor itself is 240x240, not a cropped or synthetic view.
 * Deliberately no AndroidX activity driver/lambdas for the Dalvik runner. */
final class LegacyRotarySensitivityAcceptance {
    private static final String PREFIX = "ui_rotatory_sensitivity";
    private static final String SETTINGS = "com.RobinNotBad.BiliClient.activity.settings.SettingUIActivity";
    private static final String[] TIERS = {"detail", "comment", "general"};
    private static final String[] RAW = {"999", "55", "3"};
    private static final int[] RESULT = {150, 55, 10};
    private final Instrumentation runner;
    private final Context target;

    LegacyRotarySensitivityAcceptance(Instrumentation runner) {
        this.runner = runner;
        target = runner.getTargetContext();
    }

    void run() throws Exception {
        runner.waitForIdleSync();
        check("com.RobinNotBad.BiliClient.re.test".equals(target.getPackageName())
                && ("goldfish".equals(Build.HARDWARE) || "ranchu".equals(Build.HARDWARE)), "disposable guest only");
        SharedPreferences prefs = target.getSharedPreferences("default", 0);
        check(prefs.getLong("mid", 0L) == 0L, "signed-out guest only");
        check(prefs.edit().putFloat("dpi", 1.8f).putBoolean("ui_landscape", false)
                .remove(PREFIX).remove(PREFIX + "_detail").remove(PREFIX + "_comment")
                .remove(PREFIX + "_general").remove("ui_rotatory_recycler")
                .putFloat("ui_rotatory_scroll", 0.25f).commit(), "seed original low legacy multiplier");
        // Compare the actual application-owned preference object to the instrumentation
        // target (not just a value from an arbitrary cached Context).
        final SharedPreferences owner = (SharedPreferences) target.getClassLoader()
                .loadClass("com.RobinNotBad.BiliClient.util.SharedPreferencesUtil")
                .getMethod("getSharedPreferences").invoke(null);
        check(owner != null, "actual app preference owner unavailable");
        final Application app = (Application) target.getApplicationContext();
        int[] expected = {50, 50, 50};
        for (int n = 0; n < TIERS.length; n++) {
            final int index = n;
            final int viewId = id("rotary_sensitivity_" + TIERS[n] + "_input");
            final String key = PREFIX + "_" + TIERS[index];
            final LifecycleProbe life = new LifecycleProbe(owner, prefs, key);
            // Register before opening: the paused/destroyed callbacks must refer to the
            // very same resumed Activity that received the real touch and typed digits.
            // Nested resources preserve the first failure and unregister even if retire fails.
            try (AutoCloseable registration = observe(app, life)) {
                final Activity screen = open(viewId);
                try (AutoCloseable retirement = retire(screen)) {
                    final Rect location = revealAndAwait(screen, viewId);
                    check(life.resumed == screen && screen.getApplication() == app,
                            "actual settings lifecycle owner was not resumed");
                    check(owner == screen.getApplicationContext().getSharedPreferences("default", Context.MODE_PRIVATE),
                            "application-owned preference instance differs");
                    onMain(new Runnable() {
                        @Override public void run() {
                            check(screen.getResources().getDisplayMetrics().densityDpi == 288, "1.8x activity density");
                            for (int k = 0; k < TIERS.length; k++) {
                                EditText input = (EditText) screen.findViewById(id("rotary_sensitivity_" + TIERS[k] + "_input"));
                                check(input != null && input.getText().toString().equals(String.valueOf(expected[k])),
                                        "restored independent " + TIERS[k] + " value");
                            }
                            EditText input = (EditText) screen.findViewById(viewId);
                            check(input.getPaint().measureText("150") <= input.getWidth()
                                    - input.getCompoundPaddingLeft() - input.getCompoundPaddingRight(), "digits clip");
                            TextView label = (TextView) ((ViewGroup) input.getParent()).getChildAt(0);
                            Layout layout = label.getLayout();
                            check(layout != null && layout.getLineCount() > 0
                                    && layout.getLineEnd(layout.getLineCount() - 1) == label.length(), "label text clipped");
                            for (int line = 0; line < layout.getLineCount(); line++)
                                check(layout.getEllipsisCount(line) == 0, "label ellipsized");
                        }
                    });
                    String frame = capture(TIERS[index]);
                    Rect beforeEditor = visibleWindow(screen);
                    check(!beforeEditor.isEmpty(), "missing pre-edit physical visible frame");
                    tap(location);
                    runner.waitForIdleSync();
                    onMain(new Runnable() {
                        @Override public void run() {
                            EditText input = (EditText) screen.findViewById(viewId);
                            check(input.isFocused() && input.hasFocus(), "actual tap did not focus " + TIERS[index]);
                        }
                    });
                    runner.sendKeyDownUpSync(KeyEvent.KEYCODE_MOVE_END);
                    for (int k = 0; k < 4; k++) runner.sendKeyDownUpSync(KeyEvent.KEYCODE_DEL);
                    for (char digit : RAW[index].toCharArray())
                        runner.sendKeyDownUpSync(KeyEvent.KEYCODE_0 + digit - '0');
                    runner.waitForIdleSync();
                    onMain(new Runnable() {
                        @Override public void run() {
                            EditText input = (EditText) screen.findViewById(viewId);
                            check(input.isFocused() && RAW[index].equals(input.getText().toString()),
                                    "actual key events not received by the intended editor");
                        }
                    });
                    // Use actual user Back (with a second Back only after a physical IME
                    // visible-to-hidden frame transition on the same focused owner). No
                    // call to finish(), save(), or a focus setter can establish acceptance.
                    BackProof back = leaveWithBack(screen, beforeEditor);
                    check(life.paused == screen && life.destroyed == screen,
                            "actual settings pause/destroy not observed");
                    int appValue = owner.getInt(key, -1), targetValue = prefs.getInt(key, -1);
                    String observation = " tier=" + TIERS[index] + " sameOwner=" + (owner == prefs)
                            + " ownerAtPause=" + life.ownerAtPause + " targetAtPause=" + life.targetAtPause
                            + " app=" + appValue + " target=" + targetValue;
                    check(Integer.valueOf(RESULT[index]).equals(life.ownerAtPause)
                                    && Integer.valueOf(RESULT[index]).equals(life.targetAtPause)
                                    && appValue == RESULT[index] && targetValue == RESULT[index],
                            "save on actual Back/pause" + observation);
                    check(owner == prefs, "app and instrumentation preference identity differ" + observation);
                    awaitDiskValue(key, RESULT[index]);
                    expected[index] = RESULT[index];
                    for (int k = 0; k < TIERS.length; k++) {
                        String tierKey = PREFIX + "_" + TIERS[k];
                        if (k <= index) check(owner.getInt(tierKey, -1) == expected[k]
                                && prefs.getInt(tierKey, -1) == expected[k], "independent " + tierKey);
                        else check(!owner.contains(tierKey) && !prefs.contains(tierKey),
                                "visit materialized an untouched tier " + tierKey);
                    }
                    check(!owner.contains(PREFIX) && !prefs.contains(PREFIX)
                                    && owner.getFloat("ui_rotatory_scroll", -1f) == 0.25f
                                    && prefs.getFloat("ui_rotatory_scroll", -1f) == 0.25f,
                            "upgrade rewrote original preference");
                    Bundle leave = new Bundle();
                    leave.putString("stream", "\nROTARY_LEAVE_WITNESS" + observation
                            + " resumed=true paused=true destroyed=true actualBack=true disk=true "
                            + back.describe() + "\n");
                    runner.sendStatus(0, leave);
                    Bundle status = new Bundle();
                    status.putString("stream", "\nROTARY_LEGACY " + TIERS[index] + " dpi=288 initial=50 raw="
                            + RAW[index] + " stored=" + RESULT[index] + " touched=true frame=" + frame + "\n");
                    runner.sendStatus(0, status);
                }
            }
        }

        // The next iteration already verifies all previously edited fields on a fresh
        // real Activity. Reopen once more after the last edit to prove GENERAL too.
        final int lastId = id("rotary_sensitivity_general_input");
        final LifecycleProbe last = new LifecycleProbe(owner, prefs, PREFIX + "_general");
        try (AutoCloseable registration = observe(app, last)) {
            final Activity reopened = open(lastId);
            try (AutoCloseable retirement = retire(reopened)) {
                revealAndAwait(reopened, lastId);
                check(last.resumed == reopened, "final actual settings reopen did not resume");
                onMain(new Runnable() {
                    @Override public void run() {
                        for (int k = 0; k < TIERS.length; k++) {
                            EditText input = (EditText) reopened.findViewById(id("rotary_sensitivity_" + TIERS[k] + "_input"));
                            check(input != null && String.valueOf(RESULT[k]).equals(input.getText().toString()),
                                    "final reopened actual " + TIERS[k] + " field");
                        }
                    }
                });
                Bundle reopenedStatus = new Bundle();
                reopenedStatus.putString("stream", "\nROTARY_REOPEN_WITNESS detail=150 comment=55 general=10 actualResumed=true\n");
                runner.sendStatus(0, reopenedStatus);
            }
        }
    }

    private Activity open(int viewId) {
        return runner.startActivitySync(new Intent().setClassName(target, SETTINGS)
                .putExtra("settings_ui_anchor", viewId)
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_CLEAR_TASK));
    }

    private AutoCloseable observe(final Application app, final LifecycleProbe life) {
        onMain(new Runnable() {
            @Override public void run() { app.registerActivityLifecycleCallbacks(life); }
        });
        return new AutoCloseable() {
            @Override public void close() {
                onMain(new Runnable() {
                    @Override public void run() { app.unregisterActivityLifecycleCallbacks(life); }
                });
            }
        };
    }

    /** Cleanup only. Try-with-resources suppresses a retirement failure onto the
     * initial test failure; no programmatic finish is accepted as the actual Back. */
    private AutoCloseable retire(final Activity screen) {
        return new AutoCloseable() {
            @Override public void close() {
                if (!screenState(screen)[0]) LegacyRotarySensitivityAcceptance.this.close(screen);
            }
        };
    }

    private static final class LifecycleProbe implements Application.ActivityLifecycleCallbacks {
        final SharedPreferences owner, target;
        final String key;
        volatile Activity resumed, paused, destroyed;
        volatile Object ownerAtPause, targetAtPause;

        LifecycleProbe(SharedPreferences owner, SharedPreferences target, String key) {
            this.owner = owner; this.target = target; this.key = key;
        }

        @Override public void onActivityCreated(Activity a, Bundle b) {}
        @Override public void onActivityStarted(Activity a) {}
        @Override public void onActivityResumed(Activity a) {
            if (SETTINGS.equals(a.getClass().getName())) resumed = a;
        }
        @Override public void onActivityPaused(Activity a) {
            if (a != resumed) return;
            ownerAtPause = owner.getAll().get(key);
            targetAtPause = target.getAll().get(key);
            paused = a;
        }
        @Override public void onActivityStopped(Activity a) {}
        @Override public void onActivitySaveInstanceState(Activity a, Bundle b) {}
        @Override public void onActivityDestroyed(Activity a) {
            if (a == resumed) destroyed = a;
        }
    }

    private boolean[] screenState(final Activity screen) {
        final boolean[] state = new boolean[3];
        onMain(new Runnable() {
            @Override public void run() {
                state[0] = screen.isDestroyed();
                state[1] = screen.isFinishing();
                state[2] = screen.hasWindowFocus();
            }
        });
        return state;
    }

    private Rect visibleWindow(final Activity screen) {
        final Rect bounds = new Rect();
        onMain(new Runnable() {
            @Override public void run() {
                screen.getWindow().getDecorView().getWindowVisibleDisplayFrame(bounds);
            }
        });
        return bounds;
    }

    private static final class BackProof {
        int count;
        boolean imeInitiallyVisible, imeDismissed;
        final Rect baseline;
        Rect firstFrame, lastFrame;

        BackProof(Rect baseline) { this.baseline = new Rect(baseline); }

        String describe() {
            return "backCount=" + count + " imeInitiallyVisible=" + imeInitiallyVisible
                    + " imeDismissed=" + imeDismissed + " baseline=" + baseline.toShortString()
                    + " beforeBack=" + firstFrame + " afterBack=" + lastFrame;
        }
    }

    private BackProof leaveWithBack(final Activity screen, Rect baseline) {
        long end = SystemClock.uptimeMillis() + 6000;
        final int[] slop = new int[1];
        onMain(new Runnable() {
            @Override public void run() { slop[0] = ViewConfiguration.get(screen).getScaledTouchSlop(); }
        });
        int keyboardTravel = Math.max(slop[0] + 4, baseline.height() / 8);
        int tolerance = Math.max(2, Math.min(12, slop[0] / 2));
        BackProof proof = new BackProof(baseline);
        do {
            boolean[] state = screenState(screen);
            if (state[0]) {
                check(proof.count > 0, "screen retired before real Back");
                return proof;
            }
            if (state[2] && !state[1]) {
                Rect frame = visibleWindow(screen);
                if (proof.count == 0 && !frame.isEmpty()) {
                    proof.firstFrame = frame;
                    // Window-visible frame reflects the actual IME exclusion on old APIs
                    // (including API19, where UiAutomation window enumeration is absent).
                    // Require substantial physical bottom and height loss, not just focus.
                    proof.imeInitiallyVisible = baseline.bottom - frame.bottom >= keyboardTravel
                            && baseline.height() - frame.height() >= keyboardTravel
                            && Math.abs(frame.left - baseline.left) <= tolerance
                            && Math.abs(frame.top - baseline.top) <= tolerance
                            && Math.abs(frame.right - baseline.right) <= tolerance;
                    runner.sendKeyDownUpSync(KeyEvent.KEYCODE_BACK);
                    proof.count = 1;
                } else {
                    proof.lastFrame = frame;
                    if (proof.count == 1 && proof.imeInitiallyVisible && !frame.isEmpty()
                            && frame.bottom - proof.firstFrame.bottom >= keyboardTravel
                            && Math.abs(frame.bottom - baseline.bottom) <= tolerance
                            && Math.abs(frame.height() - baseline.height()) <= tolerance
                            && Math.abs(frame.left - baseline.left) <= tolerance
                            && Math.abs(frame.top - baseline.top) <= tolerance
                            && Math.abs(frame.right - baseline.right) <= tolerance) {
                        // Same Activity is still active; a real IME-visible -> hidden
                        // transition occurred. Otherwise never send the second Back.
                        boolean[] owned = screenState(screen);
                        if (!owned[0] && !owned[1] && owned[2]) {
                            proof.imeDismissed = true;
                            runner.sendKeyDownUpSync(KeyEvent.KEYCODE_BACK);
                            proof.count = 2;
                        }
                    }
                }
            }
            runner.waitForIdleSync();
            SystemClock.sleep(100);
        } while (SystemClock.uptimeMillis() < end);
        throw new AssertionError("actual Back failed to retire settings; " + proof.describe());
    }

    /** SharedPreferences.apply() can flush asynchronously. Verify the app-private
     * default.xml itself (only the owned synthetic tier key, not any other values). */
    private void awaitDiskValue(String key, int expected) throws Exception {
        File file = new File(target.getApplicationInfo().dataDir, "shared_prefs/default.xml");
        long deadline = SystemClock.uptimeMillis() + 6000;
        Integer observed = null;
        Exception readError = null;
        do {
            try (FileInputStream stream = new FileInputStream(file)) {
                XmlPullParser xml = Xml.newPullParser();
                xml.setInput(stream, null);
                observed = null;
                for (int event = xml.getEventType(); event != XmlPullParser.END_DOCUMENT; event = xml.next()) {
                    if (event != XmlPullParser.START_TAG || !key.equals(xml.getAttributeValue(null, "name"))) continue;
                    check(observed == null && "int".equals(xml.getName()), "duplicate/wrong stored tier type");
                    observed = Integer.valueOf(xml.getAttributeValue(null, "value"));
                }
                readError = null;
                if (Integer.valueOf(expected).equals(observed)) return;
            } catch (java.io.IOException | org.xmlpull.v1.XmlPullParserException e) {
                readError = e;
            }
            SystemClock.sleep(100);
        } while (SystemClock.uptimeMillis() < deadline);
        AssertionError error = new AssertionError("raw stored tier expected=" + expected + " actual=" + observed);
        if (readError != null) error.addSuppressed(readError);
        throw error;
    }

    private Rect revealAndAwait(final Activity screen, final int viewId) {
        // Center the chosen row when it is below the initial viewport; this is a real scroll container.
        long deadline = SystemClock.uptimeMillis() + 12000;
        boolean acknowledged = false;
        while (SystemClock.uptimeMillis() < deadline) {
            final Rect[] result = new Rect[1];
            onMain(new Runnable() {
                @Override public void run() {
                    if (!screen.hasWindowFocus()) return;
                    View input = screen.findViewById(viewId);
                    ScrollView scroll = (ScrollView) screen.findViewById(id("scrollView"));
                    if (input == null || scroll == null || input.getWidth() <= 0 || input.getHeight() <= 0) return;
                    Rect bounds = new Rect();
                    input.getDrawingRect(bounds);
                    scroll.offsetDescendantRectToMyCoords(input, bounds);
                    // ScrollView's coordinates already include its own scrolling offset.
                    int pos = Math.max(0, bounds.centerY() - scroll.getHeight() / 2);
                    if (Math.abs(scroll.getScrollY() - pos) > 2) scroll.scrollTo(0, pos);
                    Rect visible = new Rect();
                    if (!input.getGlobalVisibleRect(visible) || visible.width() < 20 || visible.height() < 18
                            || visible.height() < input.getHeight() * 0.8f) return;
                    int[] root = new int[2];
                    input.getRootView().getLocationOnScreen(root);
                    visible.offset(root[0], root[1]);
                    result[0] = visible;
                }
            });
            if (result[0] != null) return result[0];
            if (!acknowledged && Build.VERSION.SDK_INT == 28 && !screen.hasWindowFocus())
                acknowledged = Api28DebugWarning.acknowledge(runner);
            SystemClock.sleep(120);
        }
        throw new AssertionError("legacy field not reachable under 1.8x: " + viewId);
    }

    private String capture(String tier) throws Exception {
        runner.waitForIdleSync();
        Bitmap screen = runner.getUiAutomation().takeScreenshot();
        check(screen != null, "legacy screenshot unavailable");
        try {
            if (Build.VERSION.SDK_INT == 19)
                check(screen.getWidth() == 240 && screen.getHeight() == 240, "API19 physical compositor not 240x240");
            File dir = new File(target.getFilesDir(), "rotary-sensitivity");
            check(dir.isDirectory() || dir.mkdir(), "private fixture screenshot directory");
            try (FileOutputStream file = new FileOutputStream(new File(dir, "rotary-legacy-" + tier + ".png.b64"));
                 Base64OutputStream out = new Base64OutputStream(file, Base64.NO_WRAP)) {
                check(screen.compress(Bitmap.CompressFormat.PNG, 100, out), "legacy screenshot encoding");
            }
            return screen.getWidth() + "x" + screen.getHeight();
        } finally { screen.recycle(); }
    }

    private void tap(Rect location) {
        long down = SystemClock.uptimeMillis();
        for (int action : new int[]{MotionEvent.ACTION_DOWN, MotionEvent.ACTION_UP}) {
            MotionEvent ev = MotionEvent.obtain(down, SystemClock.uptimeMillis(), action,
                    location.centerX(), location.centerY(), 0);
            ev.setSource(InputDevice.SOURCE_TOUCHSCREEN);
            try { runner.sendPointerSync(ev); } finally { ev.recycle(); }
            SystemClock.sleep(80);
        }
    }

    private void close(final Activity screen) {
        onMain(new Runnable() {
            @Override public void run() { screen.finish(); }
        });
        long end = SystemClock.uptimeMillis() + 6000;
        while (!screen.isDestroyed() && SystemClock.uptimeMillis() < end) {
            runner.waitForIdleSync();
            SystemClock.sleep(100);
        }
        check(screen.isDestroyed(), "settings screen failed to finish");
    }

    private void onMain(final Runnable action) {
        final Throwable[] error = new Throwable[1];
        runner.runOnMainSync(new Runnable() {
            @Override public void run() {
                try { action.run(); } catch (Throwable t) { error[0] = t; }
            }
        });
        if (error[0] != null) throw new AssertionError(error[0]);
    }

    private int id(String name) {
        int value = target.getResources().getIdentifier(name, "id", target.getPackageName());
        check(value != 0, "missing expected real view " + name);
        return value;
    }

    private static void check(boolean ok, String message) {
        if (!ok) throw new AssertionError(message);
    }
}
