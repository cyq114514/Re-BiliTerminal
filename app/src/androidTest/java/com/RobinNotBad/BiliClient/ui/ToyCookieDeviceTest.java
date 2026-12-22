package com.RobinNotBad.BiliClient.ui;

import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;
import android.os.Looper;
import android.webkit.CookieManager;
import android.webkit.WebView;

import androidx.test.core.app.ActivityScenario;
import androidx.test.ext.junit.runners.AndroidJUnit4;
import androidx.test.platform.app.InstrumentationRegistry;

import com.RobinNotBad.BiliClient.R;
import com.RobinNotBad.BiliClient.activity.WebViewActivity;
import com.RobinNotBad.BiliClient.util.SharedPreferencesUtil;
import com.RobinNotBad.BiliClient.util.WebViewCookieSync;

import org.junit.Test;
import org.junit.runner.RunWith;

import java.io.BufferedReader;
import java.io.InputStreamReader;
import java.net.InetAddress;
import java.net.ServerSocket;
import java.net.Socket;
import java.nio.charset.StandardCharsets;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicReference;

import static org.junit.Assert.*;
import static org.junit.Assume.assumeTrue;

@RunWith(AndroidJUnit4.class)
public class ToyCookieDeviceTest {
    private static final String MARKER = "rebili_toy_test_cookie=local_fixture";
    private static final String BILI_SUBDOMAIN = "https://m.bilibili.com/";

    @Test(timeout = 45000)
    public void firstPageLoadsAfterCookieSyncAndLogoutClearsIt() throws Exception {
        assumeTrue("仅在全新且离线的独立模拟器运行",
                "1".equals(InstrumentationRegistry.getArguments().getString("toy_fixture")));
        Context context = InstrumentationRegistry.getInstrumentation().getTargetContext();
        SharedPreferences prefs = SharedPreferencesUtil.getSharedPreferences();
        prefs.edit().putBoolean("setup", true).putBoolean("crash_report_notice_v2", true)
                .putBoolean("crash_report_notice_121", true).putBoolean("crash_report_enabled_v2", false)
                .putBoolean("usage_stats_enabled_v2", false)
                .putBoolean(SharedPreferencesUtil.PRIVACY_MODE, false)
                .putString(SharedPreferencesUtil.cookies, MARKER).commit();

        CountDownLatch pageRequested = new CountDownLatch(1);
        AtomicBoolean leakedToLocalHost = new AtomicBoolean(false);
        AtomicReference<Exception> serverError = new AtomicReference<>();
        try (ServerSocket server = new ServerSocket(0, 2, InetAddress.getByName("127.0.0.1"))) {
            server.setSoTimeout(20000);
            String url = "http://127.0.0.1:" + server.getLocalPort() + "/fixture";
            Thread serverThread = new Thread(() -> {
                try (Socket socket = server.accept()) {
                    socket.setSoTimeout(4000);
                    BufferedReader request = new BufferedReader(new InputStreamReader(
                            socket.getInputStream(), StandardCharsets.UTF_8));
                    String line = request.readLine();
                    if (line == null || !line.startsWith("GET /fixture ")) {
                        throw new IllegalStateException("WebView 未请求本地测试页");
                    }
                    while ((line = request.readLine()) != null && !line.isEmpty()) {
                        if (line.contains(MARKER)) leakedToLocalHost.set(true);
                    }
                    byte[] html = "<html><title>Toy fixture</title>Local WebView test</html>"
                            .getBytes(StandardCharsets.UTF_8);
                    socket.getOutputStream().write(("HTTP/1.1 200 OK\r\nContent-Type: text/html\r\n"
                            + "Connection: close\r\nContent-Length: " + html.length + "\r\n\r\n")
                            .getBytes(StandardCharsets.UTF_8));
                    socket.getOutputStream().write(html);
                    socket.getOutputStream().flush();
                } catch (Exception e) {
                    serverError.set(e);
                } finally {
                    pageRequested.countDown();
                }
            }, "offline-toy-fixture");
            serverThread.setDaemon(true);
            serverThread.start();

            Intent intent = new Intent(context, WebViewActivity.class)
                    .putExtra(WebViewActivity.EXTRA_URL, url);
            try (ActivityScenario<WebViewActivity> page = ActivityScenario.launch(intent)) {
                assertTrue("同步完成后才应打开本地网页", pageRequested.await(20, TimeUnit.SECONDS));
                assertNull(serverError.get());
                assertFalse("站点 Cookie 不能发送到其他域", leakedToLocalHost.get());
                page.onActivity(a -> assertNotNull((WebView) a.findViewById(R.id.webView)));
                assertTrue("首个请求到达时，WebView 的子域 Cookie 应已就绪",
                        hasTestCookie(CookieManager.getInstance()));
                prefs.edit().remove(SharedPreferencesUtil.cookies).commit();
                WebViewCookieSync.clear();
                CountDownLatch ready = new CountDownLatch(1);
                AtomicBoolean callbackOnMain = new AtomicBoolean(false);
                AtomicBoolean afterClearStillLoggedIn = new AtomicBoolean(true);
                WebViewCookieSync.sync(manager -> {
                    callbackOnMain.set(Looper.myLooper() == Looper.getMainLooper());
                    afterClearStillLoggedIn.set(manager == null || hasTestCookie(manager));
                    ready.countDown();
                });
                assertTrue("清理结束后队列应继续回调", ready.await(10, TimeUnit.SECONDS));
                assertTrue(callbackOnMain.get());
                assertFalse("登出队列不能残留旧 Cookie", afterClearStillLoggedIn.get());
            }
        } finally {
            prefs.edit().remove(SharedPreferencesUtil.cookies).commit();
            WebViewCookieSync.clear();
        }
    }

    private static boolean hasTestCookie(CookieManager manager) {
        String cookies = manager.getCookie(BILI_SUBDOMAIN);
        return cookies != null && cookies.contains(MARKER);
    }
}
