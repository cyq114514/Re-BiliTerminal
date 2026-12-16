package com.RobinNotBad.BiliClient.api;

import static org.junit.Assert.*;

import com.RobinNotBad.BiliClient.util.AccountManager.RenewalCommit;
import com.RobinNotBad.BiliClient.util.WebSession;

import java.io.IOException;

import okhttp3.MediaType;
import okhttp3.Protocol;
import okhttp3.Request;
import okhttp3.Response;
import okhttp3.ResponseBody;
import org.json.JSONObject;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.annotation.Config;

@RunWith(RobolectricTestRunner.class)
@Config(manifest = Config.NONE, sdk = 33, application = android.app.Application.class)
public class CookieRefreshTransactionTest {
    private static final String PASSPORT = "https://" + WebSession.PASSPORT_HOST + "/";
    private static final String OLD = pair("SESSDATA", "fixture-before")
            + "; DedeUserID=42; " + pair("bili_jct", "fixture-csrf-before");
    private static final String NEW_TOKEN = "fixture-token-after";
    private static final String OK = "{\"code\":0,\"data\":{\"refresh_token\":\"" + NEW_TOKEN + "\"}}";

    @Test public void persistsNewPairBeforeConfirmWithOriginalTokenAndNewCookies() {
        Fixture exchange = new Fixture();
        assertEquals(CookieRefreshResult.OK, run(exchange));
        assertEquals(2, exchange.calls);
        assertEquals(NEW_TOKEN, exchange.active.token);
        assertEquals("fixture-csrf-after", exchange.active.csrf);
    }

    @Test public void lostConfirmResponseDoesNotRollBackNewPair() {
        Fixture exchange = new Fixture();
        exchange.loseConfirm = true;
        assertEquals(CookieRefreshResult.CONFIRM_FAILED, run(exchange));
        assertEquals(2, exchange.calls);
        assertEquals(NEW_TOKEN, exchange.active.token);
        assertTrue(exchange.active.cookies.contains(pair("SESSDATA", "fixture-after")));
    }

    @Test public void incompleteRefreshCannotConfirmOrReplacePair() {
        Fixture exchange = new Fixture();
        for (String body : new String[]{"{\"code\":0,\"data\":{}}",
                "{\"code\":0,\"data\":{\"refresh_token\":null}}"}) {
            exchange.response = body;
            assertEquals(CookieRefreshResult.INCOMPLETE_REFRESH, run(exchange));
            assertSame(exchange.original, exchange.active);
        }
        exchange.response = OK;
        exchange.omitCsrf = true;
        assertEquals(CookieRefreshResult.INCOMPLETE_REFRESH, run(exchange));
        assertEquals(3, exchange.calls);
        assertSame(exchange.original, exchange.active);
    }

    @Test public void refreshFromAnotherAccountCannotOverwriteOrConfirm() {
        Fixture exchange = new Fixture();
        exchange.switchDuringRefresh = true;
        assertEquals(CookieRefreshResult.STALE_SESSION, run(exchange));
        assertEquals(1, exchange.calls);
        assertEquals(99L, exchange.active.mid);
    }

    @Test public void failedDiskCommitCannotRevokeOldSession() {
        Fixture exchange = new Fixture();
        exchange.diskFailure = true;
        assertEquals(CookieRefreshResult.STORAGE_ERROR, run(exchange));
        assertEquals(1, exchange.calls);
    }

    @Test public void serverRejectionIsDistinctFromCsrfAndTransientErrors() {
        Fixture exchange = new Fixture();
        exchange.response = "{\"code\":-101}";
        assertEquals(CookieRefreshResult.REFRESH_REJECTED, run(exchange));
        exchange.response = "{\"code\":-111}";
        assertEquals(CookieRefreshResult.CSRF_MISMATCH, run(exchange));
        exchange.response = "{\"code\":86095}";
        assertEquals(CookieRefreshResult.REFRESH_RETRYABLE, run(exchange));
        assertSame(exchange.original, exchange.active);
    }

