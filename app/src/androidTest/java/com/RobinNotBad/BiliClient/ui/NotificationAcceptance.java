package com.RobinNotBad.BiliClient.ui;

import android.app.Instrumentation;
import android.app.NotificationManager;
import android.content.Context;
import android.content.SharedPreferences;
import android.os.Build;
import android.os.Bundle;
import android.os.SystemClock;

import androidx.core.app.NotificationManagerCompat;

import com.RobinNotBad.BiliClient.api.MessageApi;
import com.RobinNotBad.BiliClient.util.AccountManager;
import com.RobinNotBad.BiliClient.util.NetWorkUtil;
import com.RobinNotBad.BiliClient.util.WebSession;
import com.RobinNotBad.BiliClient.util.NotifyHelper;
import com.RobinNotBad.BiliClient.util.SharedPreferencesUtil;

import java.io.File;
import java.io.IOException;
import java.lang.reflect.Field;
import java.lang.reflect.Constructor;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;

import okhttp3.MediaType;
import okhttp3.Interceptor;
import okhttp3.OkHttpClient;
import okhttp3.Protocol;
import okhttp3.Response;
import okhttp3.ResponseBody;

/** Genuine OS notifications via the real unread API path; no network or real credentials. */
final class NotificationAcceptance {
    private final Instrumentation runner;
    private final Context context;
    private SharedPreferences prefs;
    private final AtomicInteger feed = new AtomicInteger(5), direct = new AtomicInteger(5);
    private final AtomicReference<String> feedOverride = new AtomicReference<>(), directOverride = new AtomicReference<>();
    private final AtomicInteger privateReads = new AtomicInteger(), unexpectedWrites = new AtomicInteger();
    private final AtomicReference<CountDownLatch> waiting = new AtomicReference<>(), release = new AtomicReference<>();
    private final AtomicReference<CountDownLatch> privateWaiting = new AtomicReference<>();
    private final AtomicInteger sessionSequence = new AtomicInteger();

    NotificationAcceptance(Instrumentation runner) {
        this.runner = runner;
        context = runner.getTargetContext();
    }

