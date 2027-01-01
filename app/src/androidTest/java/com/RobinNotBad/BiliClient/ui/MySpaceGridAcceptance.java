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
import android.view.View;
import android.view.ViewGroup;
import android.widget.TextView;

import java.io.FileOutputStream;

/** Offline fresh CI emulator only. The target is the real MySpaceActivity, not a fixture view. */
public final class MySpaceGridAcceptance extends Instrumentation {
    private int scale;
    private final StringBuilder trace = new StringBuilder();
    private int previous = -1;
    private long launch;

    private void observe(Activity a, TextView user, View snack) {
        boolean retry = user != null && "加载失败，点此重试".contentEquals(user.getText());
        boolean click = user != null && user.isClickable();
        boolean focus = a.hasWindowFocus();
        boolean banner = snack != null && snack.isShown();
        int bits = (retry ? 1 : 0) | (click ? 2 : 0) | (focus ? 4 : 0) | (banner ? 8 : 0);
        if (bits != previous) {
            trace.append("GRID ms=").append(SystemClock.uptimeMillis() - launch)
                    .append(" focus=").append(focus).append(" retry=").append(retry)
                    .append(" clickable=").append(click).append(" banner=").append(banner).append('\n');
            previous = bits;
        }
    }
    @Override public void onCreate(Bundle args) {
        scale = Integer.parseInt(args.getString("scale"));
        androidx.multidex.MultiDex.installInstrumentation(getContext(), getTargetContext());
        start();
    }

    @Override public void onStart() {
        Bundle result = new Bundle();
        try {
            verify();
            result.putString("stream", trace.toString() + "PASS myspace API19 scale=" + scale);
            finish(Activity.RESULT_OK, result);
        } catch (Throwable e) {
            result.putString("stream", trace.toString() + "FAIL " + android.util.Log.getStackTraceString(e));
            finish(Activity.RESULT_CANCELED, result);
        }
    }

