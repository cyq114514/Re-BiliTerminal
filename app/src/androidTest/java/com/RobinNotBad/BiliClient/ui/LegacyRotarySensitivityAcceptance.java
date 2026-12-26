package com.RobinNotBad.BiliClient.ui;

import android.app.Activity;
import android.app.Application;
import android.app.Instrumentation;
import android.app.UiAutomation;
import android.accessibilityservice.AccessibilityServiceInfo;
import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;
import android.graphics.Rect;
import android.os.Build;
import android.os.Bundle;
import android.os.Looper;
import android.os.SystemClock;
import android.text.Layout;
import android.text.Editable;
import android.text.TextWatcher;
import android.util.Xml;
import android.view.InputDevice;
import android.view.KeyEvent;
import android.view.KeyCharacterMap;
import android.view.MotionEvent;
import android.view.View;
import android.view.ViewGroup;
import android.view.ViewConfiguration;
import android.view.ViewTreeObserver;
import android.view.inputmethod.BaseInputConnection;
import android.view.Window;
import android.view.accessibility.AccessibilityWindowInfo;
import android.widget.EditText;
import android.widget.ScrollView;
import android.widget.TextView;

import androidx.appcompat.view.WindowCallbackWrapper;

import org.xmlpull.v1.XmlPullParser;

import java.io.File;
import java.io.FileInputStream;
import java.util.List;
import java.util.ArrayList;
import java.util.Map;
import java.lang.reflect.Field;

/** Framework-only acceptance on isolated legacy API19/21/28 AVDs.
 * On API19 the compositor itself is 240x240, not a cropped or synthetic view.
 * Deliberately no AndroidX activity driver/lambdas for the Dalvik runner. */
final class LegacyRotarySensitivityAcceptance {
    private static final String PREFIX = "ui_rotatory_sensitivity";
    private static final String SETTINGS = "com.RobinNotBad.BiliClient.activity.settings.SettingUIActivity";
    private static final String PARENT = "com.RobinNotBad.BiliClient.activity.settings.SettingMainActivity";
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
        final LegacyRotaryGlyphEvidence glyphs = new LegacyRotaryGlyphEvidence(runner);
        // Start the real settings parent once. Each child is entered by physically
        // tapping its actual "界面设置" card, so Back returns to a normal task host.
        // CLEAR_TASK is used only to establish this parent, never to launch a child.
        try (AutoCloseable imeObserver = observeImeWindows()) {
            final Activity parent = runner.startActivitySync(new Intent().setClassName(target, PARENT)
                    .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_CLEAR_TASK));
            try (AutoCloseable parentCleanup = retireParent(parent)) {
                check(parent.getApplication() == app && PARENT.equals(parent.getClass().getName()),
                        "actual settings parent belongs to another Application");
                // API28 Wear has a separate full-screen IME buffer. First prove
                // a deliberate empty/cancel leaves the original value intact.
                final String wearCancel = Build.VERSION.SDK_INT == 28 ? verifyWearImeCancel(parent, app, owner, prefs, glyphs) : "";
                for (int n = 0; n < TIERS.length; n++) {
                    final int index = n;
                    final int viewId = id("rotary_sensitivity_" + TIERS[n] + "_input");
                    final String key = PREFIX + "_" + TIERS[index];
                    final LifecycleProbe life = new LifecycleProbe(owner, prefs, key, parent);
                    // Register before opening: the paused/destroyed callbacks must refer to the
                    // very same resumed Activity that received the real touch and typed digits.
                    // Nested resources preserve the first failure and unregister even if retire fails.
                    try (AutoCloseable registration = observe(app, life)) {
                        final Activity screen = openFromParent(parent, life);
                        try (AutoCloseable retirement = retire(screen, life);
                             AutoCloseable backObserver = observeBack(screen, life)) {
                            final LegacyRotaryGlyphEvidence.Hit labelFrame = glyphs.capture(screen, viewId, true,
                                    LegacyRotaryGlyphEvidence.label(index), "rotary-legacy-" + TIERS[index] + "-label");
                            final String shown = String.valueOf(expected[index]);
                            final LegacyRotaryGlyphEvidence.Hit editorFrame = glyphs.capture(screen, viewId, false,
                                    shown, "rotary-legacy-" + TIERS[index]);
                            check(life.screen == screen && life.resumes > 0 && life.otherChildren == 0
                                            && screen.getApplication() == app,
                                    "actual settings lifecycle owner was not resumed: " + life.describe());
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
                            String frame = editorFrame.frame();
                            check(labelFrame.frame().equals(frame), "actual label/editor display changed");
                            try (AutoCloseable traceRegistration = observeTrace(screen, viewId, life)) {
                                Rect beforeEditor = visibleWindow(screen);
                                check(!beforeEditor.isEmpty(), "missing pre-edit physical visible frame");
                                life.trace.recordFromRunner("before-target-tap");
                                Rect location = glyphs.revalidateEditor(screen, viewId, shown, editorFrame);
                                tap(location);
                                runner.waitForIdleSync();
                                onMain(new Runnable() {
                                    @Override public void run() {
                                        EditText input = (EditText) screen.findViewById(viewId);
                                        check(input.isFocused() && input.hasFocus(), "actual tap did not focus " + TIERS[index]);
                                    }
                                });
                                String committedIme = "";
                                if (Build.VERSION.SDK_INT == 28) {
                                    onMain(new Runnable() { @Override public void run() { life.trace.armWearEdit(); } });
                                    LegacyWearRotaryIme keyboard = new LegacyWearRotaryIme(runner, screen, viewId, glyphs,
                                            "rotary-legacy-" + TIERS[index]);
                                    committedIme = keyboard.enterAndCommit(RAW[index]).receipt();
                                } else {
                                    runner.sendKeyDownUpSync(KeyEvent.KEYCODE_MOVE_END);
                                    for (int k = 0; k < 4; k++) runner.sendKeyDownUpSync(KeyEvent.KEYCODE_DEL);
                                    for (char digit : RAW[index].toCharArray())
                                        runner.sendKeyDownUpSync(KeyEvent.KEYCODE_0 + digit - '0');
                                }
                                runner.waitForIdleSync();
                                final String[] wearEditWitness = {""};
                                onMain(new Runnable() {
                                    @Override public void run() {
                                        EditText input = (EditText) screen.findViewById(viewId);
                                        if (Build.VERSION.SDK_INT == 28) {
                                            // Real Done can synchronously clear focus. Product saveRotaryInput
                                            // then normalizes/clamps and persists before this main-thread
                                            // read. Require the previously armed real TextWatcher event,
                                            // then the actual ordered normalization/pref/focus callbacks,
                                            // or the original focused raw state for later Back/pause-save.
                                            wearEditWitness[0] = life.trace.finishWearEdit(RAW[index], RESULT[index]);
                                        } else {
                                            check(input == life.trace.input && life.screen == screen && screen.hasWindowFocus()
                                                            && input.isFocused() && RAW[index].equals(input.getText().toString()),
                                                    "actual committed key events not received by the intended editor");
                                        }
                                        life.trace.record("typed-exact");
                                    }
                                });
                                // Real system Back: the requested finish is NOT destruction. BaseActivity
                                // overrides isDestroyed() to include isFinishing(), so only actual
                                // same-instance lifecycle callbacks and the real parent return may finish this test.
                                BackProof back;
                                try {
                                    back = leaveWithBack(screen, beforeEditor, life);
                                } catch (AssertionError failure) {
                                    // A real title tap can diagnose whether the settings save path works
                                    // independently of physical Back. It may NEVER turn this red into a pass.
                                    try { diagnoseTitleReturn(screen, life, key, RESULT[index]); }
                                    catch (Throwable diagnosticFailure) { failure.addSuppressed(diagnosticFailure); }
                                    throw failure;
                                }
                                check(life.retired(screen) && life.parentResumes > 0 && screenState(parent)[2],
                                        "actual settings pause/stop/destroy and parent return not observed: " + life.describe());
                                int appValue = owner.getInt(key, -1), targetValue = prefs.getInt(key, -1);
                                String observation = " tier=" + TIERS[index] + " sameOwner=" + (owner == prefs)
                                        + " ownerAtPause=" + life.ownerAtPause + " targetAtPause=" + life.targetAtPause
                                        + " app=" + appValue + " target=" + targetValue;
                                check(Integer.valueOf(RESULT[index]).equals(life.ownerAtPause)
                                                && Integer.valueOf(RESULT[index]).equals(life.targetAtPause)
                                                && appValue == RESULT[index] && targetValue == RESULT[index],
                                        "save on actual Back/pause" + observation + " " + back.describe()
                                                + " lifecycle=" + life.describe());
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
                                        + " resumed=true paused=true stopped=true destroyed=true parentReturned=true actualBack=true disk=true "
                                        + back.receipt() + " " + life.receipt() + "\n");
                                runner.sendStatus(0, leave);
                                Bundle status = new Bundle();
                                status.putString("stream", "\nROTARY_LEGACY " + TIERS[index] + " dpi=288 initial=50 raw="
                                        + RAW[index] + " stored=" + RESULT[index] + " touched=true frame=" + frame
                                        + " " + labelFrame.receipt("label") + " " + editorFrame.receipt("editor")
                                        + (Build.VERSION.SDK_INT == 28 ? " " + committedIme + " " + wearEditWitness[0]
                                                + (index == 0 ? " " + wearCancel : "") : "") + "\n");
                                runner.sendStatus(0, status);
                            } catch (Exception | Error failure) {
                                if (life.trace != null) failure.addSuppressed(new AssertionError(life.trace.describe()));
                                throw failure;
                            }
                        }
                    }
                }

