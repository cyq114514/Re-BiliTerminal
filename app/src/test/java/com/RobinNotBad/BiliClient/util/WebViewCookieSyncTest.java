package com.RobinNotBad.BiliClient.util;

import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertTrue;

import android.webkit.CookieManager;

import org.junit.Before;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.shadows.ShadowCookieManager;

/**
 * 内置 WebView 的登录态同步。
 *
 * <p>网页里的接口请求读的是 WebView 自己的 Cookie 存储；不写入的话 Toy 页会显示未登录。
 * 这里钉住：{@code name=value} 串逐条落到对应 B 站 host，值里的 {@code =}/{@code %} 原样保留。
 * 测试用虚构 Cookie 名/值（离线用例不写真实账号字段）。
 */
@RunWith(RobolectricTestRunner.class)
public class WebViewCookieSyncTest {

    @Before
    public void setUp() {
        ShadowCookieManager.resetCookies();
    }

    @Test
    public void writesLoginCookiesToBilibiliHosts() {
        CookieManager manager = CookieManager.getInstance();
        WebViewCookieSync.apply(manager,
                "SESSION_TOKEN=test-value-1; csrf_token=test-value-2; uid=42",
                new String[]{"https://m.bilibili.com", "https://bilibili.com"});

        String mobileCookie = manager.getCookie("https://m.bilibili.com");
        assertNotNull(mobileCookie);
        assertTrue("值里的 - 与数字必须原样写入", mobileCookie.contains("SESSION_TOKEN=test-value-1"));
        assertTrue(mobileCookie.contains("csrf_token=test-value-2"));
        assertTrue(mobileCookie.contains("uid=42"));

        String rootCookie = manager.getCookie("https://bilibili.com");
        assertNotNull(rootCookie);
        assertTrue(rootCookie.contains("SESSION_TOKEN=test-value-1"));
    }

    @Test
    public void keepsEncodedCookieValue() {
        CookieManager manager = CookieManager.getInstance();
        WebViewCookieSync.apply(manager, "SESSION_TOKEN=abc%2C123",
                new String[]{"https://m.bilibili.com"});

        String cookie = manager.getCookie("https://m.bilibili.com");
        assertNotNull(cookie);
        assertTrue("值里的 %2C 不能被截断", cookie.contains("SESSION_TOKEN=abc%2C123"));
    }

    @Test
    public void ignoresEmptyOrMalformedPairs() {
        CookieManager manager = CookieManager.getInstance();
        WebViewCookieSync.apply(manager, "; ; broken", new String[]{"https://m.bilibili.com"});
        String cookie = manager.getCookie("https://m.bilibili.com");
        //没有合法 name=value 时 CookieManager 返回 null 或空串，都算通过；关键是不能写入 broken
        assertTrue(cookie == null || !cookie.contains("broken"));
    }
}