    @Test public void qrPairMustComeFromTheSameSuccessfulPassportResponse() throws Exception {
        String url = PASSPORT + "x/passport-login/web/qrcode/poll";
        try (Response response = response(url, OK, true, false)) {
            assertNull(LoginApi.readQrSession(new JSONObject("{\"refresh_token\":null}"), response));
            WebSession issued = LoginApi.readQrSession(new JSONObject("{\"refresh_token\":\"fixture-qr\"}"), response);
            assertNotNull(issued);
            assertEquals(42L, issued.mid);
            assertEquals("fixture-qr", issued.token);
            assertTrue(issued.cookies.contains(pair("SESSDATA", "fixture-after")));
        }
        try (Response response = response(url, OK, true, true)) {
            assertNull(LoginApi.readQrSession(new JSONObject("{\"refresh_token\":\"fixture-qr\"}"), response));
        }
        try (Response response = response("https://example.invalid/", OK, true, false)) {
            assertNull(LoginApi.readQrSession(new JSONObject("{\"refresh_token\":\"fixture-qr\"}"), response));
        }
    }

    private static String pair(String name, String fakeValue) {
        return name + "=" + fakeValue;
    }

    private static CookieRefreshResult run(Fixture exchange) {
        return CookieRefreshApi.refreshCookie("fixture-challenge", exchange.original, exchange);
    }

    private static Response response(String url, String body, boolean cookies, boolean omitCsrf) {
        Response.Builder result = new Response.Builder()
                .request(new Request.Builder().url(url).build()).protocol(Protocol.HTTP_1_1)
                .code(200).message("fixture")
                .body(ResponseBody.create(MediaType.parse("application/json"), body));
        if (cookies) {
            result.addHeader("Set-Cookie", pair("SESSDATA", "fixture-after; Domain=.bilibili.com; Path=/; Secure"));
            result.addHeader("Set-Cookie", "DedeUserID=42; Domain=.bilibili.com; Path=/");
            if (!omitCsrf) result.addHeader("Set-Cookie", pair("bili_jct", "fixture-csrf-after; Domain=.bilibili.com; Path=/"));
        }
        return result.build();
    }

    private static final class Fixture implements CookieRefreshApi.Exchange {
        final WebSession original = new WebSession(3, 42, OLD, "fixture-token-before");
        WebSession active = original;
        String response = OK;
        boolean loseConfirm;
        boolean omitCsrf;
        boolean switchDuringRefresh;
        boolean diskFailure;
        int calls;

        @Override public WebSession current() { return active; }
        @Override public RenewalCommit commit(WebSession before, WebSession issued) {
            if (!before.matches(active)) return RenewalCommit.STALE;
            if (diskFailure) return RenewalCommit.STORAGE_ERROR;
            active = new WebSession(before.generation + 1, issued.mid, issued.cookies, issued.token);
            return RenewalCommit.SAVED;
        }
        @Override public Response request(String url, String form, String cookies) throws IOException {
            calls++;
            if (url.endsWith("/web/cookie/refresh")) {
                assertEquals(OLD, cookies);
                assertTrue(form.contains("refresh_token=fixture-token-before"));
                if (switchDuringRefresh) active = new WebSession(4, 99, pair("SESSDATA", "fixture-other"), "other");
                return response(url, response, true, omitCsrf);
            }
            assertTrue(url.endsWith("/web/confirm/refresh"));
            assertEquals(NEW_TOKEN, active.token);
            assertEquals(active.cookies, cookies);
            assertTrue(form.contains("csrf=fixture-csrf-after"));
            assertTrue(form.contains("refresh_token=fixture-token-before"));
            if (loseConfirm) throw new IOException("fixture drops response after server accepted request");
            return response(url, "{\"code\":0}", false, false);
        }
    }
}