    private void verify() throws Exception {
        waitForIdleSync();
        Context target = getTargetContext();
        require(Build.VERSION.SDK_INT == 19 && ("goldfish".equals(Build.HARDWARE) || "ranchu".equals(Build.HARDWARE))
                && "com.RobinNotBad.BiliClient.re.test".equals(target.getPackageName()), "unexpected target");
        SharedPreferences prefs = target.getSharedPreferences("default", 0);
        require(prefs.getLong("mid", 0L) == 0L, "requires an empty test account");
        require(prefs.edit().putBoolean("setup", true).putBoolean("disclaimer_shown", true)
                .putBoolean("crash_report_enabled_v2", false).putBoolean("crash_report_notice_v2", true)
                .putBoolean("usage_stats_enabled_v2", false).putBoolean("hiwear_announcement_auto_check", false).putBoolean("update_check_on_start", false)
                .putBoolean("async_inflate_enable", false).putBoolean("ui_disable_animation", true)
                .putInt("update_log_seen_code", Integer.MAX_VALUE).putFloat("dpi", scale / 100f)
                .putBoolean("myspace_round_buttons", true).putInt("myspace_grid_columns", 2)
                .putBoolean("myspace_show_labels", true).commit(), "cannot set test preferences");
        // Passive lifecycle registry, only for failure-time ownership diagnosis.
        try (FailureWindowWitness.Registry registry = new FailureWindowWitness.Registry(this)) {
        launch = SystemClock.uptimeMillis();
        MySpaceFocusContrast.mark("START",scale,launch,launch);
        final Activity a = startActivitySync(new Intent().setClassName(target,
                "com.RobinNotBad.BiliClient.activity.user.MySpaceActivity").addFlags(Intent.FLAG_ACTIVITY_NEW_TASK));
        waitForIdleSync();
        final Throwable[] problem = new Throwable[1];
        long deadline = SystemClock.uptimeMillis() + 10000;
        while (a.findViewById(id("follow")) == null && SystemClock.uptimeMillis() < deadline) SystemClock.sleep(50);
        runOnMainSync(new Runnable() {
            @Override public void run() {
                try {
                    require(a.getResources().getDisplayMetrics().densityDpi == 160 * scale / 100, "scale not applied");
                    ViewGroup first = (ViewGroup) a.findViewById(id("follow")).getParent();
                    require(first.getChildCount() == 2 && first.getChildAt(1).getId() == id("watchlater"), "not a two-column row");
                    String[] entries = {"follow","watchlater","favorite","bangumi","history","creative","vip",
                            "login_record","coin_log","exp_log","edit_sign","blacklist","logout"};
                    for (String name : entries) {
                        View card = a.findViewById(id(name));
                        require(card != null && card.isClickable() && card.getWidth() > 0, "missing action: " + name);
                        TextView label = (TextView) card.findViewById(id("btn_label"));
                        Layout text = label.getLayout();
                        require(text != null && text.getLineEnd(text.getLineCount()-1) == label.length() &&
                                text.getLineBottom(text.getLineCount()-1) <= label.getHeight(), "truncated label: " + name);
                        for (int i=0; i<text.getLineCount(); i++)
                            require(text.getEllipsisCount(i) == 0 && text.getLineWidth(i) <= label.getWidth()+1,
                                    "cropped label: " + name);
                        ViewGroup box = (ViewGroup) label.getParent();
                        View icon = box.getChildAt(0);
                        require(icon.getWidth() > 0 && icon.getWidth() == icon.getHeight()
                                && icon.getLeft() >= 0 && icon.getRight() <= box.getWidth(), "clipped icon: " + name);
                        require(box.getWidth() <= card.getWidth(), "card too narrow: " + name);
                    }
                    // First complete row in viewport; screenshot should show actual grid rather than header.
                    View follow = a.findViewById(id("follow"));
                    follow.requestRectangleOnScreen(new Rect(0,0,follow.getWidth(),follow.getHeight()), true);
                } catch (Throwable t) { problem[0] = t; }
            }
        });
        if (problem[0] != null) throw new AssertionError(problem[0]);
        waitForIdleSync();
        // Anonymous offline user info fails normally. Don't archive its transient snackbar
        // across the actual labels, or the screenshot proves less than the layout checks.
        long settleUntil = SystemClock.uptimeMillis() + 15000, cleanSince = -1;
        final View[] failedTarget = new View[1];
        while (SystemClock.uptimeMillis() < settleUntil) {
            final boolean[] clean = new boolean[1];
            runOnMainSync(new Runnable() {
                @Override public void run() {
                    TextView user = a.findViewById(id("userName"));
                    View snack = a.findViewById(com.google.android.material.R.id.snackbar_text);
                    failedTarget[0] = user;
                    observe(a, user, snack);
                    clean[0] = a.hasWindowFocus() && user != null && user.isClickable()
                            && "加载失败，点此重试".contentEquals(user.getText())
                            && (snack == null || !snack.isShown());
                }
            });
            long now = SystemClock.uptimeMillis();
            if (!clean[0]) cleanSince = -1;
            else if (cleanSince < 0) cleanSince = now;
            else if (now - cleanSince >= 800) break;
            SystemClock.sleep(100);
        }
        if (!(cleanSince >= 0 && SystemClock.uptimeMillis() - cleanSince >= 800)) {
            long age=SystemClock.uptimeMillis()-launch;
            MySpaceFocusContrast.mark("FAIL",scale,launch,launch+age);
            String witness=FailureWindowWitness.capture(this,a,failedTarget[0],
                    ()->registry.resumed(a),age,"myspace-grid-"+scale+"-failure.png.b64",
                    ()->getUiAutomation().takeScreenshot());
            // After the original failure only. Keep the original owned-frame
            // witness adjacent to its AssertionError, regardless of contrast.
            if(previous==3&&witness.endsWith(" capture=NOT_OWNED")){
                try{trace.append(MySpaceFocusContrast.capture(this,a,failedTarget[0],registry,scale,launch,launch+age)).append('\n');}
                catch(Throwable unavailable){}
            }
            trace.append("MYSPACE_FOCUS_WITNESS").append(witness).append('\n');
            throw new AssertionError("offline retry/banner/focus did not settle after "+age+" ms; lastRetry="
                    +((previous&1)!=0)+" lastClickable="+((previous&2)!=0)+" lastFocus="+((previous&4)!=0)
                    +" lastBanner="+((previous&8)!=0));
        }
        runOnMainSync(new Runnable() {
            @Override public void run() {
                ViewGroup scroll = a.findViewById(id("scrollView"));
                View first = a.findViewById(id("follow"));
                Rect bounds = new Rect(0, 0, first.getWidth(), first.getHeight());
                scroll.offsetDescendantRectToMyCoords(first, bounds);
                scroll.scrollTo(0, Math.max(0, bounds.top - scroll.getPaddingTop()));
            }
        });
        waitForIdleSync();
        SystemClock.sleep(250);
        Bitmap screen = getUiAutomation().takeScreenshot();
        require(screen != null && screen.getWidth() == 240 && screen.getHeight() == 240, "not a 240x240 framebuffer");
        try (FileOutputStream f = target.openFileOutput("myspace-grid-" + scale + ".png.b64", 0);
             Base64OutputStream out = new Base64OutputStream(f, Base64.NO_WRAP)) {
            require(screen.compress(Bitmap.CompressFormat.PNG, 100, out), "could not encode screenshot");
        } finally { screen.recycle(); }
        }
    }
    private int id(String name) {
        Context c = getTargetContext();
        return c.getResources().getIdentifier(name, "id", c.getPackageName());
    }
    private static void require(boolean ok, String message) { if (!ok) throw new AssertionError(message); }
}
