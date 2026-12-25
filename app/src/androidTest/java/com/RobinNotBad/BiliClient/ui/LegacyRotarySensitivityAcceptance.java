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
import android.text.Layout;
import android.util.Base64;
import android.util.Base64OutputStream;
import android.view.InputDevice;
import android.view.KeyEvent;
import android.view.MotionEvent;
import android.view.View;
import android.view.ViewGroup;
import android.widget.EditText;
import android.widget.ScrollView;
import android.widget.TextView;

import java.io.File;
import java.io.FileOutputStream;

/** Framework-only acceptance on isolated legacy API19/21/28 AVDs.
 * On API19 the compositor itself is 240x240, not a cropped or synthetic view.
 * Deliberately no AndroidX activity driver/lambdas for the Dalvik runner. */
final class LegacyRotarySensitivityAcceptance {
    private static final String PREFIX = "ui_rotatory_sensitivity";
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
        int[] expected = {50, 50, 50};
        for (int n = 0; n < TIERS.length; n++) {
            final int index = n;
            final int viewId = id("rotary_sensitivity_" + TIERS[n] + "_input");
            // Launch the real settings page through its normal anchor path (search opens this same page).
            final Activity screen = runner.startActivitySync(new Intent().setClassName(target,
                    "com.RobinNotBad.BiliClient.activity.settings.SettingUIActivity")
                    .putExtra("settings_ui_anchor", viewId)
                    .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_CLEAR_TASK));
            try {
                final Rect location = revealAndAwait(screen, viewId);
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
                close(screen);
                check(prefs.getInt(PREFIX + "_" + TIERS[index], -1) == RESULT[index], "save on leave");
                expected[index] = RESULT[index];
                for (int k = 0; k < TIERS.length; k++) {
                    String key = PREFIX + "_" + TIERS[k];
                    if (k <= index) check(prefs.getInt(key, -1) == expected[k], "independent " + key);
                    else check(!prefs.contains(key), "visit materialized an untouched tier " + key);
                }
                check(!prefs.contains(PREFIX) && prefs.getFloat("ui_rotatory_scroll", -1f) == 0.25f,
                        "upgrade rewrote original preference");
                Bundle status = new Bundle();
                status.putString("stream", "\nROTARY_LEGACY " + TIERS[index] + " dpi=288 initial=50 raw="
                        + RAW[index] + " stored=" + RESULT[index] + " touched=true frame=" + frame + "\n");
                runner.sendStatus(0, status);
            } finally {
                if (!screen.isFinishing()) close(screen);
            }
        }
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
