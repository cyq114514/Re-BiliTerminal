package com.RobinNotBad.BiliClient.ui;

import android.app.Instrumentation;
import android.content.Context;
import android.content.Intent;
import android.graphics.Bitmap;
import android.graphics.Rect;
import android.os.Build;
import android.os.Bundle;
import android.os.SystemClock;
import android.util.Base64;
import android.util.Base64OutputStream;
import android.view.InputDevice;
import android.view.MotionEvent;
import android.view.View;
import android.view.ViewGroup;
import android.widget.ImageView;
import android.widget.TextView;

import androidx.recyclerview.widget.RecyclerView;
import androidx.swiperefreshlayout.widget.SwipeRefreshLayout;

import com.RobinNotBad.BiliClient.activity.video.RecommendActivity;

import java.io.File;
import java.io.FileOutputStream;
import java.util.concurrent.atomic.AtomicInteger;

/** Offline API19 emulator only. Real recommendation Activity, view tree and input dispatch.
 * Use the production Activity, gesture callback, fetch code and parser; only the HTTP
 * transport is an in-memory fixture. Never contact the live service or use an account.
 * Capture actual window pixels, not a detached drawable's background. */
final class KitkatPullRefreshAcceptance {
    private final Instrumentation inst;
    private RecommendActivity page;
    private SwipeRefreshLayout refresh;
    // The first request is the initial load; subsequent increments are actual refresh GETs.
    private final AtomicInteger callbacks = new AtomicInteger(-1);
    private final java.util.concurrent.Semaphore gate = new java.util.concurrent.Semaphore(0);
    private java.util.concurrent.atomic.AtomicReference<okhttp3.OkHttpClient> clients;
    private okhttp3.OkHttpClient originalClient;
    private final AtomicInteger taps = new AtomicInteger();
    private final Rect box = new Rect();
    private int scale;
    private int stockDistance;
    KitkatPullRefreshAcceptance(Instrumentation inst) { this.inst = inst; }

