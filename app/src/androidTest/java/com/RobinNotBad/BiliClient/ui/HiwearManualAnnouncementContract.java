package com.RobinNotBad.BiliClient.ui;

import android.app.Activity;
import android.app.Instrumentation;
import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;
import android.graphics.Bitmap;
import android.graphics.Rect;
import android.os.Bundle;
import android.os.SystemClock;
import android.util.Base64;
import android.view.InputDevice;
import android.view.KeyEvent;
import android.view.MotionEvent;
import android.view.View;
import android.widget.ScrollView;
import android.widget.TextView;

import com.RobinNotBad.BiliClient.BiliTerminal;
import com.RobinNotBad.BiliClient.R;
import com.RobinNotBad.BiliClient.activity.announcement.HiwearAnnouncementActivity;
import com.RobinNotBad.BiliClient.activity.settings.AboutActivity;
import com.RobinNotBad.BiliClient.api.HiwearAnnouncementApi;
import com.RobinNotBad.BiliClient.util.NetWorkUtil;
import com.RobinNotBad.BiliClient.util.ScreenProfile;

import org.json.JSONObject;
import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileOutputStream;
import java.io.IOException;
import java.lang.reflect.Field;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;
import okhttp3.CookieJar;
import okhttp3.MediaType;
import okhttp3.OkHttpClient;
import okhttp3.Protocol;
import okhttp3.Response;
import okhttp3.ResponseBody;
import okio.Buffer;

/** Actual UI contract, usable by both AndroidJUnitRunner and legacy framework instrumentation. */
final class HiwearManualAnnouncementContract {
    private static final MediaType JSON = MediaType.parse("application/json");
    private static final String HEAD = "公告 · FIXTURE_READ_ONLY";
    private static final String END = "最后更新：FIXTURE_END";
    private static final String BODY;
    static {
        StringBuilder text = new StringBuilder("【公告】FIXTURE_READ_ONLY\n【公告状态】有效\n");
        for (int i = 0; i < 48; i++) text.append("第").append(i).append("行公开测试内容。\n");
        text.append("公告编号：FIXTURE-1\n最后更新：FIXTURE_END");
        BODY = text.toString();
    }

    private final Instrumentation runner;
    private final Context context;
    private final AtomicInteger reads = new AtomicInteger();
    private final AtomicInteger responseCode = new AtomicInteger(200);
    private final AtomicBoolean hold = new AtomicBoolean(false);
    private final CountDownLatch inFlight = new CountDownLatch(1);
    private final CountDownLatch release = new CountDownLatch(1);
    private Activity about;
    private Activity page;
    private Instrumentation.ActivityMonitor monitor;

    HiwearManualAnnouncementContract(Instrumentation runner) {
        this.runner = runner;
        this.context = runner.getTargetContext();
    }

    static void run(Instrumentation runner, float scale, String shape) throws Exception {
        new HiwearManualAnnouncementContract(runner).exercise(scale, shape);
    }

