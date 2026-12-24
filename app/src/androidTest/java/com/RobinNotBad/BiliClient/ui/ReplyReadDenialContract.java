package com.RobinNotBad.BiliClient.ui;

import static org.junit.Assert.*;

import android.app.Instrumentation;
import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;
import android.graphics.Rect;
import android.os.SystemClock;
import android.view.View;
import android.widget.FrameLayout;
import android.widget.TextView;

import androidx.test.core.app.ActivityScenario;
import androidx.test.platform.app.InstrumentationRegistry;
import androidx.test.uiautomator.UiDevice;

import com.RobinNotBad.BiliClient.activity.reply.ReplyFragment;
import com.RobinNotBad.BiliClient.activity.settings.SettingRepliesActivity;
import com.RobinNotBad.BiliClient.util.NetWorkUtil;
import com.RobinNotBad.BiliClient.util.SharedPreferencesUtil;

import org.json.JSONObject;

import java.lang.reflect.Field;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.List;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;

import okhttp3.MediaType;
import okhttp3.OkHttpClient;
import okhttp3.Protocol;
import okhttp3.Request;
import okhttp3.Response;
import okhttp3.ResponseBody;

/** A permission denial is user-visible and terminal even after a successful empty comment page. */
final class ReplyReadDenialContract {
    private static final long DIRECT = 74002381L, SORT = DIRECT + 1, TYPE = DIRECT + 2, SEEK = DIRECT + 3;
    private static final String SIGNED = "/x/v2/reply/wbi/main";
    private static final String EMPTY = "{\"code\":0,\"data\":{\"cursor\":{\"all_count\":104,"
            + "\"is_begin\":true,\"is_end\":true},\"replies\":[]}}";
    private static final String WRONG_TARGET = "{\"code\":0,\"data\":{\"cursor\":{\"all_count\":1,"
            + "\"is_begin\":true,\"is_end\":true},\"replies\":[{\"rpid\":99,\"content\":{\"message\":\"wrong target\"}}]}}";

    static void run() throws Exception {
        Instrumentation inst = InstrumentationRegistry.getInstrumentation();
        Context ctx = inst.getTargetContext();
        UiDevice device = UiDevice.getInstance(inst);
        SharedPreferences prefs = SharedPreferencesUtil.getSharedPreferences();
        assertEquals("isolated guest only", 0L, prefs.getLong(SharedPreferencesUtil.mid, 0L));
        String detailKey = SharedPreferencesUtil.API_ERROR_DETAIL;
        boolean detailHad = prefs.contains(detailKey), detailBefore = prefs.getBoolean(detailKey, false);
        AtomicInteger writes = new AtomicInteger();
        List<String> requests = Collections.synchronizedList(new ArrayList<>());
        Field field = NetWorkUtil.class.getDeclaredField("INSTANCE");
        field.setAccessible(true);
        @SuppressWarnings("unchecked")
        AtomicReference<OkHttpClient> clients = (AtomicReference<OkHttpClient>) field.get(null);
        OkHttpClient fixture = new OkHttpClient.Builder().addInterceptor(chain -> {
            Request request = chain.request();
            String path = request.url().encodedPath();
            if (!"GET".equals(request.method())) writes.incrementAndGet();
            else if ("api.bilibili.com".equals(request.url().host())) {
                if ("/x/web-interface/nav".equals(path)) {
                    String image = "https://fixture.invalid/00000000000000000000000000000000.png";
                    return reply(request, 200, "{\"code\":0,\"data\":{\"wbi_img\":{\"img_url\":\""
                            + image + "\",\"sub_url\":\"" + image + "\"}}}");
                }
                if (path.startsWith("/x/v2/reply")) {
                    String oid = request.url().queryParameter("oid");
                    String type = request.url().queryParameter("type");
                    String mode = request.url().queryParameter("mode");
                    String seek = request.url().queryParameter("seek_rpid");
                    String offset = null;
                    try {
                        offset = new JSONObject(request.url().queryParameter("pagination_str")).getString("offset");
                    } catch (Exception ignored) { }
                    requests.add(witness(path, oid, type, mode, seek, offset));
                    if (Long.toString(DIRECT).equals(oid) || Long.toString(SEEK).equals(oid))
                        return reply(request, 200, "{\"code\":-101}");
                    if (Long.toString(SORT).equals(oid) && "1".equals(type)) {
                        if ("3".equals(mode)) return reply(request, 200, EMPTY);
                        if ("2".equals(mode)) return reply(request, 412, "<!DOCTYPE html><html>fixture denial</html>");
                    }
                    if (Long.toString(TYPE).equals(oid)) {
                        if ("1".equals(type)) return reply(request, 200, EMPTY);
                        if ("17".equals(type)) return reply(request, 200, "{\"code\":12002}");
                    }
                    // If a rejected read tries another type it can falsely appear to work.
                    return reply(request, 200, WRONG_TARGET);
                }
            }
            return reply(request, 404, "{\"code\":-404}");
        }).build();
        OkHttpClient previous = clients.getAndSet(fixture);
        try {
            assertTrue(prefs.edit().putBoolean(detailKey, false).commit());
            try (ActivityScenario<SettingRepliesActivity> screen = ActivityScenario.launch(
                    new Intent(ctx, SettingRepliesActivity.class))) {
                int hostId = View.generateViewId();
                screen.onActivity(activity -> {
                    FrameLayout host = new FrameLayout(activity);
                    host.setId(hostId);
                    activity.setContentView(host);
                });
                verify(screen, inst, hostId, requests, DIRECT, -1,
                        "请先登录后再查看评论", false, device,
                        expected(DIRECT, "1", "3", null));
                verify(screen, inst, hostId, requests, SORT, -1,
                        "评论加载失败（412）", true, device,
                        expected(SORT, "1", "3", null), expected(SORT, "1", "2", null));
                verify(screen, inst, hostId, requests, TYPE, -1,
                        "评论区已关闭", false, device,
                        expected(TYPE, "1", "3", null), expected(TYPE, "1", "2", null),
                        expected(TYPE, "17", "3", null));
                verify(screen, inst, hostId, requests, SEEK, 91,
                        "请先登录后再查看评论", false, device,
                        expected(SEEK, "1", "3", "91"));
                assertEquals("zero account writes", 0, writes.get());
            }
        } finally {
            clients.set(previous);
            SharedPreferences.Editor restore = prefs.edit();
            if (detailHad) restore.putBoolean(detailKey, detailBefore); else restore.remove(detailKey);
            assertTrue(restore.commit());
        }
    }