    void run(Bundle args) throws Exception {
        final Context ctx = inst.getTargetContext();
        check(Build.VERSION.SDK_INT == 19 && ctx.getPackageName().endsWith(".test")
                && ("goldfish".equals(Build.HARDWARE) || "ranchu".equals(Build.HARDWARE)), "not a disposable API19 emulator");
        scale = Integer.parseInt(args.getString("scale"));
        inst.waitForIdleSync();
        final Thread.UncaughtExceptionHandler previous = Thread.getDefaultUncaughtExceptionHandler();
        Thread.setDefaultUncaughtExceptionHandler((thread, error) -> {
            recordCrash(error);
            if (previous != null) previous.uncaughtException(thread, error);
        });
        check(ctx.getSharedPreferences("default", 0).getLong("mid", 0L) == 0, "anonymous fixture only");
        check(ctx.getSharedPreferences("default", 0).edit()
                .putBoolean("disclaimer_shown", true).putBoolean("crash_report_enabled_v2", false)
                .putBoolean("home_app_recommend", true).putBoolean("home_app_recommend_sign", false)
                .putBoolean("ui_landscape", false)
                .putBoolean("setup", true).putBoolean("hiwear_announcement_auto_check", false).putBoolean("update_check_on_start", false)
                .putBoolean("crash_report_notice_121", true).putBoolean("crash_report_notice_v2", true)
                .putBoolean("night_reminder_enable", false).putBoolean("usage_stats_enabled_v2", false)
                .putInt("update_log_seen_code", Integer.MAX_VALUE)
                .putInt("tutorial_ver_recommend", Integer.MAX_VALUE)
                .putFloat("dpi", scale / 100f).commit(), "prefs");
        installHttpFixture();
        try {
            page = (RecommendActivity) inst.startActivitySync(new Intent(ctx, RecommendActivity.class)
                    .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_CLEAR_TASK));
            refresh = page.swipeRefreshLayout;
            long timeout = SystemClock.elapsedRealtime() + 45000;
            boolean dismissedAcore = false;
            while (!ready()) {
                if (!dismissedAcore) dismissedAcore = dismissUnrelatedEmulatorDialog();
                if (SystemClock.elapsedRealtime() >= timeout) {
                    ui(() -> status("focus=" + page.hasWindowFocus() + " height=" + refresh.getHeight()
                            + " refreshing=" + refresh.isRefreshing() + " enabled=" + refresh.isEnabled()));
                    throw new AssertionError("recommendation window did not settle");
                }
                SystemClock.sleep(100);
            }
            ui(() -> {
                check(refresh.isEnabled() && refresh.getGlobalVisibleRect(box), "default listener disabled or hidden");
                stockDistance = refresh.getProgressViewEndOffset();
                check(Math.abs(refresh.getResources().getDisplayMetrics().density - scale / 100f) < .04f, "wrong scale");
                page.setOnLoadMoreListener(null);
                page.showEmptyView("offline");
            });
            check(callbacks.get() == 0, "expected exactly one initial feed GET, got " + (callbacks.get() + 1));
            status("scale=" + scale + " viewport=" + box + " stockDistance=" + stockDistance);
            // Stay clear of KitKat immersive-mode system-bar reveal areas. All paired
            // baseline/candidate pulls travel the same 66% of the actual reachable viewport.
            // The offline error/empty case uses the regular (non-nested) touch path.
            Bitmap before = screenshot("idle");
            pull(.20f, .86f);
            awaitCount(1);
            verifyIndicator(before);
            // A second drag while still refreshing must not start a second callback.
            pull(.20f, .86f);
            check(callbacks.get() == 1, "duplicate callback while refreshing");
            before.recycle();
            settle();

            ui(() -> {
                page.hideEmptyView();
                page.recyclerView.setAdapter(new Rows());
                page.recyclerView.scrollToPosition(12);
            });
            idle();
            final int[] old = {0};
            ui(() -> {
                old[0] = page.recyclerView.computeVerticalScrollOffset();
                check(page.recyclerView.canScrollVertically(-1), "list not scrolled");
            });
            pull(.13f, .48f);
            idle();
            ui(() -> check(callbacks.get() == 1 && page.recyclerView.canScrollVertically(-1)
                    && page.recyclerView.computeVerticalScrollOffset() < old[0], "ordinary list scroll intercepted"));
            ui(() -> page.recyclerView.scrollToPosition(0));
            idle();
            point(box.centerX(), box.top + box.height() / 3);
            idle();
            check(taps.get() == 1 && callbacks.get() == 1, "list tap was intercepted");
            pull(.21f, .96f);
            awaitCount(2);
            settle();

            // Isolate the threshold ONLY: same old gesture algorithm, view, top bar,
            // density, touch stream and error state; restore AndroidX's original 64dp.
            ui(() -> {
                page.showEmptyView("offline");
                refresh.setDistanceToTriggerSync(stockDistance);
            });
            idle();
            pull(.20f, .86f);
            idle();
            int reference = callbacks.get() - 2;
            status("emptyGestureTravel=" + Math.round(box.height() * .66f)
                    + "px stockCallbacks=" + reference + " compactCallbacks=1 listCallbacks=1");
            if (scale == 180) check(reference == 0, "original threshold did not reproduce at 1.8x");
        } finally {
            gate.release();
            if (page != null) ui(() -> page.finish());
            if (clients != null) clients.set(originalClient);
            Thread.setDefaultUncaughtExceptionHandler(previous);
        }
    }

    @SuppressWarnings("unchecked")
    private void installHttpFixture() throws Exception {
        java.lang.reflect.Field field = com.RobinNotBad.BiliClient.util.NetWorkUtil.class.getDeclaredField("INSTANCE");
        field.setAccessible(true);
        clients = (java.util.concurrent.atomic.AtomicReference<okhttp3.OkHttpClient>) field.get(null);
        okhttp3.OkHttpClient fixture = new okhttp3.OkHttpClient.Builder().addInterceptor(chain -> {
            boolean feed = "/x/v2/feed/index".equals(chain.request().url().encodedPath());
            if (feed && callbacks.incrementAndGet() > 0) {
                try {
                    if (!gate.tryAcquire(15, java.util.concurrent.TimeUnit.SECONDS))
                        throw new java.io.IOException("offline fixture response not released");
                } catch (InterruptedException e) {
                    Thread.currentThread().interrupt();
                    throw new java.io.InterruptedIOException();
                }
            }
            return new okhttp3.Response.Builder().request(chain.request()).protocol(okhttp3.Protocol.HTTP_1_1)
                    .code(200).message("OK")
                    .body(okhttp3.ResponseBody.create(okhttp3.MediaType.parse("application/json"),
                            feed ? "{\"code\":0,\"data\":{\"items\":[]}}" : "{\"code\":0,\"data\":{}}"))
                    .build();
        }).build();
        originalClient = clients.getAndSet(fixture);
    }

    private final class Rows extends RecyclerView.Adapter<RecyclerView.ViewHolder> {
        @Override public RecyclerView.ViewHolder onCreateViewHolder(ViewGroup parent, int type) {
            TextView row = new TextView(parent.getContext());
            row.setLayoutParams(new RecyclerView.LayoutParams(-1, 44));
            row.setOnClickListener(v -> taps.incrementAndGet());
            return new RecyclerView.ViewHolder(row) {};
        }
        @Override public void onBindViewHolder(RecyclerView.ViewHolder holder, int pos) {
            ((TextView) holder.itemView).setText("row " + pos);
        }
        @Override public int getItemCount() { return 40; }
    }

    // The target app has its own crash handler, so AndroidRuntime may contain no stack.
    // On the disposable emulator only log exception types, class/method and source line.
    static void recordCrash(Throwable error) {
        for (int depth = 0; error != null && depth < 4; depth++, error = error.getCause()) {
            String detail = error.getMessage();
            android.util.Log.e("KitkatPullTrace", error.getClass().getName() +
                    (error instanceof LinkageError && detail != null &&
                     detail.matches("[a-zA-Z0-9._/;:$-]+") ? ": " + detail : ""));
            StackTraceElement[] stack = error.getStackTrace();
            for (int i = 0; i < Math.min(16, stack.length); i++) {
                android.util.Log.e("KitkatPullTrace", stack[i].getClassName() + "."
                        + stack[i].getMethodName() + ":" + stack[i].getLineNumber());
            }
        }
    }

    // AOSP API19 can surface a Contacts Provider crash dialog on a new, empty emulator
    // when density/size changes. It steals focus from every app (including this test).
    // Never dismiss target-app errors or an unidentified window, and do not loop on crashes.
    private boolean dismissUnrelatedEmulatorDialog() {
        android.view.accessibility.AccessibilityNodeInfo root = inst.getUiAutomation().getRootInActiveWindow();
        if (root == null) return false;
        try {
            if (!"android".contentEquals(root.getPackageName() == null ? "" : root.getPackageName())) return false;
            java.util.List<android.view.accessibility.AccessibilityNodeInfo> nodes =
                    root.findAccessibilityNodeInfosByText("android.process.acore");
            boolean systemProcess = !nodes.isEmpty();
            for (android.view.accessibility.AccessibilityNodeInfo n : nodes) n.recycle();
            if (!systemProcess) return false;
            nodes = root.findAccessibilityNodeInfosByText("OK");
            boolean clicked = false;
            for (android.view.accessibility.AccessibilityNodeInfo n : nodes) {
                if (!clicked && n.isClickable() && n.getText() != null && "OK".equals(n.getText().toString()))
                    clicked = n.performAction(android.view.accessibility.AccessibilityNodeInfo.ACTION_CLICK);
                n.recycle();
            }
            if (clicked) status("dismissed unrelated AOSP android.process.acore startup dialog");
            return clicked;
        } finally { root.recycle(); }
    }

    private boolean ready() {
        boolean[] ok = {false};
        ui(() -> ok[0] = page.hasWindowFocus() && refresh.getHeight() > 0 && !refresh.isRefreshing());
        return ok[0];
    }
    private void ui(Runnable action) {
        final Throwable[] error = {null};
        inst.runOnMainSync(() -> { try { action.run(); } catch (Throwable t) { error[0] = t; } });
        if (error[0] != null) throw new AssertionError(error[0]);
    }
    private void idle() { inst.waitForIdleSync(); SystemClock.sleep(450); inst.waitForIdleSync(); }
    private void settle() {
        gate.release();
        long limit = SystemClock.elapsedRealtime() + 5000;
        while (!ready() && SystemClock.elapsedRealtime() < limit) SystemClock.sleep(20);
        check(ready(), "screen did not stop refreshing after mock HTTP response");
        idle();
    }
    private void awaitCount(int value) {
        long deadline = SystemClock.elapsedRealtime() + 4000;
        while (callbacks.get() < value && SystemClock.elapsedRealtime() < deadline) SystemClock.sleep(20);
        check(callbacks.get() == value, "expected " + value + " refresh callbacks, got " + callbacks);
    }
    private void point(int x, int y) {
        long down = SystemClock.uptimeMillis();
        input(down, MotionEvent.ACTION_DOWN, x, y);
        input(down, MotionEvent.ACTION_UP, x, y);
    }
    private void pull(float begin, float end) {
        int x = box.centerX();
        long down = SystemClock.uptimeMillis();
        input(down, MotionEvent.ACTION_DOWN, x, box.top + Math.round(box.height() * begin));
        for (int step = 1; step <= 16; step++) {
            SystemClock.sleep(16);
            input(down, MotionEvent.ACTION_MOVE, x, box.top + Math.round(box.height() * (begin + (end - begin)*step/16f)));
        }
        input(down, MotionEvent.ACTION_UP, x, box.top + Math.round(box.height()*end));
    }
    private void input(long down, int action, int x, int y) {
        MotionEvent e = MotionEvent.obtain(down, SystemClock.uptimeMillis(), action, x, y, 0);
        e.setSource(InputDevice.SOURCE_TOUCHSCREEN);
        try { inst.sendPointerSync(e); }
        catch (SecurityException error) {
            android.view.accessibility.AccessibilityNodeInfo active = inst.getUiAutomation().getRootInActiveWindow();
            try {
                String pkg = active == null ? "(none)" : String.valueOf(active.getPackageName());
                ui(() -> status("rejected input at " + x + "," + y + " action=" + action
                        + " targetFocus=" + page.hasWindowFocus() + " activePackage=" + pkg));
            } finally { if (active != null) active.recycle(); }
            throw error; // Never obtain INJECT_EVENTS permission or inject into another app.
        } finally { e.recycle(); }
    }
    private void verifyIndicator(Bitmap before) throws Exception {
        final Rect circle = new Rect();
        ui(() -> {
            for (int i = 0; i < refresh.getChildCount(); i++) {
                View child = refresh.getChildAt(i);
                if (child instanceof ImageView && child.isShown()) child.getGlobalVisibleRect(circle);
            }
        });
        check(circle.width() > 15 && circle.height() > 15 && box.contains(circle), "missing/clipped indicator " + circle);
        // On AndroidX the arc can legitimately start with zero trim. Require repeated
        // actual composed frames, not just a drawable, a visible View or one bright pixel.
        int visibleFrames = 0;
        for (int frame = 0; frame < 7 && visibleFrames < 2; frame++) {
            if (frame > 0) SystemClock.sleep(120);
            Bitmap after = screenshot("refreshing");
            int newlyDark = 0, ring = 0;
            double maxContrast = 1;
            final int disc = 0xff262626;
            for (int y = circle.top; y < circle.bottom; y++) for (int x = circle.left; x < circle.right; x++) {
                int rgb = after.getPixel(x, y);
                if (rgb == disc && before.getPixel(x, y) != rgb) newlyDark++;
                // Ignore corners, shadows, and the outer disc edge; inside the disc, only the
                // app's contrasting arc can change a background pixel into a bright one.
                double radius = Math.hypot(x - circle.exactCenterX(), y - circle.exactCenterY());
                if (radius > circle.width() * .39f || rgb == before.getPixel(x, y)) continue;
                double contrast = androidx.core.graphics.ColorUtils.calculateContrast(rgb, disc);
                maxContrast = Math.max(contrast, maxContrast);
                if (contrast >= 2.5) ring++;
            }
            after.recycle();
            status("indicatorBounds=" + circle + " frame=" + frame + " changedDiscPixels=" + newlyDark
                    + " contrastingArcPixels=" + ring + " maxContrast=" + maxContrast);
            if (newlyDark >= circle.width() && ring >= 4) visibleFrames++;
        }
        check(visibleFrames >= 2, "no sustained visible arc in actual window pixels");
    }
    private Bitmap screenshot(String name) throws Exception {
        Bitmap b = inst.getUiAutomation().takeScreenshot();
        check(b != null && b.getWidth() == 240 && b.getHeight() == 240, "screenshot not 240x240");
        File f = new File(page.getFilesDir(), "pull-" + scale + "-" + name + ".png.b64");
        try (Base64OutputStream out = new Base64OutputStream(new FileOutputStream(f), Base64.NO_WRAP)) {
            check(b.compress(Bitmap.CompressFormat.PNG, 100, out), "screenshot compression failed");
        }
        return b;
    }
    private void status(String text) {
        Bundle result = new Bundle(); result.putString("stream", text + "\n"); inst.sendStatus(0, result);
    }
    private static void check(boolean ok, String message) { if (!ok) throw new AssertionError(message); }
}
