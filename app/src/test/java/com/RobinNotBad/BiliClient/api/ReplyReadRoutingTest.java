package com.RobinNotBad.BiliClient.api;

import static org.junit.Assert.*;

import android.app.Application;
import android.content.Context;
import android.content.SharedPreferences;
import androidx.test.core.app.ApplicationProvider;

import com.RobinNotBad.BiliClient.model.Reply;
import com.RobinNotBad.BiliClient.util.NetWorkUtil;
import com.RobinNotBad.BiliClient.util.SharedPreferencesUtil;

import org.junit.After;
import org.junit.Before;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.json.JSONObject;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.annotation.Config;

import java.io.IOException;
import java.lang.reflect.Field;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.concurrent.atomic.AtomicReference;

import okhttp3.MediaType;
import okhttp3.OkHttpClient;
import okhttp3.Protocol;
import okhttp3.Request;
import okhttp3.Response;
import okhttp3.ResponseBody;

/** Actual HTTP request path, using only an in-process interceptor and fake session data. */
@RunWith(RobolectricTestRunner.class)
@Config(sdk = 33, application = Application.class)
public class ReplyReadRoutingTest {
    private static final String SIGNED = "/x/v2/reply/wbi/main";
    private static final String PLAIN = "/x/v2/reply/main";
    private static final String ROW = "{\"rpid\":11,\"oid\":42,\"content\":{\"message\":\"fixture\"}}";
    private static final String INCOMPATIBLE = "{\"code\":0,\"data\":{\"replies\":[" + ROW + "]}}";
    private static final String HTML = "<!DOCTYPE html><html>fixture</html>";
    private final List<String> paths = new ArrayList<>();
    private final List<String> offsets = new ArrayList<>();
    private AtomicReference<OkHttpClient> clients;
    private OkHttpClient originalClient;
    private SharedPreferences originalPrefs;
    private ArrayList<String> originalHeaders;
    private SharedPreferences prefs;

    @Before @SuppressWarnings("unchecked")
    public void setUp() throws Exception {
        Field instance = NetWorkUtil.class.getDeclaredField("INSTANCE");
        instance.setAccessible(true);
        clients = (AtomicReference<OkHttpClient>) instance.get(null);
        originalClient = clients.get();
        originalPrefs = SharedPreferencesUtil.sharedPreferences;
        originalHeaders = NetWorkUtil.webHeaders;
        Context ctx = ApplicationProvider.getApplicationContext();
        prefs = ctx.getSharedPreferences("reply-read-routing", Context.MODE_PRIVATE);
        prefs.edit().clear().putString("wbi_mixin_key", "0123456789abcdef0123456789abcdef")
                .putLong("last_wbi_time", System.currentTimeMillis()).commit();
        SharedPreferencesUtil.sharedPreferences = prefs;
        NetWorkUtil.webHeaders = new ArrayList<>(Arrays.asList("Cookie", "fixture=only", "User-Agent", "fixture"));
    }

    @After public void tearDown() {
        if (clients != null) clients.set(originalClient);
        SharedPreferencesUtil.sharedPreferences = originalPrefs;
        NetWorkUtil.webHeaders = originalHeaders;
    }

    private interface Fixture { Response reply(Request request, int call) throws IOException; }

    private void fixture(Fixture fixture) {
        paths.clear();
        offsets.clear();
        clients.set(new OkHttpClient.Builder().addInterceptor(chain -> {
            Request r = chain.request();
            assertEquals("GET", r.method());
            assertEquals("api.bilibili.com", r.url().host());
            assertEquals("fixture=only", r.header("Cookie"));
            String path = r.url().encodedPath();
            assertTrue("no new/legacy endpoint is allowed", SIGNED.equals(path) || PLAIN.equals(path));
            paths.add(path);
            try {
                offsets.add(new JSONObject(r.url().queryParameter("pagination_str")).getString("offset"));
            } catch (Exception e) {
                throw new AssertionError("malformed cursor request", e);
            }
            return fixture.reply(r, paths.size());
        }).build());
    }

    private static Response response(Request request, int status, String body) {
        return new Response.Builder().request(request).protocol(Protocol.HTTP_1_1).code(status)
                .message("local fixture").body(ResponseBody.create(MediaType.parse("application/json"), body)).build();
    }
    private static String page(String total, String next, String rows) {
        return "{\"code\":0,\"data\":{\"cursor\":{" + total + "\"is_begin\":true,\"is_end\":" + next.isEmpty()
                + ",\"pagination_reply\":{\"next_offset\":\"" + next + "\"}},\"replies\":[" + rows + "]}}";
    }

