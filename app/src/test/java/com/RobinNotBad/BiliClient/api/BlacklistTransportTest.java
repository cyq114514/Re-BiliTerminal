package com.RobinNotBad.BiliClient.api;

import org.junit.Test;

import java.io.IOException;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicLong;

import okhttp3.FormBody;
import okhttp3.HttpUrl;
import okhttp3.OkHttpClient;
import okhttp3.Protocol;
import okhttp3.Request;
import okhttp3.Response;
import okhttp3.ResponseBody;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertThrows;

public final class BlacklistTransportTest {
    private final AtomicLong generation = new AtomicLong(7);
    private final AtomicInteger attempts = new AtomicInteger();

    @Test public void realTransportDisablesAutomaticRedirectsAndAuthFollowups() {
        OkHttpClient client = BlacklistTransport.build(new OkHttpClient.Builder(), this::isCurrent);
        assertFalse(client.followRedirects());
        assertFalse(client.followSslRedirects());
        assertFalse(client.retryOnConnectionFailure());
        assertEquals(okhttp3.Authenticator.NONE, client.authenticator());
        assertEquals(okhttp3.Authenticator.NONE, client.proxyAuthenticator());
        assertEquals(okhttp3.CookieJar.NO_COOKIES, client.cookieJar());
    }

    @Test public void staleOrForeignRequestsDoNotReachTheWire() throws Exception {
        OkHttpClient client = fixture(200);
        HttpUrl list = endpoint(BlacklistTransport.LIST_PATH);
        assertThrows(IOException.class, () -> client.newCall(request(list, 6).build()).execute());
        assertThrows(IOException.class,
                () -> client.newCall(request(list.newBuilder().host("example.invalid").build(), 7).build()).execute());
        assertThrows(IOException.class,
                () -> client.newCall(request(list.newBuilder().port(444).build(), 7).build()).execute());
        assertThrows(IOException.class,
                () -> client.newCall(request(list.newBuilder().scheme("http").port(80).build(), 7).build()).execute());
        assertThrows(IOException.class,
                () -> client.newCall(request(endpoint("/unrelated"), 7).build()).execute());
        assertThrows(IOException.class, () -> client.newCall(new Request.Builder().url(list).build()).execute());
        assertEquals(0, attempts.get());
    }

    @Test public void readCanRepeatButCannotFollowAnAccountSwitch() throws Exception {
        OkHttpClient client = fixture(200);
        Request read = request(endpoint(BlacklistTransport.LIST_PATH), 7).get().build();
        try (Response ignored = client.newCall(read).execute()) {
            assertEquals(200, ignored.code());
        }
        try (Response ignored = client.newCall(read).execute()) {
            assertEquals(200, ignored.code());
        }
        generation.incrementAndGet();
        generation.incrementAndGet(); // same MID restored, still a different login generation
        assertThrows(IOException.class, () -> client.newCall(read).execute());
        assertEquals(2, attempts.get());
    }

    @Test public void writeNeverReplaysEvenWhenTheServerSuggestsRetry() throws Exception {
        OkHttpClient client = fixture(503);
        Request write = request(endpoint(BlacklistTransport.UNBLOCK_PATH), 7)
                .post(new FormBody.Builder().add("fixture", "no-account-change").build()).build();
        try (Response first = client.newCall(write).execute()) {
            assertEquals(503, first.code());
        }
        // Model the second network-interceptor invocation for the same request/tag.
        Request implicitFollowUp = write.newBuilder().build();
        assertThrows(IOException.class, () -> client.newCall(implicitFollowUp).execute());
        assertEquals(1, attempts.get());
        generation.incrementAndGet();
        Request staleNewWrite = request(endpoint(BlacklistTransport.UNBLOCK_PATH), 7)
                .post(new FormBody.Builder().add("fixture", "no-account-change").build()).build();
        assertThrows(IOException.class, () -> client.newCall(staleNewWrite).execute());
        assertEquals(1, attempts.get());
    }

    private static HttpUrl endpoint(String path) {
        // Parsing an origin value is safe: all fixture responses terminate in the interceptor.
        return new HttpUrl.Builder().scheme("https").host(BlacklistTransport.API_HOST).encodedPath(path).build();
    }

    private boolean isCurrent(long mid, long value) {
        return mid == 42 && generation.get() == value;
    }

    private static Request.Builder request(HttpUrl target, long value) {
        return new Request.Builder().url(target).header("Cookie", "test-account=offline")
                .tag(BlacklistTransport.Scope.class, new BlacklistTransport.Scope(42, value));
    }

    private OkHttpClient fixture(int status) {
        return new OkHttpClient.Builder().addInterceptor(BlacklistTransport.wireGuard(this::isCurrent))
                .addInterceptor(chain -> {
                    attempts.incrementAndGet();
                    assertEquals("test-account=offline", chain.request().header("Cookie"));
                    return new Response.Builder().request(chain.request()).protocol(Protocol.HTTP_1_1)
                            .code(status).message("offline").header("Retry-After", "0")
                            .body(ResponseBody.create(null, "{}")).build();
                }).build();
    }
}
