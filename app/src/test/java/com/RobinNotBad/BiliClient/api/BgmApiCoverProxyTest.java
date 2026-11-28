package com.RobinNotBad.BiliClient.api;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertTrue;

import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.RobolectricTestRunner;

/**
 * 封面地址 → 反代图片路由的映射契约。
 *
 * <p>2026-11-29 真机取证：wsrv.nl 在部分国内移动网络被 TLS reset / 403，
 * 封面下载两次都失败（size=0）；而反代 {@code /rbp/lain/…} 同网 200 + image/jpeg。
 * 所以缓存封面必须先能把这些地址正确改写成反代地址。
 */
@RunWith(RobolectricTestRunner.class)
public class BgmApiCoverProxyTest {

    private static final String PROXY = "https://bangumi.moe.zsapp.asia:8443/rbp";

    @Test
    public void wsrvUrlUnwrapsToProxy() {
        assertEquals(PROXY + "/lain/pic/cover/l/0f/a4/282372_pqp0S.jpg",
                BgmApi.coverProxyUrl("https://wsrv.nl/?url=lain.bgm.tv/pic/cover/l/0f/a4/282372_pqp0S.jpg"));
    }

    @Test
    public void wsrvWidthParamsAreDropped() {
        assertEquals(PROXY + "/lain/pic/cover/l/0f/a4/282372_pqp0S.jpg",
                BgmApi.coverProxyUrl(
                        "https://wsrv.nl/?url=lain.bgm.tv/pic/cover/l/0f/a4/282372_pqp0S.jpg"
                                + "&w=512&output=webp&q=88"));
    }

    @Test
    public void wsrvEncodedInnerUrlUnwraps() {
        assertEquals(PROXY + "/lain/pic/cover/l/0f/a4/282372_pqp0S.jpg",
                BgmApi.coverProxyUrl(
                        "https://wsrv.nl/?url=https%3A%2F%2Flain.bgm.tv%2Fpic%2Fcover%2Fl"
                                + "%2F0f%2Fa4%2F282372_pqp0S.jpg"));
    }

    @Test
    public void lainDirectMapsToProxy() {
        assertEquals(PROXY + "/lain/pic/cover/l/e2/e7/328609_2EHLJ.jpg",
                BgmApi.coverProxyUrl("https://lain.bgm.tv/pic/cover/l/e2/e7/328609_2EHLJ.jpg"));
        //http 也要升 https 后再映射（明文图床同样可能被劫持）
        assertEquals(PROXY + "/lain/pic/cover/l/e2/e7/328609_2EHLJ.jpg",
                BgmApi.coverProxyUrl("http://lain.bgm.tv/pic/cover/l/e2/e7/328609_2EHLJ.jpg"));
    }

    @Test
    public void apiImageEndpointKeepsPathAndQuery() {
        assertEquals(PROXY + "/v0/subjects/282372/image?type=large",
                BgmApi.coverProxyUrl("https://api.bgm.tv/v0/subjects/282372/image?type=large"));
    }

    @Test
    public void alreadyProxyUrlIsIdempotent() {
        String already = PROXY + "/lain/pic/cover/l/0f/a4/282372_pqp0S.jpg";
        assertEquals(already, BgmApi.coverProxyUrl(already));
    }

    @Test
    public void thirdPartySourceCoverIsNotRewritten() {
        assertEquals("", BgmApi.coverProxyUrl("https://img.example.com/cover/1.jpg"));
        assertEquals("", BgmApi.coverProxyUrl("https://c1.ddbbffcdn.com/pic/1.jpg"));
    }

    @Test
    public void invalidInputsReturnEmpty() {
        assertEquals("", BgmApi.coverProxyUrl(null));
        assertEquals("", BgmApi.coverProxyUrl(""));
        assertEquals("", BgmApi.coverProxyUrl("not a url"));
        assertEquals("", BgmApi.coverProxyUrl("https://wsrv.nl/?w=512"));
    }

    @Test
    public void proxyUrlUsesHttpsAndServicePort() {
        String url = BgmApi.coverProxyUrl("https://lain.bgm.tv/pic/cover/l/0f/a4/1.jpg");
        assertTrue(url.startsWith("https://"));
        assertTrue(url.contains(":8443/"));
    }
}