    private static ReplyApi.ReplyResult read(String offset, List<Reply> out) {
        return ReplyApi.getRepliesLazyWithRetry(42, 0, offset, 1, 3, out);
    }

    @Test public void businessDenialsAreNeverRetriedOrReplacedByAnotherEndpoint() {
        for (int code : new int[]{-101, -404, -403, -352, -412, 12002, 12014, 12045, 12345}) {
            fixture((request, call) -> response(request, 200, "{\"code\":" + code + ",\"message\":\"fixture denial\"}"));
            List<Reply> rows = new ArrayList<>();
            ReplyApi.ReplyResult result = read("", rows);
            assertEquals(ReplyApi.ReplyResult.STATUS_API_ERROR, result.status);
            assertEquals(code, result.apiCode);
            assertEquals(Arrays.asList(SIGNED), paths);
            assertTrue(rows.isEmpty());
        }
    }

    @Test public void httpDenialsAndHtmlSoftDenialsNeverProbeAnotherEndpoint() {
        for (int status : new int[]{401, 403, 412, 429}) {
            fixture((request, call) -> response(request, status, HTML));
            ReplyApi.ReplyResult result = read("", new ArrayList<>());
            assertEquals(status, result.apiCode);
            assertEquals(ReplyApi.ReplyResult.STATUS_API_ERROR, result.status);
            assertEquals(Arrays.asList(SIGNED), paths);
        }
        fixture((request, call) -> response(request, 412, "{\"code\":-412}"));
        assertEquals(-412, read("", new ArrayList<>()).apiCode);
        assertEquals(Arrays.asList(SIGNED), paths);
        fixture((request, call) -> response(request, 200, HTML));
        assertEquals(ReplyApi.ReplyResult.STATUS_NET_ERROR, read("", new ArrayList<>()).status);
        assertEquals(Arrays.asList(SIGNED), paths);
    }

    @Test public void normalAndEmptyPagesKeepPlatformVisibilityAndCountSemantics() {
        fixture((request, call) -> response(request, 200, page("\"all_count\":104,", "next", ROW)));
        List<Reply> out = new ArrayList<>();
        ReplyApi.ReplyResult first = read("", out);
        assertEquals(104, first.allCount);
        assertEquals(1, out.size());
        assertEquals(11L, out.get(0).rpid);
        assertFalse(first.isEnd());
        assertEquals(Arrays.asList(SIGNED), paths);
        fixture((request, call) -> response(request, 200, page("", "", "")));
        ReplyApi.ReplyResult unknown = read("", new ArrayList<>());
        assertTrue(unknown.isEnd());
        assertEquals(-1, unknown.allCount);
        assertEquals(Arrays.asList(SIGNED), paths);
        fixture((request, call) -> response(request, 200, page("\"all_count\":0,", "", "")));
        assertEquals(0, read("", new ArrayList<>()).allCount);
        assertEquals(Arrays.asList(SIGNED), paths);
    }

    @Test public void signedContinuationKeepsTheOriginalOpaqueServerCursor() {
        fixture((request, call) -> response(request, 200,
                call == 1 ? page("\"all_count\":2,", "plain:server", ROW)
                        : page("\"all_count\":2,", "", ROW.replace("11", "12"))));
        ReplyApi.ReplyResult first = read("", new ArrayList<>());
        List<Reply> second = new ArrayList<>();
        assertTrue(read(first.nextOffset, second).isEnd());
        assertEquals(12L, second.get(0).rpid);
        assertEquals(Arrays.asList(SIGNED, SIGNED), paths);
        assertEquals(Arrays.asList("", "plain:server"), offsets);
    }

    @Test public void malformedOrUnidentifiedRowsAreNotEvidenceForAnUnsignedFallback() {
        for (String row : Arrays.asList("{}", "{\"rpid\":11}", "{\"rpid\":11,\"content\":{}}",
                "{\"rpid\":0,\"content\":{\"message\":\"fixture\"}}",
                "{\"rpid\":1.5,\"content\":{\"message\":\"fixture\"}}",
                "{\"rpid\":11,\"content\":{\"message\":\"\"}}",
                "{\"rpid\":11,\"content\":{\"message\":\" \",\"pictures\":[{}]}}",
                "{\"content\":{\"message\":\"fixture\"}}")) {
            fixture((request, call) -> response(request, 200,
                    "{\"code\":0,\"data\":{\"replies\":[" + row + "]}}"));
            List<Reply> replies = new ArrayList<>();
            assertEquals(ReplyApi.ReplyResult.STATUS_NET_ERROR, read("", replies).status);
            assertTrue(replies.isEmpty());
            assertEquals("not a confirmed readable comment", Arrays.asList(SIGNED), paths);
        }
    }

