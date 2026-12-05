package com.RobinNotBad.BiliClient.activity;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNull;

import android.net.Uri;

import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.RobolectricTestRunner;

/** 内置网页页的地址归一化：补协议、解 bilibili://browser/?url= 深链、B 站深链还原。 */
@RunWith(RobolectricTestRunner.class)
public class WebViewActivityNormalizeTest {

    @Test
    public void normalizesPlainUrls() {
        assertEquals("https://m.bilibili.com/toy/x/index.html",
                WebViewActivity.normalize("m.bilibili.com/toy/x/index.html"));
        assertEquals("https://m.bilibili.com/toy/x/index.html",
                WebViewActivity.normalize("//m.bilibili.com/toy/x/index.html"));
        assertEquals("https://m.bilibili.com/toy/x/index.html",
                WebViewActivity.normalize(" https://m.bilibili.com/toy/x/index.html "));
    }

    @Test
    public void unwrapsBilibiliBrowserDeepLink() {
        assertEquals("https://m.bilibili.com/toy/x/index.html",
                WebViewActivity.normalize(
                        "bilibili://browser/?url=https%3A%2F%2Fm.bilibili.com%2Ftoy%2Fx%2Findex.html"));
    }

    @Test
    public void rejectsEmptyUrl() {
        assertEquals("", WebViewActivity.normalize(null));
        assertEquals("", WebViewActivity.normalize("  "));
    }

    @Test
    public void mapsToyDeepLinkToOriginUrl() {
        assertEquals("https://m.bilibili.com/toy/x/index.html",
                WebViewActivity.toWebUrl(Uri.parse(
                        "bilibili://toy/detail/123?toy_origin_url=https%3A%2F%2Fm.bilibili.com%2Ftoy%2Fx%2Findex.html")));
    }

    @Test
    public void unknownDeepLinkHasNoWebUrl() {
        assertNull(WebViewActivity.toWebUrl(Uri.parse("bilibili://unknown/x")));
        assertNull(WebViewActivity.toWebUrl(Uri.parse("bilibili://root")));
    }
}
