package com.RobinNotBad.BiliClient.util;

import android.os.Build;
import android.webkit.CookieManager;
import android.webkit.WebView;

/**
 * 把 App 当前的 B 站 Cookie 同步给系统 WebView。
 *
 * <p>内置 WebView 打开 B 站网页（Toy / 投稿申诉等）时，网页里的接口请求走的是 WebView 自己的
 * Cookie 存储，不是 {@code NetWorkUtil}。不同步的话，用户在 App 里已登录、网页里仍是未登录：
 * 云存档、关注/粉丝相关玩法、结果卡片都拿不到账号。
 *
 * <p>口径与 {@link CookieGenerator#getCookieString()} 完全一致（隐私模式下本就不带登录 Cookie，
 * 网页里也保持未登录）。只在打开网页前同步一次；退出登录/凭证失效时由
 * {@link #clear()} 清掉 WebView 里的旧会话，避免 App 已登出、网页还带着旧 SESSDATA。
 */
public final class WebViewCookieSync {

    /** 只写 B 站域：不要把登录 Cookie 塞进任意第三方网页 */
    private static final String[] BILI_HOSTS = {
            "https://www.bilibili.com",
            "https://m.bilibili.com",
            "https://api.bilibili.com",
            "https://t.bilibili.com",
            "https://space.bilibili.com",
            "https://live.bilibili.com",
    };

    private WebViewCookieSync() {
    }

    /** 打开网页前调用：接受 Cookie + 写入当前账号 Cookie + flush（API 21+） */
    public static void sync(WebView webView) {
        try {
            CookieManager manager = CookieManager.getInstance();
            manager.setAcceptCookie(true);
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.LOLLIPOP) {
                manager.setAcceptThirdPartyCookies(webView, true);
            }
            apply(manager, CookieGenerator.getCookieString(), BILI_HOSTS);
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.LOLLIPOP) {
                manager.flush();
            }
        } catch (Throwable t) {
            //WebView/CookieManager 个别 ROM 上会在主线程抛异常；同步失败只影响网页登录态，不能连累打开页面
            Logu.e("webview", "同步 Cookie 失败：" + t);
        }
    }

    /** 退出登录 / 凭证失效时清空 WebView 会话（API 19/20 走已废弃的 removeAllCookie） */
    public static void clear() {
        try {
            CookieManager manager = CookieManager.getInstance();
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.LOLLIPOP) {
                manager.removeAllCookies(null);
                manager.flush();
            } else {
                manager.removeAllCookie();
            }
        } catch (Throwable ignored) {
        }
    }

    /**
     * 把 {@code name=value; name2=value2} 形式的 Cookie 串逐条写进 CookieManager。
     *
     * <p>包级可见便于单测直接喂固定 Cookie 串，不走 SharedPreferences。
     */
    static void apply(CookieManager manager, String rawCookies, String[] hosts) {
        if (manager == null || rawCookies == null || rawCookies.isEmpty() || hosts == null) return;
        String[] pairs = rawCookies.split("; ");
        for (String host : hosts) {
            for (String pair : pairs) {
                //值里可能带等号（base64 填充），只要求 name 非空，不能按 indexOf('=') == -1 过滤
                if (pair.isEmpty() || pair.indexOf('=') <= 0) continue;
                manager.setCookie(host, pair + "; domain=.bilibili.com; path=/");
            }
        }
    }
}
