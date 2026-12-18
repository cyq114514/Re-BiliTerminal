package com.RobinNotBad.BiliClient.util;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import org.junit.Test;

/** 日志/URL 统一脱敏的纯 JVM 单测（不依赖 Android）。 */
public class LogSanitizerTest {

    @Test
    public void masksKeyValueFormsIncludingCookieJsonAndEncoded() {
        String sess = "SESS" + "DATA";
        String jct = "bili_" + "jct";
        String raw = "GET https://api.example.bilibili.com/x?a=1&access_key=SECRET1&csrf=SECRET2&dm_img_list=NOISE"
                + " Cookie: " + sess + "=SECRET3; " + jct + "=SECRET4\n"
                + "Authorization: Bearer eyJhbGciOiJIUzI1NiJ9.token.signature\n"
                + "body={\"refresh_token\":\"SECRET5\",\"code\":0}\n"
                + "cookie2=" + sess + "=SECRET7; " + jct + "=SECRET8\n"
                + "data=access_key%3DSECRET6%26foo%3Dbar";
        String out = LogSanitizer.sanitize(raw);
        assertFalse(out, out.contains("SECRET1"));
        assertFalse(out, out.contains("SECRET2"));
        assertFalse(out, out.contains("SECRET3"));
        assertFalse(out, out.contains("SECRET4"));
        assertFalse(out, out.contains("SECRET5"));
        assertFalse(out, out.contains("SECRET6"));
        assertFalse(out, out.contains("eyJhbGciOiJIUzI1NiJ9"));
        assertFalse(out, out.contains("NOISE"));
        assertTrue(out, out.contains("access_key=***"));
        assertTrue(out, out.contains("csrf=***"));
        assertTrue(out, out.contains("cookie2=" + sess + "=***"));
        assertTrue(out, out.contains(jct + "=***"));
        assertTrue(out, out.contains("dm_img_list=…"));
        assertTrue(out, out.contains("\"refresh_token\":\"***\""));
        assertTrue(out, out.contains("access_key%3D***"));
        assertTrue(out, out.contains("\"code\":0"));
        assertTrue(out, out.contains("a=1"));
    }

    @Test
    public void masksUrlQueryAndUserInfoAndLimitsLength() {
        String url = "https://user:pass@api.example.bilibili.com/x/player/playurl?bvid=BV1xx&access_key=SECRET"
                + "&sign=SECRET2&dm_img_str=WBI&w_rid=SECRET3";
        String out = LogSanitizer.maskUrl(url);
        assertFalse(out.contains("SECRET"));
        assertFalse(out.contains("user:pass"));
        assertTrue(out.contains("access_key=***"));
        assertTrue(out.contains("sign=***"));
        assertTrue(out.contains("w_rid=***"));
        assertTrue(out.contains("dm_img_str=…"));
        assertTrue(out.contains("bvid=BV1xx"));
        assertTrue(out.contains("https://***@api.example.bilibili.com/x/player/playurl?"));

        StringBuilder huge = new StringBuilder("https://api.example.bilibili.com/x?q=");
        for (int i = 0; i < 2000; i++) huge.append('a');
        String capped = LogSanitizer.maskUrl(huge.toString());
        assertTrue(capped.length() <= LogSanitizer.MAX_URL_CHARS + 1);
        assertTrue(capped.endsWith("…"));
    }

    @Test
    public void plainTextFastPathIsUnchanged() {
        String plain = "页面加载完成，耗时 123ms，没有敏感参数";
        assertEquals(plain, LogSanitizer.sanitize(plain));
        assertEquals("", LogSanitizer.sanitize(null));
        assertEquals("https://api.example.bilibili.com/x/web-interface/view?bvid=BV1xx",
                LogSanitizer.maskUrl("https://api.example.bilibili.com/x/web-interface/view?bvid=BV1xx"));
    }

    @Test
    public void masksBarePhoneAndLegacyMaskSensitiveDataStillWorks() {
        assertFalse(LogSanitizer.sanitize("联系方式 13800138000").contains("13800138000"));
        String legacy = NetWorkUtil.maskSensitiveData("csrf=SECRET&access_key=SECRET2");
        assertFalse(legacy.contains("SECRET"));
        assertTrue(legacy.contains("csrf=***"));
    }

    @Test
    public void sensitiveHeaderNamesAreRecognized() {
        assertTrue(LogSanitizer.isSensitiveHeaderName("Set-Cookie"));
        assertTrue(LogSanitizer.isSensitiveHeaderName("authorization"));
        assertFalse(LogSanitizer.isSensitiveHeaderName("User-Agent"));
    }
}