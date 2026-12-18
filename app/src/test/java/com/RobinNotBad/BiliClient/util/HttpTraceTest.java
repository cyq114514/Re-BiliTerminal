package com.RobinNotBad.BiliClient.util;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertSame;
import static org.junit.Assert.assertTrue;

import org.junit.Test;

import java.io.IOException;

import okhttp3.MediaType;
import okhttp3.Protocol;
import okhttp3.Request;
import okhttp3.Response;
import okhttp3.ResponseBody;

/** HTTP 追踪格式/分类/摘要/重定向记录的纯 JVM 单测。 */
public class HttpTraceTest {

    @Test
    public void classifiesRequestTypes() {
        assertEquals(HttpTrace.TYPE_API, HttpTrace.classifyUrl("https://api.example.bilibili.com/x/web-interface/view"));
        assertEquals(HttpTrace.TYPE_CDN, HttpTrace.classifyUrl("https://upos-sz-mirrorakam.akamaized.net/a.m4s"));
        assertEquals(HttpTrace.TYPE_CDN, HttpTrace.classifyUrl("https://i0.hdslb.com/a.jpg"));
        assertEquals(HttpTrace.TYPE_OTHER, HttpTrace.classifyUrl("https://example.org/a"));
        Request marked = new Request.Builder().url("https://example.org/a")
                .tag(HttpTrace.Mark.class, new HttpTrace.Mark(HttpTrace.TYPE_THIRD_PARTY)).build();
        assertEquals(HttpTrace.TYPE_THIRD_PARTY, HttpTrace.classifyRequest(marked));
    }

    @Test
    public void formatLineContainsMaskedUrlStatusTimingAndRedirectChain() {
        HttpTrace.Attempt attempt = new HttpTrace.Attempt("t1", HttpTrace.TYPE_API, 2);
        Request request = new Request.Builder()
                .url("https://api.example.bilibili.com/x?a=1&access_key=SECRET&dm_img_list=NOISE")
                .tag(HttpTrace.Attempt.class, attempt).build();
        attempt.setStatus(200);
        attempt.dnsEnd();
        attempt.addRedirect(302,
                "https://api.example.bilibili.com/x?access_key=SECRET&bili_" + "jct=SECRET2",
                true, "https://api.example.bilibili.com/y?csrf=SECRET3");
        Response response = new Response.Builder().request(request).protocol(Protocol.HTTP_1_1)
                .code(200).message("OK").body(ResponseBody.create(MediaType.parse("application/json"), "{}"))
                .build();
        String line = HttpTrace.formatLine(attempt, request, response, null, 123L, "{\"code\":0}");
        assertTrue(line, line.contains("HTTP type=API id=t1 #2 GET"));
        assertTrue(line, line.contains("https://api.example.bilibili.com/x?a=1&access_key=***&dm_img_list=…"));
        assertTrue(line, line.contains("-> status=200 time=123ms"));
        assertTrue(line, line.contains("redirects=1 chain=[302->"));
        assertFalse(line, line.contains("SECRET"));
        assertFalse(line, line.contains("NOISE"));
        assertTrue(line, line.contains("body=\"{\"code\":0}\""));
    }

    @Test
    public void canceledAndFailedRequestsAreDistinguished() {
        HttpTrace.Attempt attempt = new HttpTrace.Attempt("t2", HttpTrace.TYPE_API, 1);
        Request request = new Request.Builder().url("https://api.example.bilibili.com/x").tag(HttpTrace.Attempt.class, attempt).build();
        String canceled = HttpTrace.formatLine(attempt, request, null, new IOException("Canceled"), 8L, null);
        assertTrue(canceled, canceled.contains("status=CANCELED"));
        assertTrue(canceled, canceled.contains("err=IOException"));

        HttpTrace.Attempt other = new HttpTrace.Attempt("t3", HttpTrace.TYPE_API, 1);
        String failed = HttpTrace.formatLine(other, request.newBuilder().tag(HttpTrace.Attempt.class, other).build(),
                null, new IllegalArgumentException("boom"), 3L, null);
        assertTrue(failed, failed.contains("status=ERR"));
        assertTrue(failed, failed.contains("err=IllegalArgumentException"));
    }

    @Test
    public void responseSummaryIsLimitedAndSkipsMedia() throws Exception {
        Request api = new Request.Builder().url("https://api.example.bilibili.com/x").build();
        StringBuilder body = new StringBuilder("{\"access_key\":\"SECRET\",\"v\":\"");
        for (int i = 0; i < 2000; i++) body.append('x');
        body.append("\"}");
        Response json = new Response.Builder().request(api).protocol(Protocol.HTTP_1_1).code(200).message("OK")
                .header("Content-Type", "application/json")
                .body(ResponseBody.create(MediaType.parse("application/json"), body.toString())).build();
        String summary = HttpTrace.bodySummary(json, HttpTrace.TYPE_API);
        assertNotNull(summary);
        assertFalse(summary, summary.contains("SECRET"));
        assertTrue(summary.length() <= 402);
        assertTrue(summary.contains("access_key"));

        Response media = new Response.Builder().request(api).protocol(Protocol.HTTP_1_1).code(200).message("OK")
                .header("Content-Type", "video/mp4")
                .body(ResponseBody.create(MediaType.parse("video/mp4"), "MEDIABYTES")).build();
        assertNull(HttpTrace.bodySummary(media, HttpTrace.TYPE_API));
        assertNull(HttpTrace.bodySummary(media, HttpTrace.TYPE_VIDEO));
        assertNull(HttpTrace.bodySummary(json, HttpTrace.TYPE_VIDEO));
        assertNull(HttpTrace.bodySummary(json, HttpTrace.TYPE_DASH));
        assertNull(HttpTrace.bodySummary(json, HttpTrace.TYPE_CDN));
    }

    @Test
    public void switchOffDoesNotWrapOrTagRequests() {
        boolean previous = NetWorkUtil.HTTP_TRACE;
        try {
            NetWorkUtil.HTTP_TRACE = false;
            Request request = new Request.Builder().url("https://api.example.bilibili.com/x").build();
            assertSame(request, HttpTrace.wrapAttempt(request, 1));
            Request.Builder builder = new Request.Builder().url("https://api.example.bilibili.com/x");
            HttpTrace.tagRequest(builder, HttpTrace.TYPE_API);
            Request built = builder.build();
            assertNull(built.tag(HttpTrace.Chain.class));
            assertNull(built.tag(HttpTrace.Mark.class));
            assertNull(HttpTrace.newChainIfEnabled());

            NetWorkUtil.HTTP_TRACE = true;
            assertNotNull(HttpTrace.newChainIfEnabled());
        } finally {
            NetWorkUtil.HTTP_TRACE = previous;
        }
    }
}