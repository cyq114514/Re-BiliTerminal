package com.RobinNotBad.BiliClient.api;

import com.RobinNotBad.BiliClient.model.HiwearAnnouncement;
import java.io.IOException;
import java.util.concurrent.atomic.AtomicInteger;
import okhttp3.CookieJar;
import okhttp3.MediaType;
import okhttp3.OkHttpClient;
import okhttp3.Protocol;
import okhttp3.Response;
import okhttp3.ResponseBody;
import okio.Buffer;
import org.json.JSONArray;
import org.json.JSONObject;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.RobolectricTestRunner;
import static org.junit.Assert.*;

/** All synthetic responses are completed in-process, with zero network sockets. */
@RunWith(RobolectricTestRunner.class)
public class HiwearAnnouncementReadOnlyTest {
    private static final MediaType JSON = MediaType.parse("application/json");

    private static JSONObject post(int id, String author, String content) throws Exception {
        return new JSONObject().put("id", id).put("authorName", author).put("timestamp", id)
                .put("position", id).put("content", content);
    }

    private static String page(int total, JSONObject... posts) throws Exception {
        JSONArray array = new JSONArray();
        for (JSONObject post : posts) array.put(post);
        return new JSONObject().put("result", true).put("totalPostNum", total)
                .put("posts", array).toString();
    }

    @Test public void anonymousReadAuthorFormatOrderAndBoundedTail() throws Exception {
        String valid = "【公告】公开测试\n【公告状态】有效\n[b]正文[/b]\n公告编号：TEST-1";
        String meta = page(300, post(1, "Qcumber100", valid));
        String actual = page(300, post(299, "Qcumber100", valid),
                post(300, "你滴勋宗", valid.replace("测试", "最新")),
                post(298, "unlisted", valid),
                post(297, "Qcumber100", "普通讨论"),
                post(296, "Qcumber100", valid).put("isDeleted", true));
        AtomicInteger count = new AtomicInteger();
        OkHttpClient real = HiwearAnnouncementApi.anonymousClientBuilder().addInterceptor(chain -> {
            int n = count.getAndIncrement();
            assertEquals(HiwearAnnouncementApi.ENDPOINT, chain.request().url().toString());
            assertEquals("POST", chain.request().method());
            assertNull(chain.request().header("Cookie"));
            assertNull(chain.request().header("Authorization"));
            Buffer request = new Buffer();
            chain.request().body().writeTo(request);
            try {
                JSONObject payload = new JSONObject(request.readUtf8());
                assertEquals("getThread", payload.getString("method"));
                JSONObject args = payload.getJSONObject("params");
                int end = n == 0 ? 1 : 320 - n * 20;
                assertEquals(end, args.getInt("lastNum"));
                assertEquals(n == 0 ? 1 : end - 19, args.getInt("startNum"));
                assertEquals(3, args.length());
            } catch (Exception e) {
                throw new IOException(e);
            }
            return new Response.Builder().protocol(Protocol.HTTP_1_1).request(chain.request())
                    .code(200).message("fixture").body(ResponseBody.create(JSON, n == 0 ? meta : actual)).build();
        }).build();
        assertSame(CookieJar.NO_COOKIES, real.cookieJar());
        assertFalse(real.followRedirects());
        assertFalse(real.followSslRedirects());
        assertFalse(real.retryOnConnectionFailure());
        HiwearAnnouncementApi.Result result = HiwearAnnouncementApi.fetch(real,
                new HiwearAnnouncementApi.Cancellation());
        assertEquals(4, count.get());
        assertTrue(result.limited);
        assertEquals(2, result.announcements.size());
        assertEquals(300L, result.announcements.get(0).postId);
        HiwearAnnouncement older = result.announcements.get(1);
        assertEquals(299L, older.postId);
        assertTrue(older.toDetailText().contains("正文"));
        assertFalse(older.toDetailText().contains("[b]"));
    }

    @Test public void deniedHttpAndRedirectDoNotRetryOrFollow() throws Exception {
        for (int status : new int[]{302, 401, 403, 412, 429, 503}) {
            AtomicInteger calls = new AtomicInteger();
            OkHttpClient fixture = HiwearAnnouncementApi.anonymousClientBuilder().addInterceptor(chain -> {
                calls.incrementAndGet();
                return new Response.Builder().protocol(Protocol.HTTP_1_1).request(chain.request())
                        .header("Location", "https://fixture.invalid/redirect")
                        .code(status).message("fixture").body(ResponseBody.create(JSON, "{}")).build();
            }).build();
            try {
                HiwearAnnouncementApi.fetch(fixture, new HiwearAnnouncementApi.Cancellation());
                fail("explicit refusal/redirect must fail");
            } catch (IOException expected) {
                assertEquals(1, calls.get());
            }
        }
    }

