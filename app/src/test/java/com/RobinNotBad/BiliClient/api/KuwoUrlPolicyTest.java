package com.RobinNotBad.BiliClient.api;

import static org.junit.Assert.*;

import org.junit.Test;

import okhttp3.HttpUrl;

public class KuwoUrlPolicyTest {
    @Test public void downloadUrlRequiresHttpsUpgradeAndPublicCdnHostOn443() {
        assertEquals("https://cdn.kuwo.cn/a.mp3",
                KuwoApi.safeStreamUrl("http://cdn.kuwo.cn/a.mp3").toString());
        assertNull(KuwoApi.safeStreamUrl("https://127.0.0.1/a.mp3"));
        assertNull(KuwoApi.safeStreamUrl("http://127.0.0.1/a.mp3"));
        assertNull(KuwoApi.safeStreamUrl("https://localhost/a.mp3"));
        assertNull(KuwoApi.safeStreamUrl("https://192.168.1.5/a.mp3"));
        assertNull(KuwoApi.safeStreamUrl("https://10.0.0.2/a.mp3"));
        assertNull(KuwoApi.safeStreamUrl("https://172.20.1.1/a.mp3"));
        assertNotNull(KuwoApi.safeStreamUrl("https://172.32.0.1/a.mp3"));
        assertNull(KuwoApi.safeStreamUrl("https://169.254.169.254/latest/meta-data"));
        assertNull(KuwoApi.safeStreamUrl("https://0.0.0.0/a.mp3"));
        assertNull(KuwoApi.safeStreamUrl("https://cdn.kuwo.cn:8080/a.mp3"));
        assertNull(KuwoApi.safeStreamUrl("ftp://cdn.kuwo.cn/a.mp3"));
        assertNull(KuwoApi.safeStreamUrl("file:///sdcard/a.mp3"));
        assertNull(KuwoApi.safeStreamUrl("https://intranet/a.mp3"));
    }

    @Test public void redirectPolicyBlocksDowngradeCrossDomainPublicSuffixAndPrivateTargets() {
        HttpUrl origin = HttpUrl.parse("https://cdn1.kuwo.cn/a/song.mp3");
        assertNotNull(KuwoApi.safeStreamRedirect(origin, "https://cdn2.kuwo.cn/a/next.mp3"));
        assertNotNull(KuwoApi.safeStreamRedirect(origin, "/relative.mp3"));
        assertNull(KuwoApi.safeStreamRedirect(origin, "http://cdn1.kuwo.cn/a.mp3"));
        assertNull(KuwoApi.safeStreamRedirect(origin, "//cdn2.kuwo.cn:80/a.mp3"));
        assertNull(KuwoApi.safeStreamRedirect(origin, "https://evil.example/a.mp3"));
        assertNull(KuwoApi.safeStreamRedirect(origin, "https://kuwo.cn.evil.com/a.mp3"));
        assertNull(KuwoApi.safeStreamRedirect(origin, "https://evilkuwo.cn/a.mp3"));
        assertNull(KuwoApi.safeStreamRedirect(origin, "https://127.0.0.1/a.mp3"));

        // 多段公共后缀不能被当成可信任根域：a.cdn.co.uk 不能跳到无关的 evil.co.uk
        HttpUrl ukOrigin = HttpUrl.parse("https://a.cdn.co.uk/song.mp3");
        assertNull(KuwoApi.safeStreamRedirect(ukOrigin, "https://evil.co.uk/x.mp3"));
        assertNull(KuwoApi.safeStreamRedirect(ukOrigin, "https://co.uk/x.mp3"));
        assertNotNull(KuwoApi.safeStreamRedirect(ukOrigin, "https://b.cdn.co.uk/x.mp3"));
        assertNotNull(KuwoApi.safeStreamRedirect(ukOrigin, "https://cdn.co.uk/x.mp3"));

        assertTrue(KuwoApi.isSafePublicCdnHost("public-cdn.example.com"));
        assertFalse(KuwoApi.isSafePublicCdnHost("100.64.0.1"));
        assertFalse(KuwoApi.isSafePublicCdnHost("172.16.0.1"));
        assertTrue(KuwoApi.isSafePublicCdnHost("172.15.255.254"));
    }
}
