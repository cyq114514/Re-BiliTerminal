package com.RobinNotBad.BiliClient.util;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

import android.webkit.CookieManager;
import android.webkit.RoboCookieManager;

import org.junit.Before;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.shadows.ShadowCookieManager;

import java.util.ArrayList;
import java.util.List;

/**
 * 内置 WebView 的登录态同步。
 *
 * <p>网页里的接口请求读的是 WebView 自己的 Cookie 存储；不写入的话 Toy 页会显示未登录。
 * 每个 Cookie 只写一次，设置 B 站域属性，并保留值里的 {@code =}/{@code %}。
 * 测试用虚构 Cookie 名/值（离线用例不写真实账号字段）。
 */
@RunWith(RobolectricTestRunner.class)
public class WebViewCookieSyncTest {

    @Before
    public void setUp() {
        ShadowCookieManager.resetCookies();
    }

    @Test
    public void writesEachCookieOnceWithBilibiliDomainScope() {
        List<String> written = new ArrayList<>();
        CookieManager manager = new RoboCookieManager() {
            @Override
            public void setCookie(String url, String value) {
                assertEquals("https://bilibili.com", url);
                written.add(value);
                super.setCookie(url, value);
            }
        };

        WebViewCookieSync.apply(manager,
                "SESSION_TOKEN=test-value-1; csrf_token=test-value-2; uid=42");

        // Robolectric 不解析 Domain 属性，直接检查传给真实 CookieManager 的参数。
        assertEquals(List.of("SESSION_TOKEN=test-value-1; domain=.bilibili.com; path=/",
                "csrf_token=test-value-2; domain=.bilibili.com; path=/",
                "uid=42; domain=.bilibili.com; path=/"), written);
        assertNull(manager.getCookie("https://bilibili.com.example.invalid"));
        assertNull(manager.getCookie("https://example.invalid"));
    }

    @Test
    public void keepsEncodedCookieValue() {
        CookieManager manager = CookieManager.getInstance();
        WebViewCookieSync.apply(manager, "SESSION_TOKEN=abc%2C123==;uid=42");

        String cookie = manager.getCookie("https://bilibili.com");
        assertNotNull(cookie);
        assertTrue("值里的转义字符和等号必须保留", cookie.contains("SESSION_TOKEN=abc%2C123=="));
        assertTrue(cookie.contains("uid=42"));
    }

    @Test
    public void ignoresEmptyOrMalformedPairs() {
        CookieManager manager = CookieManager.getInstance();
        WebViewCookieSync.apply(manager, "; ; broken");
        String cookie = manager.getCookie("https://bilibili.com");
        //没有合法 name=value 时 CookieManager 返回 null 或空串，都算通过；关键是不能写入 broken
        assertTrue(cookie == null || !cookie.contains("broken"));
    }
}
