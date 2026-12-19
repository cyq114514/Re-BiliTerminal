package com.RobinNotBad.BiliClient.util;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertThrows;
import static org.junit.Assert.assertTrue;

import org.junit.After;
import org.junit.Before;
import org.junit.Test;

import java.io.IOException;
import java.util.concurrent.atomic.AtomicReference;

import okhttp3.MediaType;
import okhttp3.OkHttpClient;
import okhttp3.Protocol;
import okhttp3.Request;
import okhttp3.Response;
import okhttp3.ResponseBody;

/** HttpTraceInterceptor 的正常/失败/取消/关闭行为单测（纯 JVM，不访问外网）。 */
public class HttpTraceInterceptorTest {
    private boolean previous;

    @Before
    public void setUp() {
        previous = NetWorkUtil.HTTP_TRACE;
        NetWorkUtil.HTTP_TRACE = true;
        Logu.clearRing();
    }

    @After
    public void tearDown() {
        NetWorkUtil.HTTP_TRACE = previous;
        Logu.clearRing();
    }

    private static OkHttpClient clientWith(HttpTraceInterceptor interceptor, Terminal terminal) {
        return new OkHttpClient.Builder()
                .addInterceptor(interceptor)
                .addInterceptor(chain -> terminal.handle(chain.request()))
                .build();
    }

    private interface Terminal {
        Response handle(Request request) throws IOException;
    }

    private static Response response(Request request, int code, String type, String body) {
        return new Response.Builder().request(request).protocol(Protocol.HTTP_1_1)
                .code(code).message("fixture")
                .header("Content-Type", type)
                .body(ResponseBody.create(MediaType.parse(type), body)).build();
    }

    @Test
    public void recordsSuccessfulApiRequestWithMaskedUrlAndQuietSummary() throws Exception {
        OkHttpClient client = clientWith(new HttpTraceInterceptor(), request ->
                response(request, 200, "application/json", "{\"code\":0,\"access_key\":\"SECRET\",\"content\":\"synthetic-private-message\"}"));
        Request request = new Request.Builder()
                .url("https://api.example.bilibili.com/x/test?access_key=SECRET&bvid=BV1xx")
                .build();
        try (Response response = client.newCall(request).execute()) {
            assertEquals(200, response.code());
        }
        String logs = Logu.ringSnapshot();
        assertTrue(logs, logs.contains("HTTP type=API"));
        assertTrue(logs, logs.contains("status=200"));
        assertTrue(logs, logs.contains("GET"));
        assertFalse(logs, logs.contains("access_key"));
        assertFalse(logs, logs.contains("BV1xx"));
        assertFalse(logs, logs.contains("SECRET"));
        assertFalse(logs, logs.contains("body="));
        assertFalse(logs, logs.contains("synthetic-private-message"));
        assertTrue(logs, logs.contains("time="));
        assertTrue(logs, logs.contains("dns=n/a"));
        assertTrue(logs, logs.contains("redirects=n/a"));
    }

    @Test
    public void recordsFailedRequestAndRethrowsSameException() {
        IOException failure = new IOException("connection refused to https://api.example.bilibili.com/x?access_key=SECRET");
        OkHttpClient client = clientWith(new HttpTraceInterceptor(), request -> {
            throw failure;
        });
        Request request = new Request.Builder().url("https://api.example.bilibili.com/x?access_key=SECRET").build();
        IOException thrown = assertThrows(IOException.class, () -> client.newCall(request).execute());
        assertEquals(failure, thrown);
        String logs = Logu.ringSnapshot();
        assertTrue(logs, logs.contains("status=ERR"));
        assertTrue(logs, logs.contains("err=IOException"));
        assertFalse(logs, logs.contains("SECRET"));
    }

    @Test
    public void recordsCanceledRequest() {
        OkHttpClient client = clientWith(new HttpTraceInterceptor(), request -> {
            throw new IOException("Canceled");
        });
        Request request = new Request.Builder().url("https://api.example.bilibili.com/x").build();
        assertThrows(IOException.class, () -> client.newCall(request).execute());
        assertTrue(Logu.ringSnapshot().contains("status=CANCELED"));
    }

    @Test
    public void records302WithoutConsumingBody() throws Exception {
        OkHttpClient client = clientWith(new HttpTraceInterceptor(), request ->
                response(request, 302, "text/html", "<html>redirect</html>"));
        Request request = new Request.Builder().url("https://api.example.bilibili.com/x/redirect?csrf=SECRET").build();
        AtomicReference<String> body = new AtomicReference<>();
        try (Response response = client.newCall(request).execute()) {
            assertEquals(302, response.code());
            body.set(response.body().string());
        }
        assertEquals("<html>redirect</html>", body.get());
        String logs = Logu.ringSnapshot();
        assertTrue(logs, logs.contains("status=302"));
        assertFalse(logs, logs.contains("csrf"));
        assertFalse(logs, logs.contains("SECRET"));
    }

    @Test
    public void mediaRequestNeverGetsBodySummaryAndBodyRemainsReadable() throws Exception {
        OkHttpClient client = clientWith(new HttpTraceInterceptor(), request ->
                response(request, 206, "application/octet-stream", "MEDIABYTES-0234"));
        Request request = new Request.Builder()
                .url("https://upos-sz-mirrorakam.akamaized.net/a.m4s?upsig=SECRET&uparams=SECRET2")
                .tag(HttpTrace.Mark.class, new HttpTrace.Mark(HttpTrace.TYPE_VIDEO))
                .build();
        AtomicReference<String> body = new AtomicReference<>();
        try (Response response = client.newCall(request).execute()) {
            body.set(response.body().string());
        }
        assertEquals("MEDIABYTES-0234", body.get());
        String logs = Logu.ringSnapshot();
        assertTrue(logs, logs.contains("type=VIDEO_FETCH"));
        assertTrue(logs, logs.contains("status=206"));
        assertFalse(logs, logs.contains("body="));
        assertFalse(logs, logs.contains("SECRET"));
    }

    @Test
    public void switchOffIsNoOpAndResponseBodyUntouched() throws Exception {
        NetWorkUtil.HTTP_TRACE = false;
        OkHttpClient client = clientWith(new HttpTraceInterceptor(), request ->
                response(request, 200, "application/json", "{\"ok\":true}"));
        Request request = new Request.Builder().url("https://api.example.bilibili.com/x?access_key=SECRET").build();
        try (Response response = client.newCall(request).execute()) {
            assertEquals("{\"ok\":true}", response.body().string());
        }
        assertEquals("", Logu.ringSnapshot());
        assertNull(request.tag(HttpTrace.Attempt.class));
    }
}