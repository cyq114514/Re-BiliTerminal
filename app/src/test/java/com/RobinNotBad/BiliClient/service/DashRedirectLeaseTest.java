package com.RobinNotBad.BiliClient.service;

import okhttp3.HttpUrl;
import okhttp3.Protocol;
import okhttp3.Request;
import okhttp3.Response;
import okhttp3.ResponseBody;

import org.junit.Test;
import static org.junit.Assert.*;

public class DashRedirectLeaseTest {
    private static final long N = 1000000000L;
    private static final long WALL = 1790000000000L;
    private static final String RANGE = "bytes=2-6";

    private static HttpUrl url(String hostPrefix) {
        return HttpUrl.parse("https://" + hostPrefix + ".bilivideo" + ".com/media");
    }

    private static Response response(int code, String tag, String value) {
        return new Response.Builder().protocol(Protocol.HTTP_1_1).code(code).message("fixture")
                .request(new Request.Builder().url(url("target")).build())
                .header("Content-Range", value).header("ETag", tag).header("Content-Length", "5")
                .body(ResponseBody.create(null, new byte[5])).build();
    }

    @Test public void scopedToOneTrackAndExactOriginalAddressAndExpiresAtThirtySeconds() {
        DashPlaybackProxy.VerifiedMediaRedirects store = new DashPlaybackProxy.VerifiedMediaRedirects();
        HttpUrl original = url("source");
        try (Response ok = response(206, "\"tag\"", "bytes 2-6/100")) {
            store.learn(true, original, url("target"), RANGE, ok, N, WALL);
        }
        assertNotNull(store.lookup(true, original, RANGE, N, WALL));
        assertNull(store.lookup(false, original, RANGE, N, WALL));
        assertNull(store.lookup(true, original.newBuilder().addQueryParameter("different", "1").build(), RANGE, N, WALL));
        assertNull(store.lookup(true, original, RANGE, N + 30_000_000_000L, WALL));
    }

    @Test public void cachedHitRejectsUnexpectedStatusRepresentationAndMultipart() {
        DashPlaybackProxy.VerifiedMediaRedirects store = new DashPlaybackProxy.VerifiedMediaRedirects();
        HttpUrl original = url("source");
        try (Response ok = response(206, "\"tag\"", "bytes 2-6/100");
             Response full = response(200, "\"tag\"", "bytes 2-6/100");
             Response changed = response(206, "\"other\"", "bytes 2-6/100");
             Response wrongOffset = response(206, "\"tag\"", "bytes 3-7/100");
             Response multipart = ok.newBuilder().header("Content-Type", "multipart/byteranges; boundary=mock").build()) {
            store.learn(true, original, url("target"), RANGE, ok, N, WALL);
            DashPlaybackProxy.VerifiedMediaRedirects.Entry hit = store.lookup(true, original, RANGE, N, WALL);
            assertNotNull(hit);
            assertTrue(hit.matches(RANGE, ok));
            assertFalse(hit.matches(RANGE, full));
            assertFalse(hit.matches(RANGE, changed));
            assertFalse(hit.matches(RANGE, wrongOffset));
            assertFalse(hit.matches(RANGE, multipart));
        }
    }
}
