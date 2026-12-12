package com.RobinNotBad.BiliClient.util;

import android.os.Build;
import android.os.SystemClock;
import android.webkit.CookieManager;

import androidx.core.util.Consumer;

import java.util.ArrayDeque;

/**
 * 内置网页与 App 共用 B 站登录态。Cookie 存储操作按顺序在后台执行，首个网页请求等同步完成。
 */
public final class WebViewCookieSync {

    // 一个 Domain Cookie 已经覆盖 bilibili.com 及其子域，只需要一个 HTTPS 写入入口。
    private static final String BILI_COOKIE_ORIGIN = "https://bilibili.com";
    private static final ArrayDeque<Runnable> PENDING = new ArrayDeque<>();
    private static boolean draining;
    private static volatile long clearGeneration;

    private WebViewCookieSync() {
    }

    public static void sync(Consumer<CookieManager> onReady) {
        long generation = clearGeneration;
        enqueue(() -> {
            long started = SystemClock.uptimeMillis();
            Logu.d("webview", "开始同步网页 Cookie");
            CookieManager manager = null;
            try {
                manager = CookieManager.getInstance();
                manager.setAcceptCookie(true);
                apply(manager, CookieGenerator.getCookieString());
            } catch (RuntimeException | LinkageError e) {
                Logu.e("webview", "同步网页 Cookie 失败：" + e.getClass().getSimpleName());
            } finally {
                // setCookie 已更新 WebView 内的 Cookie 存储。首个请求无需等待同步刷盘。
                Logu.d("webview", "网页 Cookie 同步耗时 " + (SystemClock.uptimeMillis() - started) + "ms");
                CookieManager initializedManager = manager;
                CenterThreadPool.runOnUiThread(() -> {
                    // 期间登出时，首个请求应当等清理以及后续登录态同步完成。
                    if (generation == clearGeneration) onReady.accept(initializedManager);
                    else sync(onReady);
                });
            }
        }, false);
    }

    /** 退出登录或凭证失效时清空网页会话；与打开网页时的写入保持调用顺序。 */
    public static void clear() {
        enqueue(() -> {
            try {
                CookieManager manager = CookieManager.getInstance();
                // 后台同步删除，确保队列中的下一次写入在删除完成以后执行。
                manager.removeAllCookie();
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.LOLLIPOP) manager.flush();
            } catch (RuntimeException | LinkageError e) {
                Logu.e("webview", "清除网页 Cookie 失败：" + e.getClass().getSimpleName());
            }
        }, true);
    }

    private static void enqueue(Runnable operation, boolean clearsCookies) {
        synchronized (PENDING) {
            if (clearsCookies) clearGeneration++;
            PENDING.addLast(operation);
            if (draining) return;
            draining = true;
        }
        CenterThreadPool.run(WebViewCookieSync::drain);
    }

    private static void drain() {
        while (true) {
            Runnable operation;
            synchronized (PENDING) {
                operation = PENDING.pollFirst();
                if (operation == null) {
                    draining = false;
                    return;
                }
            }
            operation.run();
        }
    }

    static void apply(CookieManager manager, String rawCookies) {
        if (rawCookies == null || rawCookies.isEmpty()) return;
        for (String token : rawCookies.split(";")) {
            String pair = token.trim();
            if (pair.indexOf('=') <= 0) continue;
            manager.setCookie(BILI_COOKIE_ORIGIN, pair + "; domain=.bilibili.com; path=/");
        }
    }
}