                // The next iteration already verifies all previously edited fields on a fresh
                // real Activity. Reopen once more after the last edit to prove GENERAL too.
                final LifecycleProbe last = new LifecycleProbe(owner, prefs, PREFIX + "_general", parent);
                try (AutoCloseable registration = observe(app, last)) {
                    final Activity reopened = openFromParent(parent, last);
                    try (AutoCloseable retirement = retire(reopened, last)) {
                        check(last.screen == reopened && last.resumes > 0 && last.otherChildren == 0,
                                "final actual settings reopen did not resume: " + last.describe());
                        StringBuilder actualReopen = new StringBuilder();
                        for (int k = 0; k < TIERS.length; k++) {
                            int field = id("rotary_sensitivity_" + TIERS[k] + "_input");
                            LegacyRotaryGlyphEvidence.Hit proof = glyphs.capture(reopened, field, false,
                                    String.valueOf(RESULT[k]), "rotary-legacy-" + TIERS[k] + "-reopened");
                            actualReopen.append(' ').append(proof.receipt(TIERS[k]));
                        }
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
                        reopenedStatus.putString("stream", "\nROTARY_REOPEN_WITNESS detail=150 comment=55 general=10 actualResumed=true"
                                + actualReopen + "\n");
                        runner.sendStatus(0, reopenedStatus);
                    }
                }
            }
        }
    }

    /** Separate actual Wear IME deliberate-empty/Back cancellation. No synthetic
     * setText, editor action, direct setting write, or simulated lifecycle. */
    private String verifyWearImeCancel(final Activity parent, Application app, SharedPreferences owner,
                                      SharedPreferences prefs, LegacyRotaryGlyphEvidence glyphs) throws Exception {
        final int field = id("rotary_sensitivity_detail_input");
        final String key = PREFIX + "_detail";
        final LifecycleProbe life = new LifecycleProbe(owner, prefs, key, parent);
        check(!owner.contains(key) && !prefs.contains(key), "cancel fixture originally had a tier value");
        try (AutoCloseable registration = observe(app, life)) {
            final Activity screen = openFromParent(parent, life);
            try (AutoCloseable retirement = retire(screen, life);
                 AutoCloseable observer = observeBack(screen, life)) {
                LegacyRotaryGlyphEvidence.Hit frame = glyphs.capture(screen, field, false, "50", "rotary-legacy-detail-cancel-editor");
                try (AutoCloseable trace = observeTrace(screen, field, life)) {
                    Rect baseline = visibleWindow(screen);
                    check(!baseline.isEmpty(), "missing physical pre-cancel frame");
                    tap(glyphs.revalidateEditor(screen, field, "50", frame));
                    runner.waitForIdleSync();
                    onMain(new Runnable() { @Override public void run() {
                        check(life.trace.input.isFocused() && life.screen == screen, "cancel did not focus actual editor");
                    }});
                    LegacyWearRotaryIme keyboard = new LegacyWearRotaryIme(runner, screen, field, glyphs, "rotary-legacy-detail");
                    LegacyWearRotaryIme.Frame cancelFrame = keyboard.prepareDeliberateEmpty();
                    BackProof back = leaveWithBack(screen, baseline, life, "50");
                    check(back.count == 2 && back.windowDismissed && life.retired(screen) && life.parentResumes > 0
                                    && screenState(parent)[2], "actual Wear IME cancel/parent return not witnessed " + back.describe());
                    check(owner == prefs && life.ownerAtPause == null && life.targetAtPause == null
                                    && !owner.contains(key) && !prefs.contains(key),
                            "actual deliberate empty/cancel must preserve original unset tier: " + life.describe());
                    awaitDiskValue(key, null);
                    return "imeCancelTyped=9 imeCancelDelete=true " + cancelFrame.receipt("imeCancel")
                            + " " + cancelFrame.ownerReceipt("imeCancel")
                            + " imeCancelOld=50 imeCancelAfterDismissal=" + back.cancelAfterDismissal + " " + frame.receipt("cancelEditor")
                            + " wearCancelProof tier=detail sameOwner=true ownerAtPause=null targetAtPause=null"
                            + " app=-1 target=-1 resumed=true paused=true stopped=true destroyed=true parentReturned=true actualBack=true disk=true "
                            + back.receipt() + " " + life.receipt();
                } catch (Exception | Error failure) {
                    if (life.trace != null) failure.addSuppressed(new AssertionError(life.trace.describe()));
                    throw failure;
                }
            }
        }
    }

    private Activity openFromParent(final Activity parent, LifecycleProbe life) {
        final Rect hit = revealAndAwait(parent, id("uiSetting"), true);
        check(screenState(parent)[2], "real settings parent lost focus before card tap");
        tap(hit);
        long end = SystemClock.uptimeMillis() + 12000;
        boolean acknowledged = false;
        do {
            Activity screen = life.screen;
            if (screen != null && life.resumes > 0 && life.otherChildren == 0 && screenState(screen)[2])
                return screen;
            if (!acknowledged && Build.VERSION.SDK_INT == 28)
                acknowledged = Api28DebugWarning.acknowledge(runner);
            runner.waitForIdleSync();
            SystemClock.sleep(100);
        } while (SystemClock.uptimeMillis() < end);
        throw new AssertionError("real parent card did not open exact appearance page: " + life.describe());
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

    /** Cleanup only. This may finish a failed test's page, but never supplies an
     * acceptance receipt. The actual Android callbacks must retire the fixed owner. */
    private AutoCloseable retire(final Activity screen, final LifecycleProbe life) {
        return new AutoCloseable() {
            @Override public void close() {
                if (life.destroys == 0) {
                    requestCleanup(screen);
                    long deadline = SystemClock.uptimeMillis() + 6000;
                    while (life.destroys == 0 && SystemClock.uptimeMillis() < deadline) {
                        runner.waitForIdleSync();
                        SystemClock.sleep(100);
                    }
                    check(life.destroys > 0, "cleanup did not observe actual destroy: " + life.describe());
                }
            }
        };
    }

    private AutoCloseable retireParent(final Activity parent) {
        return new AutoCloseable() {
            @Override public void close() {
                requestCleanup(parent);
                runner.waitForIdleSync();
            }
        };
    }

    private static final class LifecycleProbe implements Application.ActivityLifecycleCallbacks {
        final SharedPreferences owner, target;
        final String key;
        final Activity parent;
        volatile Activity screen;
        volatile int resumes, pauses, stops, destroys, parentResumes, otherChildren;
        volatile int backDown, backUp, backHandled, backPairs;
        private long pendingBackDownTime = -1;
        volatile Object ownerAtPause, targetAtPause;
        volatile RotaryTrace trace;
        volatile boolean callbackMainThread = true;
        volatile String order = "";

        LifecycleProbe(SharedPreferences owner, SharedPreferences target, String key, Activity parent) {
            this.owner = owner; this.target = target; this.key = key; this.parent = parent;
        }

        private void record(String event) {
            callbackMainThread &= Looper.myLooper() == Looper.getMainLooper();
            order += event;
        }

        @Override public void onActivityCreated(Activity a, Bundle b) {
            if (!SETTINGS.equals(a.getClass().getName())) return;
            if (screen == null) { screen = a; record("C"); }
            else if (a != screen) otherChildren++;
        }
        @Override public void onActivityStarted(Activity a) { if (a == screen) record("S"); }
        @Override public void onActivityResumed(Activity a) {
            if (a == screen) { resumes++; record("R"); }
            if (a == parent) parentResumes++;
        }
        @Override public void onActivityPaused(Activity a) {
            if (a != screen) return;
            ownerAtPause = owner.getAll().get(key);
            targetAtPause = target.getAll().get(key);
            pauses++;
            record("P");
            if (trace != null) trace.record("application-paused");
        }
        @Override public void onActivityStopped(Activity a) { if (a == screen) {
            stops++; record("T"); if (trace != null) trace.record("application-stopped");
        } }
        @Override public void onActivitySaveInstanceState(Activity a, Bundle b) {}
        @Override public void onActivityDestroyed(Activity a) { if (a == screen) {
            destroys++; record("D"); if (trace != null) trace.record("application-destroyed");
        } }

        boolean retired(Activity a) {
            String events = order;
            int start = events.indexOf("S"), resume = events.indexOf("R", start + 1);
            int pause = events.indexOf("P", resume + 1), stop = events.indexOf("T", pause + 1);
            int destroy = events.indexOf("D", stop + 1);
            return a == screen && events.startsWith("C") && start > 0 && resume > start
                    && pause > resume && stop > pause && destroy > stop && callbackMainThread
                    && resumes > 0 && pauses > 0 && stops > 0 && destroys > 0 && otherChildren == 0;
        }

        String receipt() {
            return "created=" + (screen != null) + " resumes=" + resumes + " pauses=" + pauses
                    + " stops=" + stops + " destroys=" + destroys + " parentResumes=" + parentResumes
                    + " otherChildren=" + otherChildren + " callbackMain=" + callbackMainThread
                    + " order=" + order + " dispatchBackDown=" + backDown
                    + " dispatchBackUp=" + backUp + " dispatchBackHandled=" + backHandled
                    + " dispatchBackPairs=" + backPairs;
        }

        String describe() {
            return receipt() + " ownerAtPause=" + ownerAtPause + " targetAtPause=" + targetAtPause
                    + " app=" + owner.getAll().get(key) + " target=" + target.getAll().get(key);
        }
    }

    /** Passive public Window.Callback observation. Every method delegates to the
     * actual callback exactly once; Back is never consumed or synthesized here. */
    private AutoCloseable observeBack(final Activity screen, final LifecycleProbe life) {
        final Window.Callback[] callbacks = new Window.Callback[2];
        onMain(new Runnable() {
            @Override public void run() {
                callbacks[0] = screen.getWindow().getCallback();
                check(callbacks[0] != null, "missing actual settings window callback");
                callbacks[1] = new WindowCallbackWrapper(callbacks[0]) {
                    @Override public boolean dispatchKeyEvent(KeyEvent event) {
                        boolean back = event != null && event.getKeyCode() == KeyEvent.KEYCODE_BACK;
                        if (back) {
                            if (event.getAction() == KeyEvent.ACTION_DOWN) {
                                life.backDown++;
                                life.pendingBackDownTime = event.getRepeatCount() == 0 ? event.getDownTime() : -1;
                            }
                            if (event.getAction() == KeyEvent.ACTION_UP) {
                                life.backUp++;
                                if (!event.isCanceled() && life.pendingBackDownTime >= 0
                                        && life.pendingBackDownTime == event.getDownTime()) life.backPairs++;
                                life.pendingBackDownTime = -1;
                            }
                        }
                        if (back && life.trace != null) life.trace.record("window-back-" + event.getAction() + "-before");
                        try {
                            boolean handled = super.dispatchKeyEvent(event);
                            if (back && handled) life.backHandled++;
                            return handled;
                        } finally {
                            if (back && life.trace != null) life.trace.record("window-back-" + event.getAction() + "-after");
                        }
                    }
                };
                screen.getWindow().setCallback(callbacks[1]);
            }
        });
        return new AutoCloseable() {
            @Override public void close() {
                onMain(new Runnable() {
                    @Override public void run() {
                        if (screen.getWindow().getCallback() == callbacks[1])
                            screen.getWindow().setCallback(callbacks[0]);
                    }
                });
            }
        };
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


    /** Read-only trace of the one disposable numeric editor and its own synthetic
     * preference. On API28 it also records the armed real callback witness.
     * Never wraps or replaces its product text/focus
     * listeners; the real pause callback is delegated exactly once by the runner. */
    private AutoCloseable observeTrace(final Activity screen, final int viewId, final LifecycleProbe life) {
        final RotaryTrace trace = new RotaryTrace(screen, viewId, life);
        life.trace = trace;
        try {
            onMain(new Runnable() {
                @Override public void run() { trace.attach(); }
            });
        } catch (RuntimeException | Error failure) {
            try {
                onMain(new Runnable() { @Override public void run() { trace.detach(); } });
            } catch (Throwable cleanupFailure) { failure.addSuppressed(cleanupFailure); }
            throw failure;
        }
        return new AutoCloseable() {
            @Override public void close() {
                onMain(new Runnable() {
                    @Override public void run() { trace.detach(); }
                });
            }
        };
    }

    /** Immutable actual snapshots. The expected values are only compared in
     * require(), never written into the emitted receipt. */
    private static final class WearEditSample {
        final String stage, live, mapped, focus, ownerValue, targetValue;
        final boolean window, sameScreen, sameEditor, sameMapped, samePrefs, source, main, active;

        WearEditSample(String stage, String live, String mapped, String focus, boolean window,
                       boolean sameScreen, boolean sameEditor, boolean sameMapped, boolean samePrefs,
                       boolean source, boolean main, boolean active, String ownerValue, String targetValue) {
            this.stage = stage; this.live = live; this.mapped = mapped; this.focus = focus;
            this.window = window; this.sameScreen = sameScreen; this.sameEditor = sameEditor;
            this.sameMapped = sameMapped; this.samePrefs = samePrefs; this.source = source;
            this.main = main; this.active = active; this.ownerValue = ownerValue; this.targetValue = targetValue;
        }
        private static String bit(boolean value) { return value ? "1" : "0"; }
        String receipt() {
            return stage + "," + live + "," + mapped + "," + focus + "," + bit(window)
                    + "," + bit(sameScreen) + "," + bit(sameEditor) + "," + bit(sameMapped)
                    + "," + bit(samePrefs) + "," + bit(source) + "," + bit(main) + "," + bit(active)
                    + "," + ownerValue + "," + targetValue;
        }
        void require(String event, String value, String actualFocus, String pref) {
            check(event.equals(stage) && value.equals(live) && value.equals(mapped) && actualFocus.equals(focus)
                            && window && sameScreen && sameEditor && sameMapped && samePrefs && source && main && active
                            && pref.equals(ownerValue) && pref.equals(targetValue),
                    "actual Wear editor callback/order/value/owner differs: " + receipt());
        }
    }

    /** The exact real callback order is independently checked in the host receipt parser.
     * A still-focused raw edit is valid only while the selected preference remains unset;
     * a focus-lost edit must have normalized (if needed) and saved in the observed order. */
    private static String verifyWearEdit(List<WearEditSample> records, String raw, int normalized) {
        String saved = String.valueOf(normalized);
        check(records.size() >= 3, "missing armed actual Wear TextWatcher or post-Done sample");
        WearEditSample after = records.get(records.size() - 1);
        records.get(0).require("arm", "50", "1", "unset");
        records.get(1).require("text", raw, "1", "unset");
        if ("1".equals(after.focus)) {
            check(records.size() == 3, "focused raw path has unexpected callbacks");
            after.require("after", raw, "1", "unset");
        } else {
            int next = 2;
            if (!raw.equals(saved)) {
                check(records.size() == 6, "missing ordered actual focus-loss normalization/persistence callbacks");
                records.get(next++).require("text", saved, "0", "unset");
            } else {
                check(records.size() == 5, "missing ordered actual focus-loss persistence callbacks");
            }
            records.get(next++).require("pref", saved, "0", saved);
            records.get(next++).require("loss", saved, "0", saved);
            records.get(next).require("after", saved, "0", saved);
        }
        StringBuilder actual = new StringBuilder("wearEditWitness=");
        for (WearEditSample item : records) {
            if (actual.charAt(actual.length() - 1) != '=') actual.append(';');
            actual.append(item.receipt());
        }
        return actual.toString();
    }

    private final class RotaryTrace implements TextWatcher,
            SharedPreferences.OnSharedPreferenceChangeListener,
            ViewTreeObserver.OnGlobalFocusChangeListener,
            KitkatWatchUiDeviceTest.PauseObservation {
        final Activity screen;
        final int viewId;
        final LifecycleProbe life;
        final List<String> events = new ArrayList<>();
        EditText input;
        private boolean detached;
        private volatile List<WearEditSample> wearEdit;
        private volatile boolean wearSnapshotFailed;

        RotaryTrace(Activity screen, int viewId, LifecycleProbe life) {
            this.screen = screen; this.viewId = viewId; this.life = life;
        }

        void attach() {
            input = (EditText) screen.findViewById(viewId);
            check(input != null, "missing owned diagnostic editor");
            input.addTextChangedListener(this);
            input.getRootView().getViewTreeObserver().addOnGlobalFocusChangeListener(this);
            life.owner.registerOnSharedPreferenceChangeListener(this);
            ((KitkatWatchUiDeviceTest) runner).setRotaryPauseObservation(this);
            record("trace-attached");
        }

        void detach() {
            detached = true;
            ((KitkatWatchUiDeviceTest) runner).setRotaryPauseObservation(null);
            life.owner.unregisterOnSharedPreferenceChangeListener(this);
            if (input != null) {
                input.removeTextChangedListener(this);
                ViewTreeObserver observer = input.getRootView().getViewTreeObserver();
                if (observer.isAlive()) observer.removeOnGlobalFocusChangeListener(this);
            }
        }

        @Override public void beforeTextChanged(CharSequence text, int start, int count, int after) {}
        @Override public void onTextChanged(CharSequence text, int start, int before, int count) {}
        @Override public void afterTextChanged(Editable text) {
            record("text-changed");
            if (wearEdit != null) recordWear("text", Looper.myLooper() == Looper.getMainLooper()
                    && text != null && input != null && text == input.getText());
        }
        @Override public void onGlobalFocusChanged(View oldFocus, View newFocus) {
            if (oldFocus == input || newFocus == input) {
                record("focus-changed");
                if (wearEdit != null) recordWear(oldFocus == input && newFocus != input ? "loss" : "gain",
                        oldFocus == input && newFocus != input);
            }
        }
        @Override public void onSharedPreferenceChanged(SharedPreferences preferences, String key) {
            if (life.key.equals(key)) {
                record("tier-preference-changed");
                if (wearEdit != null) recordWear("pref", preferences == life.owner && life.owner == life.target);
            }
        }
        @Override public void beforePause(Activity activity) {
            if (activity == screen) record("instrumentation-before-actual-pause");
        }
        @Override public void afterPause(Activity activity) {
            if (activity == screen) record("instrumentation-after-actual-pause");
        }

        void recordFromRunner(final String stage) {
            runner.runOnMainSync(new Runnable() {
                @Override public void run() { record(stage); }
            });
        }

        synchronized void record(String stage) {
            // This probe never changes state and does not inspect any preference
            // other than the selected synthetic rotary tier.
            if (detached) return;
            try {
                String value = " owner=" + rawPref(life.owner) + " target=" + rawPref(life.target)
                        + " sameOwner=" + (life.owner == life.target);
                if (Looper.myLooper() == Looper.getMainLooper()) {
                    EditText live = (EditText) screen.findViewById(viewId);
                    EditText mapped = mappedInput();
                    value += " liveSame=" + (live == input) + " mapSame=" + (mapped == live)
                            + " live=" + raw(live) + " mapped=" + raw(mapped)
                            + " fieldFocus=" + (live != null && live.hasFocus())
                            + " windowFocus=" + screen.hasWindowFocus() + " finishing=" + screen.isFinishing();
                    if (live != null) value += " composing=" + BaseInputConnection.getComposingSpanStart(live.getText())
                            + ":" + BaseInputConnection.getComposingSpanEnd(live.getText());
                } else value += " nonMain=true";
                if (events.size() < 64) events.add(stage + value);
            } catch (Throwable failure) {
                if (events.size() < 64) events.add(stage + " diagnosticError=" + failure.getClass().getSimpleName());
            }
        }

        void armWearEdit() {
            check(Build.VERSION.SDK_INT == 28 && wearEdit == null && !detached,
                    "wear edit witness only for the actual API28 fixture");
            wearEdit = new ArrayList<>();
            recordWear("arm", input != null && screen.findViewById(viewId) == input);
            check(!wearSnapshotFailed && wearEdit.size() == 1, "could not arm actual owned Wear editor");
            wearEdit.get(0).require("arm", "50", "1", "unset");
        }

        String finishWearEdit(String raw, int normalized) {
            check(wearEdit != null && !detached, "Wear witness was not armed before keypad");
            recordWear("after", input != null && screen.findViewById(viewId) == input);
            check(!wearSnapshotFailed, "invalid or incomplete actual Wear callback snapshots");
            String proof = verifyWearEdit(wearEdit, raw, normalized);
            // The old physical Back/lifecycle/disk/reopen proof remains separate and mandatory.
            wearEdit = null;
            return proof;
        }

        private String observedValue(EditText editor) {
            if (editor == null) return "missing";
            String value = editor.getText().toString();
            return value.matches("[0-9]{0,3}") ? (value.isEmpty() ? "empty" : value) : "invalid";
        }

        private void recordWear(String stage, boolean callbackOwned) {
            if (wearEdit == null || detached) return;
            if (Looper.myLooper() != Looper.getMainLooper() || wearEdit.size() >= 16) {
                wearSnapshotFailed = true; return;
            }
            try {
                EditText live = (EditText) screen.findViewById(viewId);
                EditText mapped = mappedInput();
                boolean focused = live != null && live.isFocused() && live.hasFocus();
                boolean unfocused = live != null && !live.isFocused() && !live.hasFocus();
                wearEdit.add(new WearEditSample(stage, observedValue(live), observedValue(mapped),
                        focused ? "1" : (unfocused ? "0" : "ambiguous"), screen.hasWindowFocus(),
                        life.screen == screen && life.resumes > 0 && life.pauses == 0 && life.otherChildren == 0,
                        live != null && live == input, mapped != null && mapped == live,
                        life.owner == life.target, callbackOwned, Looper.myLooper() == Looper.getMainLooper(),
                        !screen.isFinishing() && !screen.isDestroyed() && live != null && live.isAttachedToWindow(),
                        rawPref(life.owner), rawPref(life.target)));
            } catch (Exception | Error failure) {
                // Do not change product state or throw from its focus/text listeners;
                // reject the entire owned witness at the instrumentation checkpoint.
                wearSnapshotFailed = true;
                if (events.size() < 64) events.add("wear-snapshot-error=" + failure.getClass().getSimpleName());
            }
        }

        private EditText mappedInput() throws Exception {
            Field field = screen.getClass().getDeclaredField("rotarySensitivityInputs");
            field.setAccessible(true);
            Object value = field.get(screen);
            if (!(value instanceof Map)) return null;
            for (Object candidate : ((Map<?, ?>) value).values()) {
                if (candidate instanceof EditText && ((EditText) candidate).getId() == viewId)
                    return (EditText) candidate;
            }
            return null;
        }

        private String rawPref(SharedPreferences preferences) {
            if (!preferences.contains(life.key)) return "unset";
            try { return String.valueOf(preferences.getInt(life.key, -1)); }
            catch (ClassCastException wrongType) { return "wrong-type"; }
        }

        private String raw(EditText field) {
            if (field == null) return "missing";
            String text = field.getText().toString();
            return text.matches("[0-9]{0,3}") ? ("[" + text + "]") : "non-numeric:length=" + text.length();
        }

        synchronized String describe() {
            StringBuilder trace = new StringBuilder("ROTARY_FAILURE_DIAGNOSTIC (same owned synthetic tier only)");
            for (String event : events) trace.append('\n').append(event);
            if (wearEdit != null) {
                trace.append('\n').append("wearSnapshotFailed=").append(wearSnapshotFailed);
                for (WearEditSample observed : wearEdit) trace.append('\n').append(observed.receipt());
            }
            return trace.toString();
        }
    }

    private static final class ImeWindows {
        final boolean available, visible;
        final String bounds;
        ImeWindows(boolean available, boolean visible, String bounds) {
            this.available = available; this.visible = visible; this.bounds = bounds;
        }
        @Override public String toString() {
            return "available=" + available + ",visible=" + visible + ",bounds=" + bounds;
        }
    }

    private AutoCloseable observeImeWindows() {
        if (Build.VERSION.SDK_INT >= 21) return Api21Ime.observe(runner.getUiAutomation());
        return new AutoCloseable() { @Override public void close() {} };
    }

    private ImeWindows imeWindows() {
        return Build.VERSION.SDK_INT >= 21 ? Api21Ime.read(runner.getUiAutomation())
                : new ImeWindows(false, false, "API19");
    }

    // Keep API21-only AccessibilityWindowInfo references behind the version guard
    // so the same test APK can run on Dalvik API19 without class resolution.
    @android.annotation.TargetApi(21)
    private static final class Api21Ime {
        static AutoCloseable observe(final UiAutomation automation) {
            AccessibilityServiceInfo info = automation.getServiceInfo();
            final int original = info.flags;
            info.flags |= AccessibilityServiceInfo.FLAG_RETRIEVE_INTERACTIVE_WINDOWS;
            if (Build.VERSION.SDK_INT == 28) info.flags |= AccessibilityServiceInfo.FLAG_REPORT_VIEW_IDS;
            automation.setServiceInfo(info);
            return new AutoCloseable() {
                @Override public void close() {
                    AccessibilityServiceInfo current = automation.getServiceInfo();
                    current.flags = original;
                    automation.setServiceInfo(current);
                }
            };
        }

        static ImeWindows read(UiAutomation automation) {
            List<AccessibilityWindowInfo> windows = automation.getWindows();
            if (windows == null || windows.isEmpty()) return new ImeWindows(false, false, "no windows");
            boolean visible = false;
            StringBuilder bounds = new StringBuilder();
            try {
                for (AccessibilityWindowInfo window : windows) {
                    if (window.getType() != AccessibilityWindowInfo.TYPE_INPUT_METHOD) continue;
                    Rect actual = new Rect();
                    window.getBoundsInScreen(actual);
                    if (actual.isEmpty()) continue;
                    visible = true;
                    bounds.append(actual.toShortString()).append(';');
                }
                return new ImeWindows(true, visible, bounds.toString());
            } finally {
                for (AccessibilityWindowInfo window : windows) window.recycle();
            }
        }
    }

    private static final class BackProof {
        int count, pairsBeforeFinalBack;
        boolean frameOccluded, imeInitiallyVisible, imeDismissed, frameDismissed, windowDismissed;
        final Rect baseline;
        final int threshold, tolerance;
        Rect firstFrame, lastFrame, dismissalFrame;
        String cancelAfterDismissal;
        ImeWindows firstIme, lastIme, dismissalIme;

        BackProof(Rect baseline, int threshold, int tolerance) {
            this.baseline = new Rect(baseline);
            this.threshold = threshold;
            this.tolerance = tolerance;
        }

        private static String frame(Rect r) {
            return r == null || r.isEmpty() ? "none"
                    : r.left + "," + r.top + "," + r.right + "," + r.bottom;
        }

        private static String windowReceipt(String name, ImeWindows windows) {
            return name + "Available=" + (windows != null && windows.available)
                    + " " + name + "Visible=" + (windows != null && windows.visible)
                    + " " + name + "Bounds=" + (windows != null && windows.visible ? windows.bounds : "none");
        }

        String receipt() {
            return "backCount=" + count + " pairsBeforeFinalBack=" + pairsBeforeFinalBack
                    + " imeInitiallyVisible=" + imeInitiallyVisible
                    + " imeDismissed=" + imeDismissed + " frameOccluded=" + frameOccluded
                    + " frameDismissed=" + frameDismissed + " windowDismissed=" + windowDismissed
                    + " threshold=" + threshold + " tolerance=" + tolerance
                    + " baseline=" + frame(baseline) + " beforeBack=" + frame(firstFrame)
                    + " dismissalFrame=" + frame(dismissalFrame) + " "
                    + windowReceipt("firstWindow", firstIme) + " "
                    + windowReceipt("dismissalWindow", dismissalIme);
        }

        String describe() {
            return receipt() + " lastFrame=" + frame(lastFrame) + " beforeIme={" + firstIme
                    + "} lastIme={" + lastIme + "}";
        }
    }

    private void sendBackPair() {
        // Explicit common downTime: Instrumentation.sendKeyDownUpSync constructs
        // the two KeyEvents independently. Preserve a real matching DOWN/UP pair.
        long down = SystemClock.uptimeMillis();
        runner.sendKeySync(new KeyEvent(down, down, KeyEvent.ACTION_DOWN, KeyEvent.KEYCODE_BACK,
                0, 0, KeyCharacterMap.VIRTUAL_KEYBOARD, 0, 0, InputDevice.SOURCE_KEYBOARD));
        runner.sendKeySync(new KeyEvent(down, SystemClock.uptimeMillis(), KeyEvent.ACTION_UP, KeyEvent.KEYCODE_BACK,
                0, 0, KeyCharacterMap.VIRTUAL_KEYBOARD, 0, 0, InputDevice.SOURCE_KEYBOARD));
    }

    private BackProof leaveWithBack(final Activity screen, Rect baseline, LifecycleProbe life) {
        return leaveWithBack(screen, baseline, life, null);
    }

    private BackProof leaveWithBack(final Activity screen, Rect baseline, LifecycleProbe life,
                                    String expectedAfterImeCancel) {
        long end = SystemClock.uptimeMillis() + 6000;
        final int[] slop = new int[1];
        onMain(new Runnable() {
            @Override public void run() { slop[0] = ViewConfiguration.get(screen).getScaledTouchSlop(); }
        });
        int keyboardTravel = Math.max(slop[0] + 4, baseline.height() / 8);
        int tolerance = Math.max(2, Math.min(12, slop[0] / 2));
        BackProof proof = new BackProof(baseline, keyboardTravel, tolerance);
        do {
            boolean[] state = screenState(screen);
            if (life.retired(screen) && life.parentResumes > 0 && screenState(life.parent)[2]) {
                check(proof.count > 0, "screen retired before real Back");
                check(life.backPairs == proof.pairsBeforeFinalBack + 1,
                        "final physical Back did not deliver one complete owned DOWN/UP pair: "
                                + proof.describe() + " " + life.describe());
                return proof;
            }
            // Do not return when BaseActivity.isDestroyed() reports isFinishing().
            // A finishing window receives no further keys; wait for actual callbacks.
            if (state[2] && !state[0] && !state[1] && life.screen == screen) {
                Rect frame = visibleWindow(screen);
                ImeWindows windows = imeWindows();
                if (proof.count == 0 && !frame.isEmpty()) {
                    proof.firstFrame = frame;
                    // Window-visible frame reflects the actual IME exclusion on old APIs
                    // (including API19, where UiAutomation window enumeration is absent).
                    // Require substantial physical bottom and height loss, not just focus.
                    proof.frameOccluded = baseline.bottom - frame.bottom >= keyboardTravel
                            && baseline.height() - frame.height() >= keyboardTravel
                            && Math.abs(frame.left - baseline.left) <= tolerance
                            && Math.abs(frame.top - baseline.top) <= tolerance
                            && Math.abs(frame.right - baseline.right) <= tolerance;
                    // Wear OS may overlay the IME without resizing the application
                    // frame. The actual TYPE_INPUT_METHOD window is independent evidence.
                    proof.firstIme = windows;
                    proof.imeInitiallyVisible = proof.frameOccluded || windows.visible;
                    if (life.trace != null) life.trace.recordFromRunner("before-first-back-send");
                    boolean[] owned = screenState(screen);
                    if (!owned[0] && !owned[1] && owned[2] && life.screen == screen) {
                        proof.pairsBeforeFinalBack = life.backPairs;
                        sendBackPair();
                        proof.count = 1;
                    }
                } else {
                    proof.lastFrame = frame;
                    proof.lastIme = windows;
                    boolean frameDismissed = proof.frameOccluded && !frame.isEmpty()
                            && frame.bottom - proof.firstFrame.bottom >= keyboardTravel
                            && Math.abs(frame.bottom - baseline.bottom) <= tolerance
                            && Math.abs(frame.height() - baseline.height()) <= tolerance
                            && Math.abs(frame.left - baseline.left) <= tolerance
                            && Math.abs(frame.top - baseline.top) <= tolerance
                            && Math.abs(frame.right - baseline.right) <= tolerance;
                    boolean windowDismissed = proof.firstIme != null && proof.firstIme.available
                            && proof.firstIme.visible && windows.available && !windows.visible;
                    boolean allVisibleEvidenceCleared = (!proof.frameOccluded || frameDismissed)
                            && (proof.firstIme == null || !proof.firstIme.visible || windowDismissed)
                            && !windows.visible;
                    if (proof.count == 1 && proof.imeInitiallyVisible && !frame.isEmpty()
                            && (frameDismissed || windowDismissed) && allVisibleEvidenceCleared) {
                        // Same Activity is still active; an actual IME-visible -> hidden
                        // transition occurred. Otherwise never send the second Back.
                        if (life.trace != null) life.trace.recordFromRunner("before-second-back-send");
                        boolean[] owned = screenState(screen);
                        if (!owned[0] && !owned[1] && owned[2] && life.screen == screen) {
                            if (expectedAfterImeCancel != null) {
                                final String[] actual = new String[1];
                                onMain(() -> {
                                    EditText field = life.trace.input;
                                    check(life.screen == screen && screen.findViewById(field.getId()) == field
                                                    && screen.hasWindowFocus(),
                                            "actual canceled editor/owner changed after IME dismissal");
                                    actual[0] = field.getText().toString();
                                });
                                check(expectedAfterImeCancel.equals(actual[0]),
                                        "fixture Back did not preserve the original actual app editor");
                                proof.cancelAfterDismissal = actual[0];
                            }
                            proof.imeDismissed = true;
                            proof.frameDismissed = frameDismissed;
                            proof.windowDismissed = windowDismissed;
                            proof.dismissalFrame = new Rect(frame);
                            proof.dismissalIme = windows;
                            proof.pairsBeforeFinalBack = life.backPairs;
                            sendBackPair();
                            proof.count = 2;
                        }
                    }
                }
            }
            runner.waitForIdleSync();
            SystemClock.sleep(100);
        } while (SystemClock.uptimeMillis() < end);
        throw new AssertionError("actual Back failed to retire settings; " + proof.describe()
                + " lifecycle=" + life.describe());
    }

    private void diagnoseTitleReturn(final Activity screen, LifecycleProbe life, String key, int expected) throws Exception {
        if (life.destroys > 0) return;
        final Rect[] hit = new Rect[1];
        onMain(new Runnable() {
            @Override public void run() {
                if (!screen.hasWindowFocus() || screen.isFinishing()) return;
                View title = screen.findViewById(id("top"));
                if (title == null || !title.hasOnClickListeners() || !title.isShown()) return;
                Rect actual = new Rect();
                if (!title.getGlobalVisibleRect(actual) || actual.width() < 20 || actual.height() < 16) return;
                int[] pos = new int[2];
                title.getRootView().getLocationOnScreen(pos);
                actual.offset(pos[0], pos[1]);
                hit[0] = actual;
            }
        });
        if (hit[0] == null || imeWindows().visible) return;
        tap(hit[0]);
        long deadline = SystemClock.uptimeMillis() + 6000;
        do {
            if (life.retired(screen) && life.parentResumes > 0 && screenState(life.parent)[2]) {
                boolean saved = Integer.valueOf(expected).equals(life.owner.getAll().get(key))
                        && Integer.valueOf(expected).equals(life.target.getAll().get(key));
                if (saved) awaitDiskValue(key, expected);
                Bundle diagnostic = new Bundle();
                diagnostic.putString("stream", "\nROTARY_TITLE_DIAGNOSTIC actualTap=true saved=" + saved
                        + " originalPhysicalBackStillFailed=true lifecycle=" + life.describe() + "\n");
                runner.sendStatus(0, diagnostic);
                return;
            }
            runner.waitForIdleSync();
            SystemClock.sleep(100);
        } while (SystemClock.uptimeMillis() < deadline);
        throw new AssertionError("title-return diagnostic also failed; " + life.describe());
    }

    /** SharedPreferences.apply() can flush asynchronously. Verify the app-private
     * default.xml itself (only the owned synthetic tier key, not any other values). */
    private void awaitDiskValue(String key, Integer expected) throws Exception {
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
                if (expected == null ? observed == null : expected.equals(observed)) return;
            } catch (java.io.IOException | org.xmlpull.v1.XmlPullParserException e) {
                readError = e;
            }
            SystemClock.sleep(100);
        } while (SystemClock.uptimeMillis() < deadline);
        AssertionError error = new AssertionError("raw stored tier expected=" + expected + " actual=" + observed);
        if (readError != null) error.addSuppressed(readError);
        throw error;
    }

    private Rect revealAndAwait(final Activity screen, final int viewId, final boolean parentCard) {
        // Center the chosen row when it is below the initial viewport; this is a real scroll container.
        long deadline = SystemClock.uptimeMillis() + 12000;
        boolean acknowledged = false;
        while (SystemClock.uptimeMillis() < deadline) {
            final Rect[] result = new Rect[1];
            onMain(new Runnable() {
                @Override public void run() {
                    if (!screen.hasWindowFocus()) return;
                    View input = screen.findViewById(viewId);
                    if (parentCard && input != null) {
                        View card = input;
                        TextView title = (TextView) card.findViewById(id("setting_open_name"));
                        if (title == null || !card.hasOnClickListeners()) return;
                        check("界面设置".contentEquals(title.getText()), "wrong actual settings parent card");
                        input = title;
                    }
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
        throw new AssertionError("legacy " + (parentCard ? "parent card" : "field")
                + " not reachable under 1.8x: " + viewId);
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

    private void requestCleanup(final Activity screen) {
        onMain(new Runnable() {
            @Override public void run() { if (!screen.isFinishing()) screen.finish(); }
        });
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
