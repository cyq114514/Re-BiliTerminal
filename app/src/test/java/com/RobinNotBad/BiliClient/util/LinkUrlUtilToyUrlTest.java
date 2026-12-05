package com.RobinNotBad.BiliClient.util;

import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.RobolectricTestRunner;

/**
 * Toy 地址判定：只有 B 站域名下的 {@code /toy/} 路径才走内置 WebView，
 * 其它站内页面（视频/专栏）仍走原来的原生跳转，外链仍交给系统。
 */
@RunWith(RobolectricTestRunner.class)
public class LinkUrlUtilToyUrlTest {

    @Test
    public void detectsToyUrls() {
        assertTrue(LinkUrlUtil.isToyUrl("https://m.bilibili.com/toy/shushu/index.html"));
        assertTrue(LinkUrlUtil.isToyUrl("https://m.bilibili.com/toy/abc"));
        assertTrue(LinkUrlUtil.isToyUrl("https://bilibili.com/toy/abc/index.html"));
        //无协议前缀 / // 开头，和 handleWebURL 的补全口径一致
        assertTrue(LinkUrlUtil.isToyUrl("m.bilibili.com/toy/abc/index.html"));
        assertTrue(LinkUrlUtil.isToyUrl("//m.bilibili.com/toy/abc/index.html"));
    }

    @Test
    public void rejectsNonToyUrls() {
        assertFalse(LinkUrlUtil.isToyUrl("https://m.bilibili.com/video/BV1xx411c7mD"));
        assertFalse(LinkUrlUtil.isToyUrl("https://m.bilibili.com/read/cv123"));
        assertFalse(LinkUrlUtil.isToyUrl("https://sub.bilibili.com/toy/abc"));
        //非 B 站域名即使路径撞上 /toy/ 也不能进内置 WebView（避免把登录 Cookie 带给第三方）
        assertFalse(LinkUrlUtil.isToyUrl("https://example.com/toy/abc"));
        assertFalse(LinkUrlUtil.isToyUrl("https://b23.example/xxxx"));
        assertFalse(LinkUrlUtil.isToyUrl(""));
        assertFalse(LinkUrlUtil.isToyUrl(null));
    }
}