    void run() throws Exception {
        runner.waitForIdleSync();
        check(context.getPackageName().equals("com.RobinNotBad.BiliClient.re.test")
                && ("goldfish".equals(Build.HARDWARE) || "ranchu".equals(Build.HARDWARE)), "not a disposable emulator");
        prefs = SharedPreferencesUtil.getSharedPreferences();
        check(prefs.getLong(SharedPreferencesUtil.mid, 0) == 0, "requires signed-out fixture");
        check(NotificationManagerCompat.from(context).areNotificationsEnabled(), "OS notifications disabled");
        Field field = NetWorkUtil.class.getDeclaredField("INSTANCE");
        field.setAccessible(true);
        @SuppressWarnings("unchecked")
        AtomicReference<OkHttpClient> clients = (AtomicReference<OkHttpClient>) field.get(null);
        Class<?> saverType = Class.forName(NetWorkUtil.class.getName() + "$CookieSaveInterceptor");
        Constructor<?> saver = saverType.getDeclaredConstructor();
        saver.setAccessible(true);
        OkHttpClient fixture = new OkHttpClient.Builder().addInterceptor((Interceptor) saver.newInstance()).addInterceptor(chain -> {
            okhttp3.Request request = chain.request();
            boolean staleCookie = false;
            String payload = "{\"code\":-404,\"data\":null}";
            if (!"GET".equals(request.method())) unexpectedWrites.incrementAndGet();
            else if ("api.bilibili.com".equals(request.url().host())
                    && "/x/msgfeed/unread".equals(request.url().encodedPath())) {
                int count = feed.get();
                CountDownLatch gate = waiting.getAndSet(null);
                if (gate != null) {
                    gate.countDown();
                    try {
                        if (!release.get().await(12, TimeUnit.SECONDS)) throw new IOException("fixture timed out");
                    } catch (InterruptedException e) { throw new IOException(e); }
                }
                payload = feedOverride.get();
                if (payload == null) payload = "{\"code\":0,\"data\":{\"at\":0,\"like\":0,\"reply\":" + count + "}}";
            } else if ("api.vc.bilibili.com".equals(request.url().host())
                    && "/session_svr/v1/session_svr/single_unread".equals(request.url().encodedPath())) {
                privateReads.incrementAndGet();
                CountDownLatch gate = privateWaiting.getAndSet(null);
                if (gate != null) {
                    gate.countDown();
                    try {
                        if (!release.get().await(12, TimeUnit.SECONDS)) throw new IOException("private fixture timed out");
                    } catch (InterruptedException e) { throw new IOException(e); }
                    staleCookie = true;
                }
                payload = directOverride.get();
                if (payload == null) payload = "{\"code\":0,\"data\":{\"unfollow_unread\":0,\"follow_unread\":" + direct.get() + "}}";
            }
            // Never proceed() on any route; the surrounding guest fence also blocks outbound network.
            Response.Builder response = new Response.Builder().request(request).protocol(Protocol.HTTP_1_1)
                    .code(200).message("offline notification fixture")
                    .body(ResponseBody.create(MediaType.parse("application/json"), payload));
            if (staleCookie) response.header("Set-Cookie", "stale_notification_fixture=old; Domain=.bilibili.com");
            return response.build();
        }).build();
        OkHttpClient previous = clients.getAndSet(fixture);
        try {
            runner.runOnMainSync(() -> {
                prefs.edit().putBoolean("refix_notify_enable", true)
                        .remove(SharedPreferencesUtil.REFIX_NOTIFY_ENABLE)
                        .putBoolean(SharedPreferencesUtil.MESSAGE_UPDATE_CHECK_ENABLE, true)
                        .putBoolean(SharedPreferencesUtil.MENU_PRIVATE_DND, false)
                        .putBoolean(SharedPreferencesUtil.GLOBAL_UNREAD_BUBBLE_ENABLE, false)
                        .putBoolean("crash_report_enabled_v2", false)
                        .putBoolean("crash_report_notice_v2", true)
                        .putBoolean("usage_stats_enabled_v2", false)
                        .putBoolean(SharedPreferencesUtil.DYNAMIC_UPDATE_CHECK_ENABLE, false).commit();
                account(10101);
            });
            MessageApi.refreshMenuUnread();
            check(MessageApi.getMenuUnreadCount() == 10, "default-off badge must still update");
            if (Build.VERSION.SDK_INT >= 26) {
                NotificationManager manager = (NotificationManager) context.getSystemService(Context.NOTIFICATION_SERVICE);
                check(manager.getNotificationChannel(NotifyHelper.CHANNEL_ID) == null, "default-off created notification channel");
            }
            stage("default-off");
            enable(true);
            if (Build.VERSION.SDK_INT >= 26) {
                NotificationManager manager = (NotificationManager) context.getSystemService(Context.NOTIFICATION_SERVICE);
                check(manager.getNotificationChannel(NotifyHelper.CHANNEL_ID) != null, "explicit opt-in did not create channel");
            }
            MessageApi.refreshMenuUnread();
            stage("baseline");
            feed.set(1); direct.set(1);
            MessageApi.refreshMenuUnread();
            stage("decrease");
            feed.set(2); direct.set(2);
            MessageApi.refreshMenuUnread();
            check(MessageApi.getMenuUnreadCount() == 4, "both badge counts");
            stage("growth");

            // Invalid envelopes/core fields must preserve both badge and last valid
            // notification observation, not masquerade as all messages having been read.
            String[][] invalid = {
                    {"{\"data\":{\"at\":0,\"like\":0,\"reply\":0}}", "{\"data\":{\"follow_unread\":0,\"unfollow_unread\":0}}"},
                    {"{\"code\":0}", "{\"code\":0,\"data\":null}"},
                    {"{\"code\":0,\"data\":{}}", "{\"code\":0,\"data\":{}}"},
                    {"{\"code\":0,\"data\":{\"at\":0,\"reply\":0}}", "{\"code\":0,\"data\":{\"follow_unread\":0}}"},
                    {"{\"code\":0,\"data\":{\"at\":null,\"like\":0,\"reply\":0}}", "{\"code\":0,\"data\":{\"follow_unread\":0,\"unfollow_unread\":0,\"custom_unread\":null}}"},
                    {"{\"code\":0,\"data\":{\"at\":2147483647,\"like\":1,\"reply\":0}}", "{\"code\":0,\"data\":{\"follow_unread\":2147483647,\"unfollow_unread\":1}}"},
                    {"{\"code\":-101,\"data\":{\"at\":0,\"like\":0,\"reply\":0}}", "{\"code\":-101,\"data\":{\"follow_unread\":0,\"unfollow_unread\":0}}"},
            };
            for (String[] payload : invalid) {
                feedOverride.set(payload[0]); directOverride.set(payload[1]);
                MessageApi.refreshMenuUnread();
                check(MessageApi.getMenuUnreadCount() == 4, "malformed payload changed the last valid badge");
            }
            stage("invalid-preserves");
            // Dismiss exactly our two alerts: an incorrect lowered baseline would
            // visibly create them again when the same valid counts return.
            NotificationManagerCompat.from(context).cancel(0x52464D58);
            NotificationManagerCompat.from(context).cancel(0x52464D50);
            feedOverride.set(null); directOverride.set(null);
            MessageApi.refreshMenuUnread();
            stage("invalid-recovery-no-repeat");
            feed.set(0); direct.set(0);
            MessageApi.refreshMenuUnread();
            check(MessageApi.getMenuUnreadCount() == 0, "explicit valid zero must update the badge");
            stage("explicit-zero");
            feed.set(2); direct.set(2);
            MessageApi.refreshMenuUnread();
            stage("explicit-growth");

            // Optional bucket: first appearance, temporary omission and same value
            // restoration do not manufacture growth; an explicit zero then increase does.
            NotificationManagerCompat.from(context).cancel(0x52464D50);
            directOverride.set(privateWithCustom(2, 3));
            MessageApi.refreshMenuUnread();
            stage("optional-first");
            directOverride.set(null);
            MessageApi.refreshMenuUnread();
            stage("optional-omitted");
            directOverride.set(privateWithCustom(2, 3));
            MessageApi.refreshMenuUnread();
            stage("optional-restored");
            directOverride.set(privateWithCustom(2, 0));
            MessageApi.refreshMenuUnread();
            stage("optional-zero");
            directOverride.set(privateWithCustom(2, 3));
            MessageApi.refreshMenuUnread();
            stage("optional-growth");
            directOverride.set(null);
            MessageApi.refreshMenuUnread();
            stage("optional-visible-omission");

            int reads = privateReads.get();
            runner.runOnMainSync(() -> prefs.edit().putBoolean(SharedPreferencesUtil.MENU_PRIVATE_DND, true).commit());
            MessageApi.refreshMenuUnread();
            check(privateReads.get() == reads && MessageApi.getMenuUnreadCount() == 2, "DND still polls/counts private");
            stage("dnd");

            // A's HTTP response arrives after switch to B, not a fabricated current-owner callback.
            CountDownLatch started = new CountDownLatch(1), continueResponse = new CountDownLatch(1);
            waiting.set(started);
            release.set(continueResponse);
            feed.set(99);
            Thread flight = new Thread(MessageApi::refreshMenuUnread, "offline-delayed-unread");
            flight.start();
            check(started.await(10, TimeUnit.SECONDS), "delayed HTTP request not started");
            try {
                runner.runOnMainSync(() -> {
                    account(20202);
                    prefs.edit().putBoolean(SharedPreferencesUtil.MENU_PRIVATE_DND, false).commit();
                });
            } finally { continueResponse.countDown(); }
            flight.join(12000);
            check(!flight.isAlive() && MessageApi.getMenuUnreadCount() == 0, "old account response affected new badge");
            stage("late-switch");

            feed.set(8); direct.set(6);
            MessageApi.refreshMenuUnread();
            check(MessageApi.getMenuUnreadCount() == 14, "B first badge");
            stage("new-baseline");
            feed.set(9); direct.set(7);
            MessageApi.refreshMenuUnread();
            stage("new-growth");
            // Actual renewal of the same synthetic account, without another observation:
            // existing alerts must survive. Explicit relogin to the same uid must cancel.
            runner.runOnMainSync(() -> check(AccountManager.commitRenewedWebSession(
                    AccountManager.currentWebSession(), session(20202)) == AccountManager.RenewalCommit.SAVED,
                    "same-uid renewal"));
            stage("renewal-preserves");
            runner.runOnMainSync(() -> account(20202));
            stage("same-relogin");
            MessageApi.refreshMenuUnread();
            stage("relogin-baseline");
            feed.set(10); direct.set(8);
            MessageApi.refreshMenuUnread();
            stage("relogin-growth");

            // Delay a real private GET path; switch away and back to the same uid. The
            // response carries a fake Set-Cookie through the real CookieSaveInterceptor.
            // Never proceed to a socket; prove both notification and cookie are rejected.
            CountDownLatch privateStarted = new CountDownLatch(1), privateRelease = new CountDownLatch(1);
            privateWaiting.set(privateStarted);
            release.set(privateRelease);
            Thread privateFlight = new Thread(MessageApi::refreshMenuUnread, "offline-delayed-private-unread");
            privateFlight.start();
            check(privateStarted.await(10, TimeUnit.SECONDS), "delayed private HTTP not started");
            try {
                runner.runOnMainSync(() -> { account(10101); account(20202); });
            } finally { privateRelease.countDown(); }
            privateFlight.join(12000);
            check(!privateFlight.isAlive(), "private request did not finish");
            check(!AccountManager.currentWebSession().cookies.contains("stale_notification_fixture"),
                    "old private response changed current session");
            stage("private-aba");

            // Establish a fresh baseline, then growth, so disabling cancels real alerts.
            MessageApi.refreshMenuUnread();
            feed.set(11); direct.set(9);
            MessageApi.refreshMenuUnread();
            stage("aba-recovered-growth");
            enable(false);
            stage("disabled");
            enable(true);
            feed.set(15); direct.set(15);
            MessageApi.refreshMenuUnread();
            stage("reenabled");
            feed.set(16); direct.set(16);
            MessageApi.refreshMenuUnread();
            stage("recovered-growth");
            runner.runOnMainSync(() -> account(0));
            stage("logout");
            check(unexpectedWrites.get() == 0, "unexpected write attempted");
        } finally {
            CountDownLatch l = release.get();
            if (l != null) l.countDown();
            runner.runOnMainSync(() -> {
                NotifyHelper.setEnabledFromUi(context, false);
                account(0);
                prefs.edit().remove("refix_notify_enable")
                        .remove(SharedPreferencesUtil.REFIX_NOTIFY_ENABLE)
                        .remove("account_list").remove("current_account_mid").commit();
            });
            clients.set(previous);
        }
    }

