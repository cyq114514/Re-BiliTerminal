package com.RobinNotBad.BiliClient.api;

import com.RobinNotBad.BiliClient.model.HiwearAnnouncement;
import java.io.IOException;
import java.io.BufferedInputStream;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.InetAddress;
import java.net.Proxy;
import java.net.ServerSocket;
import java.net.Socket;
import java.net.SocketTimeoutException;
import java.nio.charset.StandardCharsets;
import java.util.concurrent.atomic.AtomicReference;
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
                post(298, "unlisted", valid.replace("正文", "正文\n【发布人】Qcumber100")),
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

    @Test public void canonicalForumAuthorIsExactAndBodySignatureIsNotIdentity() {
        for (String author : new String[]{"Qcumber100", "qcumber100", "你滴勋宗", "紫色空灵_伊莲",
                "zisekongling", "一只毛子球", "跃迁信绪"}) assertTrue(HiwearAnnouncementApi.isAllowedAuthor(author));
        for (String author : new String[]{" Qcumber100 ", "qcumber100 ", "qCumber100",
                "QCUMBER100", "ｑcumber100", "6339", "Zisekongling", "z\u0131sekongling",
                "zi\u017fekongling", "zise\u212Aongling", "unlisted", ""})
            assertFalse("noncanonical forum name", HiwearAnnouncementApi.isAllowedAuthor(author));
        assertFalse(HiwearAnnouncementApi.isAllowedAuthor(null));
    }

    @Test public void onlyConfirmedAliasesShareNumberAndNewestKeepsRawAuthor() throws Exception {
        String text = "【公告】测试\n【公告类型】重要公告\n测试正文\n公告编号：Q1";
        String response = page(5, post(1, "Qcumber100", text), post(2, "qcumber100", text),
                post(3, "你滴勋宗", text), post(4, "qCumber100", text).put("authorId",6339),
                post(5, "unknown", text).put("authorId",6339));
        OkHttpClient fixture = HiwearAnnouncementApi.anonymousClientBuilder().addInterceptor(chain ->
                new Response.Builder().protocol(Protocol.HTTP_1_1).request(chain.request()).code(200)
                        .message("fixture").body(ResponseBody.create(JSON, response)).build()).build();
        HiwearAnnouncementApi.Result result = HiwearAnnouncementApi.fetch(fixture,
                new HiwearAnnouncementApi.Cancellation());
        assertEquals(2, result.announcements.size());
        assertEquals(3, result.announcements.get(0).postId);
        HiwearAnnouncement item = result.announcements.get(1);
        assertEquals(2, item.postId);
        assertEquals("qcumber100", item.authorName);
        assertTrue(item.eligible("重要公告"));
    }

    /** Actual socket-level fixture (not an app interceptor): the retry layer sees the HTTP 503. */
    @Test public void retryAfterZeroCannotRepeatAnExplicitRead() throws Exception {
        for (boolean strict : new boolean[]{false, true}) {
            AtomicInteger requests = new AtomicInteger();
            AtomicReference<Throwable> serverFailure = new AtomicReference<>();
            try (ServerSocket server = new ServerSocket(0, 4, InetAddress.getByName("127.0.0.1"))) {
                server.setSoTimeout(3500);
                Thread worker = new Thread(() -> {
                    try {
                        for (int i = 0; i < 2; i++) {
                            try (Socket socket = server.accept()) {
                                socket.setSoTimeout(2000);
                                InputStream input = new BufferedInputStream(socket.getInputStream());
                                String line;
                                int contentLength = 0;
                                while (!(line = readLine(input)).isEmpty()) {
                                    if (line.toLowerCase(java.util.Locale.ROOT).startsWith("content-length:"))
                                        contentLength = Integer.parseInt(line.substring(line.indexOf(':')+1).trim());
                                }
                                assertEquals(2, contentLength);
                                assertEquals('{', input.read());
                                assertEquals('}', input.read());
                                int number = requests.incrementAndGet();
                                String response = number == 1
                                        ? "HTTP/1.1 503 Service Unavailable\r\nRetry-After: 0\r\nContent-Length: 0\r\nConnection: close\r\n\r\n"
                                        : "HTTP/1.1 200 OK\r\nContent-Length: 2\r\nConnection: close\r\n\r\n{}";
                                OutputStream out = socket.getOutputStream();
                                out.write(response.getBytes(StandardCharsets.US_ASCII));
                                out.flush();
                            }
                        }
                    } catch (SocketTimeoutException | java.net.SocketException expectedAtShutdown) {
                        // The strict variant correctly never creates a second connection.
                    } catch (Throwable failure) {
                        serverFailure.set(failure);
                    }
                }, "Hiwear-loopback-fixture");
                worker.start();
                OkHttpClient.Builder builder = HiwearAnnouncementApi.anonymousClientBuilder().proxy(Proxy.NO_PROXY);
                // Reproduce candidate A with only the new lower-layer refusal interceptor removed.
                if (!strict) builder.networkInterceptors().clear();
                OkHttpClient fixture = builder.build();
                try {
                    okhttp3.Request request = new okhttp3.Request.Builder()
                            .url("http://127.0.0.1:" + server.getLocalPort() + "/synthetic")
                            .post(okhttp3.RequestBody.create(JSON, "{}")).build();
                    try (Response response = fixture.newCall(request).execute()) {
                        if (strict) fail("a refusal cannot be followed");
                        assertEquals(200, response.code());
                        assertEquals(2, requests.get());
                    } catch (IOException failure) {
                        if (!strict) throw failure;
                        assertEquals("HTTP 503", failure.getMessage());
                        assertEquals(1, requests.get());
                    }
                } finally {
                    fixture.connectionPool().evictAll();
                    server.close();
                    worker.join(4500);
                    assertFalse("fixture stopped", worker.isAlive());
                    if (serverFailure.get() != null) throw new AssertionError(serverFailure.get());
                }
            }
        }
    }

    private static String readLine(InputStream input) throws IOException {
        StringBuilder line = new StringBuilder();
        for (int c; (c = input.read()) != -1;) {
            if (c == '\n') return line.toString().trim();
            if (line.length() > 4096) throw new IOException("fixture header too long");
            line.append((char)c);
        }
        throw new IOException("fixture short request");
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

    @Test public void userPaginationStopsAtTwoThousandAndSuppressesDuplicateNumbers() throws Exception {
        AtomicInteger calls = new AtomicInteger();
        String content = "【公告】测试\n公告类型：重要公告\n正文\n公告编号：N";
        OkHttpClient fixture = HiwearAnnouncementApi.anonymousClientBuilder().addInterceptor(chain -> {
            assertNull(chain.request().header("Cookie"));
            assertNull(chain.request().header("Authorization"));
            Buffer body = new Buffer();
            chain.request().body().writeTo(body);
            try {
                JSONObject params = new JSONObject(body.readUtf8()).getJSONObject("params");
                int index = calls.getAndIncrement();
                int end = 3000 - 20 * index;
                assertEquals(end, params.getInt("lastNum"));
                assertEquals(end - 19, params.getInt("startNum"));
                String json = page(3000, post(end-1,"Qcumber100",content),post(end,"Qcumber100",content));
                return new Response.Builder().request(chain.request()).code(200).protocol(Protocol.HTTP_1_1)
                        .message("fixture").body(ResponseBody.create(JSON, json)).build();
            } catch (Exception bad) { throw new IOException(bad); }
        }).build();
        java.lang.reflect.Field client = HiwearAnnouncementApi.class.getDeclaredField("client");
        client.setAccessible(true);
        Object previous = client.get(null);
        try {
            client.set(null, fixture);
            HiwearAnnouncementApi.Cancellation stop = new HiwearAnnouncementApi.Cancellation();
            HiwearAnnouncementApi.Result result = HiwearAnnouncementApi.scan(fixture, stop, null, 3000, 2000);
            assertEquals(3, calls.get());
            assertEquals(1, result.announcements.size());
            assertEquals(3000, result.announcements.get(0).postId);
            while (result.olderEnd > 0) {
                int before = calls.get();
                result = HiwearAnnouncementApi.older(result, stop);
                assertTrue(calls.get() <= before + 3);
            }
            assertEquals(100, calls.get());
            try { HiwearAnnouncementApi.older(result, stop); fail(); }
            catch (IOException end) { assertEquals(100, calls.get()); }
        } finally { client.set(null, previous); }
    }

    @Test public void manualPreviousBatchRestoresExactBoundedCursorWithoutNewMetadataQuery() throws Exception {
        java.util.List<Integer> ends = new java.util.ArrayList<>();
        OkHttpClient fixture = HiwearAnnouncementApi.anonymousClientBuilder().addInterceptor(chain -> {
            assertNull(chain.request().header("Cookie"));
            Buffer body=new Buffer(); chain.request().body().writeTo(body);
            try {
                JSONObject params=new JSONObject(body.readUtf8()).getJSONObject("params");
                int end=params.getInt("lastNum");
                ends.add(end);
                String json=page(140,post(end,"Qcumber100","【公告】测试\n正文\n公告编号：N"+end));
                return new Response.Builder().request(chain.request()).code(200).protocol(Protocol.HTTP_1_1)
                        .message("fixture").body(ResponseBody.create(JSON,json)).build();
            }catch(Exception bad){throw new IOException(bad);}
        }).build();
        java.lang.reflect.Field client=HiwearAnnouncementApi.class.getDeclaredField("client");
        client.setAccessible(true); Object previous=client.get(null);
        try{
            client.set(null,fixture);
            HiwearAnnouncementApi.Cancellation stop=new HiwearAnnouncementApi.Cancellation();
            HiwearAnnouncementApi.Result latest=HiwearAnnouncementApi.fetch(stop);
            HiwearAnnouncementApi.Result earlier=HiwearAnnouncementApi.older(latest,stop);
            HiwearAnnouncementApi.Result restored=HiwearAnnouncementApi.revisit(latest.cursor,stop);
            assertEquals(java.util.Arrays.asList(1,140,120,100,80,60,40,140,120,100),ends);
            assertEquals(140L,restored.announcements.get(0).postId);
            assertEquals(80L,earlier.announcements.get(0).postId);
            assertEquals(latest.olderEnd,restored.olderEnd);
        }finally{client.set(null,previous);}
    }

    @Test public void malformedIdentitiesCannotBecomeAnImportantPopupByNumericCoercion() throws Exception {
        String text = "【公告】测试\n【公告类型】重要公告\n真实测试正文\n公告编号：X";
        String response = page(5, post(1, "Qcumber100", text + "1").put("id", 1.5),
                post(2, "Qcumber100", text + "2").put("position", 4294967298L),
                post(3, "Qcumber100", text + "3").put("timestamp", "3.2"),
                post(4, "Qcumber100", text + "4").put("isDeleted", "unknown"),
                post(5, "Qcumber100", text + "5").put("id", "5"));
        OkHttpClient fixture = HiwearAnnouncementApi.anonymousClientBuilder().addInterceptor(chain ->
                new Response.Builder().protocol(Protocol.HTTP_1_1).request(chain.request()).code(200)
                        .message("fixture").body(ResponseBody.create(JSON, response)).build()).build();
        HiwearAnnouncementApi.Result result = HiwearAnnouncementApi.fetch(fixture,
                new HiwearAnnouncementApi.Cancellation());
        assertEquals(3, result.announcements.size());
        for (HiwearAnnouncement item : result.announcements)
            assertEquals(item.postId == 5, item.eligible("重要公告"));
    }

    @Test public void validIdentitiesWithoutSubstantiveBodyRemainManualOnly() throws Exception {
        for (String body : new String[]{"", " \t ", "\u200B\u2060"}) {
            String content = "【公告】标题\n【公告类型】重要公告\n" + body + "\n公告编号：EMPTY";
            String response = page(1, post(1, "Qcumber100", content));
            OkHttpClient fixture = HiwearAnnouncementApi.anonymousClientBuilder().addInterceptor(chain ->
                    new Response.Builder().protocol(Protocol.HTTP_1_1).request(chain.request()).code(200)
                            .message("fixture").body(ResponseBody.create(JSON, response)).build()).build();
            HiwearAnnouncement item = HiwearAnnouncementApi.fetch(fixture,
                    new HiwearAnnouncementApi.Cancellation()).announcements.get(0);
            assertEquals(1L, item.postId);
            assertEquals(1, item.floor);
            assertEquals("EMPTY", item.number);
            assertFalse(item.eligible("重要公告"));
        }
    }

    @Test public void versionFilterPrecedesNumberDedupAndImportantSelection() throws Exception {
        String body = "【公告】合成\n【公告类型】重要公告\n正文\n公告编号：X\n";
        String response = page(14,
                post(1,"Qcumber100",body + "【适用版本】全版本"),
                post(2,"Qcumber100",body + "适用版本：99.0.0以上"),
                post(3,"Qcumber100",body + "适用版本：99\n【适用版本】全版本"),
                post(4,"Qcumber100",body + "适用版本：全版本额外"),
                post(5,"Qcumber100",body.replace("：X","：Y")),
                post(6,"Qcumber100",body + "【适用版本】1.6.2\u2028及以上"),
                post(7,"Qcumber100",body + "适用版本：1.6.2\u0085及以上"),
                post(8,"Qcumber100",body + "【适用版本】1.6.2\u2029及以上"),
                post(9,"Qcumber100",body + "适用版本：1.6.2&#x2028;及以上"),
                post(10,"Qcumber100",body + "\u3000【适用版本】99及以上"),
                post(11,"Qcumber100",body + "适用版本：&#160;"),
                post(12,"Qcumber100",body + "\uFEFF【适用版本】1.6.2及以上"),
                post(13,"Qcumber100",body + "\u200B【适用版本】1.6.2及以上"),
                post(14,"Qcumber100",body + "【适用版本\u200B】1.6.2及以上"));
        OkHttpClient fixture = HiwearAnnouncementApi.anonymousClientBuilder().addInterceptor(chain -> {
            assertNull(chain.request().header("Cookie"));
            assertNull(chain.request().header("Authorization"));
            return new Response.Builder().protocol(Protocol.HTTP_1_1).request(chain.request()).code(200)
                    .message("fixture").body(ResponseBody.create(JSON, response)).build();
        }).build();
        HiwearAnnouncementApi.Result result = HiwearAnnouncementApi.fetch(fixture,
                new HiwearAnnouncementApi.Cancellation());
        assertEquals(2,result.announcements.size());
        assertEquals(5,result.announcements.get(0).postId);
        assertEquals(1,result.announcements.get(1).postId);
        assertTrue(result.announcements.get(1).eligible("重要公告"));
    }
}