    @Test public void malformedSuccessCodesCannotEnableAnAlternateRead() {
        for (String code : Arrays.asList("0.25", "true", "{}", "null", "\"not-a-code\"")) {
            String broken = "{\"code\":" + code + ",\"data\":{\"replies\":[" + ROW + "]}}";
            fixture((request, call) -> response(request, 200, broken));
            List<Reply> rows = new ArrayList<>();
            assertEquals(ReplyApi.ReplyResult.STATUS_NET_ERROR, read("", rows).status);
            assertTrue(rows.isEmpty());
            assertEquals(Arrays.asList(SIGNED), paths);
        }
    }

    @Test public void onlyIncompatibleSuccessfulFirstPageCanUseExistingUnsignedRoute() {
        fixture((request, call) -> {
            if (call == 1) return response(request, 200, INCOMPATIBLE);
            if (call == 2) return response(request, 200, page("\"all_count\":104,", "cursor-second", ROW));
            return response(request, 200, page("\"all_count\":104,", "", ROW.replace("11", "12")));
        });
        List<Reply> firstRows = new ArrayList<>();
        ReplyApi.ReplyResult first = read("", firstRows);
        assertEquals(1, firstRows.size()); // no partial primary response survives
        assertEquals(11L, firstRows.get(0).rpid);
        assertEquals(Arrays.asList(SIGNED, PLAIN), paths);
        List<Reply> secondRows = new ArrayList<>();
        ReplyApi.ReplyResult second = read(first.nextOffset, secondRows);
        assertTrue(second.isEnd());
        assertEquals(12L, secondRows.get(0).rpid);
        assertEquals(Arrays.asList(SIGNED, PLAIN, PLAIN), paths);
        assertEquals(Arrays.asList("", "", "cursor-second"), offsets);
    }

    @Test public void continuationAndSeekNeverRestartAtPageOne() {
        fixture((request, call) -> response(request, 200, INCOMPATIBLE));
        assertFalse(read("cursor-next", new ArrayList<>()).isSuccess());
        assertEquals(Arrays.asList(SIGNED), paths);
        assertEquals(Arrays.asList("cursor-next"), offsets);
        paths.clear(); offsets.clear();
        assertFalse(ReplyApi.getRepliesLazyWithRetry(42, 11, "", 1, 3, new ArrayList<>()).isSuccess());
        assertEquals(Arrays.asList(SIGNED), paths);
    }

    @Test public void fallbackDenialPreservedAndNotRetried() {
        fixture((request, call) -> call == 1 ? response(request, 200, INCOMPATIBLE)
                : response(request, 200, "{\"code\":12002}"));
        ReplyApi.ReplyResult result = read("", new ArrayList<>());
        assertEquals(12002, result.apiCode);
        assertEquals(ReplyApi.ReplyResult.STATUS_API_ERROR, result.status);
        assertEquals(Arrays.asList(SIGNED, PLAIN), paths);
    }

    @Test public void noMorePinnedRowsDoesNotTriggerAnotherEndpoint() {
        fixture((request, call) -> response(request, 200, page("\"all_count\":1,", "", ROW)));
        List<Reply> top = new ArrayList<>();
        ReplyApi.fillTopReplies(42, 1, 3, top);
        assertTrue(top.isEmpty());
        assertEquals(Arrays.asList(SIGNED), paths);
        fixture((request, call) -> response(request, 200, "{\"code\":-101}"));
        ReplyApi.fillTopReplies(42, 1, 3, top);
        assertTrue(top.isEmpty());
        assertEquals(Arrays.asList(SIGNED), paths);
    }

    @Test public void transportRetryRetainsExactContinuationAndIsBounded() {
        fixture((request, call) -> response(request, 503, HTML));
        ReplyApi.ReplyResult result = read("cursor-next", new ArrayList<>());
        assertFalse(result.isSuccess());
        assertEquals(Arrays.asList(SIGNED, SIGNED), paths);
        assertEquals(Arrays.asList("cursor-next", "cursor-next"), offsets);
    }
}