    @Test public void malformedAndBusinessRefusalsAreNotEmptySuccess() throws Exception {
        for (String text : new String[]{"<!DOCTYPE html>", "{}", "{\"result\":false}", "{\"result\":true,\"totalPostNum\":0}"}) {
            AtomicInteger calls = new AtomicInteger();
            OkHttpClient fixture = HiwearAnnouncementApi.anonymousClientBuilder().addInterceptor(chain -> {
                calls.incrementAndGet();
                return new Response.Builder().protocol(Protocol.HTTP_1_1).request(chain.request())
                        .code(200).message("fixture").body(ResponseBody.create(JSON, text)).build();
            }).build();
            try {
                HiwearAnnouncementApi.fetch(fixture, new HiwearAnnouncementApi.Cancellation());
                fail("invalid response must fail");
            } catch (IOException | org.json.JSONException expected) {
                assertEquals(1, calls.get());
            }
        }
    }

    @Test public void capsKnownAndUnknownLengthResponseBeforeParsing() throws Exception {
        String oversized = new String(new char[HiwearAnnouncementApi.MAX_BYTES_PER_RESPONSE + 1]).replace('\0','x');
        for (long declared : new long[]{-1, oversized.length()}) {
            AtomicInteger calls = new AtomicInteger();
            OkHttpClient fixture = HiwearAnnouncementApi.anonymousClientBuilder().addInterceptor(chain -> {
                calls.incrementAndGet();
                return new Response.Builder().protocol(Protocol.HTTP_1_1).request(chain.request()).code(200)
                        .message("fixture").body(ResponseBody.create(JSON, declared, new Buffer().writeUtf8(oversized))).build();
            }).build();
            try {
                HiwearAnnouncementApi.fetch(fixture, new HiwearAnnouncementApi.Cancellation());
                fail("oversize response must not reach parsing");
            } catch (IOException expected) {
                assertEquals(declared == -1L ? "oversize response" : "oversize or empty response", expected.getMessage());
                assertEquals(1, calls.get());
            }
        }
    }

    @Test public void cancellationBeforeFirstRequestAndBetweenPages() throws Exception {
        String meta = page(200, post(1, "Qcumber100", "普通讨论"));
        AtomicInteger calls = new AtomicInteger();
        HiwearAnnouncementApi.Cancellation stop = new HiwearAnnouncementApi.Cancellation();
        OkHttpClient fixture = HiwearAnnouncementApi.anonymousClientBuilder().addInterceptor(chain -> {
            calls.incrementAndGet();
            stop.markCancelled();
            return new Response.Builder().protocol(Protocol.HTTP_1_1).request(chain.request())
                    .code(200).message("fixture").body(ResponseBody.create(JSON, meta)).build();
        }).build();
        HiwearAnnouncementApi.Cancellation early = new HiwearAnnouncementApi.Cancellation();
        early.markCancelled();
        try {
            HiwearAnnouncementApi.fetch(fixture, early);
            fail("cancelled must not start");
        } catch (IOException expected) { assertEquals(0, calls.get()); }
        try {
            HiwearAnnouncementApi.fetch(fixture, stop);
            fail("cancelled must stop before paging");
        } catch (IOException expected) { assertEquals(1, calls.get()); }
    }

    @Test public void oversizePostsAreNotPresentedAsCompleteArchive() throws Exception {
        String large = "【公告】标题\n" + new String(new char[8192]).replace('\0','z') + "\n公告编号：X";
        String one = page(1, post(1, "Qcumber100", large));
        OkHttpClient fixture = HiwearAnnouncementApi.anonymousClientBuilder().addInterceptor(chain ->
                new Response.Builder().protocol(Protocol.HTTP_1_1).request(chain.request()).code(200)
                        .message("fixture").body(ResponseBody.create(JSON, one)).build()).build();
        HiwearAnnouncementApi.Result result = HiwearAnnouncementApi.fetch(fixture,
                new HiwearAnnouncementApi.Cancellation());
        assertTrue(result.limited);
        assertTrue(result.announcements.isEmpty());
    }
}