    private static void verify(ActivityScenario<SettingRepliesActivity> screen, Instrumentation inst,
                               int hostId, List<String> requests, long oid, long seek,
                               String message, boolean retry, UiDevice device, String... expected)
            throws Exception {
        requests.clear();
        AtomicReference<ReplyFragment> attached = new AtomicReference<>();
        screen.onActivity(activity -> {
            ReplyFragment f = ReplyFragment.newInstance(oid, 1, 104, seek, -1);
            attached.set(f);
            activity.getSupportFragmentManager().beginTransaction().replace(hostId, f).commitNow();
        });
        ReplyFragment fragment = attached.get();
        Rect visible = awaitError(screen, fragment, message);
        inst.waitForIdleSync();
        List<String> expectedOrder = Arrays.asList(expected);
        assertEquals("exact signed request sequence; no extra sort/type/seek/top-page fetch", expectedOrder,
                snapshot(requests));
        if (retry) {
            // Real touch on visible error/retry: it must retain original type and sort.
            assertTrue("retry touch must reach the error label", device.click(visible.centerX(), visible.centerY()));
            long deadline = SystemClock.uptimeMillis() + 6000;
            do {
                if (snapshot(requests).size() >= expectedOrder.size() * 2) break;
                SystemClock.sleep(50);
            } while (SystemClock.uptimeMillis() < deadline);
            awaitError(screen, fragment, message);
            inst.waitForIdleSync();
            List<String> twice = new ArrayList<>(expectedOrder);
            twice.addAll(expectedOrder);
            assertEquals("manual retry restarts only the original comment scope", twice, snapshot(requests));
        }
        java.io.File shots = new java.io.File(inst.getTargetContext().getExternalFilesDir(null), "ui-shots");
        assertTrue(shots.isDirectory() || shots.mkdirs());
        assertTrue("capture the actual visible denied comment page",
                device.takeScreenshot(new java.io.File(shots, "reply-read-denial-" + oid + ".png")));
        System.out.println("REPLY_DENIAL_WITNESS " + oid + " " + message + " requests=" + snapshot(requests));
    }

    private static Rect awaitError(ActivityScenario<SettingRepliesActivity> screen, ReplyFragment fragment,
                                   String expected) {
        long deadline = SystemClock.uptimeMillis() + 6000;
        Rect bounds = new Rect();
        do {
            bounds.setEmpty();
            screen.onActivity(activity -> {
                TextView label = fragment.emptyView;
                if (!activity.hasWindowFocus() || label == null || !label.isShown()
                        || !((expected + "\n点击重试").contentEquals(label.getText()))
                        || fragment.recyclerView == null || fragment.recyclerView.getVisibility() != View.GONE)
                    return;
                assertEquals("denial must not change comment type", 1, fragment.replyType);
                label.getGlobalVisibleRect(bounds);
            });
            if (!bounds.isEmpty()) return bounds;
            SystemClock.sleep(50);
        } while (SystemClock.uptimeMillis() < deadline);
        fail("The real error state is not visible: " + expected);
        return bounds;
    }

    private static List<String> snapshot(List<String> requests) {
        synchronized (requests) { return new ArrayList<>(requests); }
    }

    private static String witness(String path, String oid, String type, String mode, String seek, String offset) {
        return path + "|" + oid + "|" + type + "|" + mode + "|" + seek + "|" + offset;
    }

    private static String expected(long oid, String type, String mode, String seek) {
        return witness(SIGNED, Long.toString(oid), type, mode, seek, "");
    }

    private static Response reply(Request request, int status, String body) {
        return new Response.Builder().request(request).protocol(Protocol.HTTP_1_1)
                .code(status).message("isolated local fixture")
                .body(ResponseBody.create(MediaType.parse("application/json"), body)).build();
    }
}