    private static String privateWithCustom(int followed, int custom) {
        return "{\"code\":0,\"data\":{\"follow_unread\":" + followed
                + ",\"unfollow_unread\":0,\"custom_unread\":" + custom + "}}";
    }

    private void enable(boolean enabled) {
        runner.runOnMainSync(() -> NotifyHelper.setEnabledFromUi(context, enabled));
    }

    private WebSession session(long mid) {
        int seq = sessionSequence.incrementAndGet();
        return new WebSession(0, mid, "DedeUserID=" + mid + "; SESSDATA=synthetic-notification-" + seq,
                "fixture-token-" + seq);
    }

    private void account(long mid) {
        if (mid > 0) AccountManager.importWebSession(session(mid));
        else AccountManager.clearWebSessionForLogout();
    }

    /** Host explicitly checks NotificationManagerService's active list, even on API 19/21. */
    private void stage(String name) throws Exception {
        File ack = new File(context.getFilesDir(), "notify-ack-" + name);
        if (ack.exists() && !ack.delete()) throw new IOException("stale stage ack");
        Bundle b = new Bundle();
        b.putString("stream", "NOTIFY_STAGE " + name + "\n");
        runner.sendStatus(0, b);
        long deadline = SystemClock.elapsedRealtime() + 15000;
        while (!ack.isFile() && SystemClock.elapsedRealtime() < deadline) SystemClock.sleep(100);
        check(ack.isFile() && ack.delete(), "host did not verify " + name);
    }

    private static void check(boolean ok, String why) {
        if (!ok) throw new AssertionError(why);
    }
}