    private void exercise(float scale, String shape) throws Exception {
        SharedPreferences prefs = context.getSharedPreferences("default", 0);
        require(prefs.getLong("mid", 0L) == 0L, "guest fixture only");
        final boolean hadScale = prefs.contains("dpi"), hadRound = prefs.contains("player_ui_round"),
                hadShape = prefs.contains("round_ui_mode"), hadRotary = prefs.contains("ui_rotatory_enable");
        final float beforeScale = prefs.getFloat("dpi", 1f);
        final float physicalDensity = runner.getContext().getResources().getDisplayMetrics().density;
        final boolean beforeEnabled = prefs.getBoolean("player_ui_round", false);
        final String beforeShape = prefs.getString("round_ui_mode", "auto");
        final boolean beforeRotary = prefs.getBoolean("ui_rotatory_enable", true);
        Field field = HiwearAnnouncementApi.class.getDeclaredField("client");
        field.setAccessible(true);
        Object oldClient = field.get(null);
        Field netField = NetWorkUtil.class.getDeclaredField("INSTANCE");
        netField.setAccessible(true);
        @SuppressWarnings("unchecked")
        AtomicReference<OkHttpClient> net = (AtomicReference<OkHttpClient>) netField.get(null);
        OkHttpClient oldNet = net.get();
        Field busy = HiwearAnnouncementApi.class.getDeclaredField("IN_FLIGHT");
        busy.setAccessible(true);
        AtomicBoolean busyFlag = (AtomicBoolean) busy.get(null);
        OkHttpClient synthetic = new OkHttpClient.Builder().cookieJar(CookieJar.NO_COOKIES)
                .followRedirects(false).followSslRedirects(false).addInterceptor(chain -> {
            require(HiwearAnnouncementApi.ENDPOINT.equals(chain.request().url().toString()), "unexpected endpoint");
            require(chain.request().header("Cookie") == null
                    && chain.request().header("Authorization") == null, "unexpected account header");
            Buffer bytes = new Buffer();
            chain.request().body().writeTo(bytes);
            String payload = bytes.readUtf8();
            try {
                JSONObject req = new JSONObject(payload);
                JSONObject arguments = req.getJSONObject("params");
                require("getThread".equals(req.getString("method")) && arguments.length() == 3,
                        "only anonymous thread read");
            } catch (Exception bad) { throw new IOException(bad); }
            reads.incrementAndGet();
            if (hold.get()) {
                inFlight.countDown();
                try {
                    if (!release.await(8, TimeUnit.SECONDS)) throw new IOException("fixture hold timeout");
                } catch (InterruptedException e) {
                    Thread.currentThread().interrupt();
                    throw new IOException(e);
                }
            }
            int code = responseCode.get();
            String json = "{\"result\":true,\"totalPostNum\":1,\"posts\":[{\"id\":1,\"authorName\":\"Qcumber100\","
                    + "\"timestamp\":1,\"position\":1,\"content\":" + JSONObject.quote(BODY) + "}]}";
            return new Response.Builder().request(chain.request()).protocol(Protocol.HTTP_1_1)
                    .code(code).message("synthetic").body(ResponseBody.create(JSON, json)).build();
        }).build();
        try {
            field.set(null, synthetic);
            // About's existing developer-avatar requests are unrelated: deny them locally for this test.
            net.set(new OkHttpClient.Builder().addInterceptor(chain -> new Response.Builder()
                    .request(chain.request()).protocol(Protocol.HTTP_1_1).code(503).message("offline fixture")
                    .body(ResponseBody.create(JSON, "{}")).build()).build());
            require(prefs.edit().putFloat("dpi", scale).putBoolean("player_ui_round", true)
                    .putString("round_ui_mode", shape).putBoolean("ui_rotatory_enable", true).commit(),
                    "display settings");
            BiliTerminal.DPI_FORCE_CHANGE = true;
            monitor = runner.addMonitor(HiwearAnnouncementActivity.class.getName(), null, false);
            about = runner.startActivitySync(new Intent(context, AboutActivity.class)
                    .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK));
            int entryId = context.getResources().getIdentifier("hiwear_announcement_entry", "id", context.getPackageName());
            require(entryId != 0, "negative control: old About has no manual announcement entry");
            View entry = awaitView(about, entryId);
            require(reads.get() == 0, "About must not make an announcement request");
            tap(about, entry);
            page = runner.waitForMonitorWithTimeout(monitor, 10000L);
            require(page != null, "manual entry must open announcement page");
            runner.waitForIdleSync();
            require(!page.isFinishing(), "manual page must remain visible");
            onMain(() -> {
                require(ScreenProfile.isRoundUi(page) == "round".equals(shape), "actual selected layout");
                float observed = page.getResources().getDisplayMetrics().density;
                require(Math.abs(observed - physicalDensity * scale) <= physicalDensity * scale * .025f,
                        "actual scaled display context: " + observed + " physical " + physicalDensity);
            });
            require(reads.get() == 0, "opening page must not fetch");
            View button = awaitView(page, R.id.hiwear_announcement_load);
            shot("hiwear-" + shape + "-" + Math.round(scale * 100) + "-before");
            tap(page, button);
            waitForText(page, HEAD, END);
            require(reads.get() == 1, "one explicit request for a one-page response");
            onMain(() -> {
                TextView text = page.findViewById(R.id.hiwear_announcement_body);
                require(text.getUrls().length == 0, "no executable links");
                require(text.getText().toString().contains("论坛作者：Qcumber100"), "actual author visible");
            });
            shot("hiwear-" + shape + "-" + Math.round(scale * 100) + "-loaded");
            ScrollView scroll = page.findViewById(R.id.hiwear_announcement_scroll);
            int initial = scroll.getScrollY();
            // Exercise the real generic-motion dispatcher using a synthetic crown event.
            onMain(() -> sendRotary(page));
            SystemClock.sleep(200);
            require(scroll.getScrollY() > initial, "actual crown scroll must advance");
            int first = scroll.getScrollY();
            touchScroll(scroll);
            require(scroll.getScrollY() > first, "actual touch scroll must advance");
            onMain(() -> scroll.fullScroll(View.FOCUS_DOWN));
            runner.waitForIdleSync();
            SystemClock.sleep(300);
            onMain(() -> {
                TextView text = page.findViewById(R.id.hiwear_announcement_body);
                int line = text.getLayout().getLineCount() - 1;
                Rect bounds = new Rect();
                text.getLayout().getLineBounds(line, bounds);
                int[] textPos = new int[2];
                text.getLocationOnScreen(textPos);
                Rect visible = new Rect();
                require(text.getGlobalVisibleRect(visible), "text visible at bottom");
                int top = textPos[1] + text.getTotalPaddingTop() + bounds.top;
                int bottom = textPos[1] + text.getTotalPaddingTop() + bounds.bottom;
                require(top >= visible.top - 1 && bottom <= visible.bottom + 1, "full final text line reachable");
                for (int i = 0; i < text.getLayout().getLineCount(); i++) {
                    require(text.getLayout().getEllipsisCount(i) == 0, "announcement line not ellipsized");
                    require(text.getLayout().getLineLeft(i) >= -1
                            && text.getLayout().getLineRight(i) <= text.getLayout().getWidth() + 1,
                            "announcement line not horizontally clipped");
                }
            });
            shot("hiwear-" + shape + "-" + Math.round(scale * 100) + "-bottom");

            responseCode.set(403);
            onMain(() -> scroll.scrollTo(0, 0));
            tap(page, button);
            waitForText(page, "公告加载失败");
            require(reads.get() == 2, "HTTP denial must not automatically retry");

            responseCode.set(200);
            hold.set(true);
            tap(page, button);
            require(inFlight.await(5, TimeUnit.SECONDS), "held request reached transport");
            runner.sendKeyDownUpSync(KeyEvent.KEYCODE_BACK);
            runner.waitForIdleSync();
            release.countDown();
            long deadline = SystemClock.uptimeMillis() + 10000;
            while (busyFlag.get() && SystemClock.uptimeMillis() < deadline) SystemClock.sleep(40);
            require(!busyFlag.get(), "retired request must release global load slot");
            require(page.isFinishing() || page.isDestroyed(), "back must retire page");
            require(reads.get() == 3, "dismissal must not start more requests");
            // Reopening is a separate explicit user action; old callback must not carry across pages.
            runner.removeMonitor(monitor);
            monitor = runner.addMonitor(HiwearAnnouncementActivity.class.getName(), null, false);
            hold.set(false);
            tap(about, entry);
            Activity reopened = runner.waitForMonitorWithTimeout(monitor, 10000L);
            require(reopened != null && reopened != page, "new manual page");
            page = reopened;
            SystemClock.sleep(250);
            waitForText(page, "仅在点击加载时联网");
            require(reads.get() == 3, "no lifecycle-driven refetch on reentry");
            tap(page, awaitView(page, R.id.hiwear_announcement_load));
            waitForText(page, HEAD, END);
            require(reads.get() == 4, "new explicit load succeeded after cancellation");
            runner.sendKeyDownUpSync(KeyEvent.KEYCODE_BACK);
            runner.waitForIdleSync();
            require(page.isFinishing() || page.isDestroyed(), "second return");
            Bundle receipt = new Bundle();
            receipt.putString("stream", "HIWEAR_MANUAL " + shape + "-" + Math.round(scale * 100)
                    + " reads=" + reads.get() + " explicit=true denial=true retired=true touch=true crown=true");
            if (runner instanceof KitkatWatchUiDeviceTest) runner.sendStatus(0, receipt);
        } finally {
            release.countDown();
            if (monitor != null) runner.removeMonitor(monitor);
            onMain(() -> {
                if (page != null && !page.isDestroyed()) page.finish();
                if (about != null && !about.isDestroyed()) about.finish();
            });
            runner.waitForIdleSync();
            field.set(null, oldClient);
            net.set(oldNet);
            SharedPreferences.Editor restore = prefs.edit();
            if (hadScale) restore.putFloat("dpi", beforeScale); else restore.remove("dpi");
            if (hadRound) restore.putBoolean("player_ui_round", beforeEnabled); else restore.remove("player_ui_round");
            if (hadShape) restore.putString("round_ui_mode", beforeShape); else restore.remove("round_ui_mode");
            if (hadRotary) restore.putBoolean("ui_rotatory_enable", beforeRotary); else restore.remove("ui_rotatory_enable");
            require(restore.commit(), "preferences restored");
            BiliTerminal.DPI_FORCE_CHANGE = true;
        }
    }

    private static void sendRotary(Activity activity) {
        MotionEvent.PointerProperties pointer = new MotionEvent.PointerProperties();
        pointer.id = 0;
        MotionEvent.PointerCoords coords = new MotionEvent.PointerCoords();
        coords.setAxisValue(MotionEvent.AXIS_SCROLL, -2f);
        long now = SystemClock.uptimeMillis();
        MotionEvent event = MotionEvent.obtain(now, now, MotionEvent.ACTION_SCROLL, 1,
                new MotionEvent.PointerProperties[]{pointer}, new MotionEvent.PointerCoords[]{coords},
                0, 0, 1f, 1f, 0, 0, InputDevice.SOURCE_ROTARY_ENCODER, 0);
        try { require(activity.dispatchGenericMotionEvent(event), "crown event consumed"); }
        finally { event.recycle(); }
    }

    private void touchScroll(ScrollView scroll) {
        Rect rect = new Rect();
        onMain(() -> require(scroll.getGlobalVisibleRect(rect), "scroll region visible"));
        float x = rect.centerX();
        float y = rect.top + rect.height() * .70f;
        float travel = rect.height() * .42f;
        long start = SystemClock.uptimeMillis();
        event(start, MotionEvent.ACTION_DOWN, x, y);
        for (int i = 1; i <= 5; i++) {
            SystemClock.sleep(20);
            event(start, MotionEvent.ACTION_MOVE, x, y - travel * i / 5f);
        }
        event(start, MotionEvent.ACTION_UP, x, y - travel);
        SystemClock.sleep(400);
    }

    private void tap(Activity activity, View view) {
        Rect rect = new Rect();
        onMain(() -> {
            require(view != null && view.isShown(), "target shown");
            view.requestRectangleOnScreen(new Rect(0, 0, view.getWidth(), view.getHeight()), true);
        });
        runner.waitForIdleSync();
        long focusDeadline = SystemClock.uptimeMillis() + 5000;
        while (!activity.hasWindowFocus() && SystemClock.uptimeMillis() < focusDeadline) SystemClock.sleep(100);
        SystemClock.sleep(250);
        onMain(() -> {
            require(activity.hasWindowFocus(), "actual target activity focused");
            require(view.getGlobalVisibleRect(rect) && rect.width() > 10 && rect.height() > 5, "visible target");
            if (ScreenProfile.isRoundUi(activity)
                    && Math.abs(activity.getResources().getDisplayMetrics().widthPixels
                    - activity.getResources().getDisplayMetrics().heightPixels) <
                    .20f * activity.getResources().getDisplayMetrics().widthPixels) {
                float width = activity.getResources().getDisplayMetrics().widthPixels;
                float height = activity.getResources().getDisplayMetrics().heightPixels;
                double distance = Math.hypot(rect.centerX() - width / 2, rect.centerY() - height / 2);
                require(distance < Math.min(width, height) / 2, "touch target within physical round display");
            }
        });
        long time = SystemClock.uptimeMillis();
        event(time, MotionEvent.ACTION_DOWN, rect.centerX(), rect.centerY());
        event(time, MotionEvent.ACTION_UP, rect.centerX(), rect.centerY());
    }

    private void event(long down, int action, float x, float y) {
        MotionEvent e = MotionEvent.obtain(down, SystemClock.uptimeMillis(), action, x, y, 0);
        e.setSource(InputDevice.SOURCE_TOUCHSCREEN);
        try { runner.sendPointerSync(e); } finally { e.recycle(); }
    }

    private View awaitView(Activity activity, int id) {
        long deadline = SystemClock.uptimeMillis() + 12000;
        while (SystemClock.uptimeMillis() < deadline) {
            View[] found = new View[1];
            onMain(() -> found[0] = activity.findViewById(id));
            if (found[0] != null && found[0].getWidth() > 0) return found[0];
            SystemClock.sleep(100);
        }
        throw new AssertionError("view did not lay out: " + id);
    }

    private void waitForText(Activity activity, String... expected) {
        long deadline = SystemClock.uptimeMillis() + 12000;
        while (SystemClock.uptimeMillis() < deadline) {
            final boolean[] done = {true};
            onMain(() -> {
                TextView content = activity.findViewById(R.id.hiwear_announcement_body);
                String text = content == null ? "" : content.getText().toString();
                for (String part : expected) if (!text.contains(part)) done[0] = false;
            });
            if (done[0]) return;
            SystemClock.sleep(80);
        }
        throw new AssertionError("expected announcement state not reached");
    }

    private void shot(String name) throws Exception {
        runner.waitForIdleSync();
        Bitmap bitmap = runner.getUiAutomation().takeScreenshot();
        require(bitmap != null && bitmap.getWidth() > 0 && bitmap.getHeight() > 0, "actual screenshot");
        try {
            ByteArrayOutputStream png = new ByteArrayOutputStream();
            require(bitmap.compress(Bitmap.CompressFormat.PNG, 100, png), "encode screenshot");
            byte[] bytes = png.toByteArray();
            File privateDir = new File(context.getFilesDir(), "hiwear-manual");
            require(privateDir.isDirectory() || privateDir.mkdirs(), "private screenshot dir");
            try (FileOutputStream out = new FileOutputStream(new File(privateDir, name + ".png.b64"))) {
                out.write(Base64.encode(bytes, Base64.NO_WRAP));
            }
            // The legacy lane collects private bytes even on guests with no mounted external storage.
            if (!(runner instanceof KitkatWatchUiDeviceTest)) {
                File external = context.getExternalFilesDir(null);
                require(external != null, "external screenshot directory");
                File ext = new File(external, "ui-shots");
                require(ext.isDirectory() || ext.mkdirs(), "screenshot output dir");
                try (FileOutputStream out = new FileOutputStream(new File(ext, name + ".png"))) {
                    out.write(bytes);
                }
            }
        } finally { bitmap.recycle(); }
    }

    private void onMain(Runnable action) {
        AtomicReference<Throwable> failure = new AtomicReference<>();
        runner.runOnMainSync(() -> {
            try { action.run(); } catch (Throwable t) { failure.set(t); }
        });
        if (failure.get() != null) throw new AssertionError(failure.get());
    }

    private static void require(boolean condition, String why) {
        if (!condition) throw new AssertionError(why);
    }
}
