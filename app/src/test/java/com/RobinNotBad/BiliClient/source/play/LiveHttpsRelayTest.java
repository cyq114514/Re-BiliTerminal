package com.RobinNotBad.BiliClient.source.play;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.net.HttpURLConnection;
import java.net.Proxy;
import java.net.URL;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.concurrent.atomic.AtomicInteger;
import okhttp3.HttpUrl;
import okhttp3.Interceptor;
import okhttp3.MediaType;
import okhttp3.OkHttpClient;
import okhttp3.Protocol;
import okhttp3.Response;
import okhttp3.ResponseBody;
import org.junit.Test;
import static org.junit.Assert.*;

public class LiveHttpsRelayTest {
    private static final String ROOT = "https://qa.bilivideo.com";
    private static final String CDN = "https://qa-alt.bilivideo.com";

    @Test public void startsOnlyKnownTrustedHttps443RoutesWithoutUserInformation() {
        assertTrue(LiveHttpsRelay.supports(ROOT + "/live.flv?proof=synthetic"));
        assertTrue(LiveHttpsRelay.supports(ROOT + "/test.M3U8"));
        assertFalse(LiveHttpsRelay.supports("http://qa.bilivideo.com/live.flv"));
        assertFalse(LiveHttpsRelay.supports("https://qa.bilivideo.com:8443/live.flv"));
        assertFalse(LiveHttpsRelay.supports("https://creds@qa.bilivideo.com/live.flv"));
        assertFalse(LiveHttpsRelay.supports("https://qa.bilivideo.com.example.invalid/live.flv"));
        assertFalse(LiveHttpsRelay.supports(ROOT + "/live.mp4"));
        assertFalse(LiveHttpsRelay.supports(ROOT + "/live.flv#x"));
        assertFalse(LiveHttpsRelay.supports("https://127.0.0.1/live.flv"));
    }

    @Test public void masterAndChildSlideWithoutExposingOriginAndPreserveExactSignedQuery() throws Exception {
        List<String> observed = Collections.synchronizedList(new ArrayList<>());
        AtomicInteger roots = new AtomicInteger(), windows = new AtomicInteger();
        try (LiveHttpsRelay relay = proxy(ROOT + "/from/master.m3u8?proof=original%2Bvalue", chain -> {
            HttpUrl u = chain.request().url();
            headersAreAnonymous(chain);
            observed.add(u.toString());
            String path = u.encodedPath();
            if ("/from/master.m3u8".equals(path)) return form(chain, 302, "", "/region/master.m3u8?proof=location%2Bvalue");
            if ("/region/master.m3u8".equals(path)) {
                int n = roots.incrementAndGet();
                return form(chain, 200, "#EXTM3U\n#EXT-X-STREAM-INF:BANDWIDTH=50000\n"
                        + "active/index.m3u8?proof=child%2B" + n + "\n", null);
            }
            if ("/region/active/index.m3u8".equals(path)) {
                int n = windows.getAndIncrement();
                return form(chain, 200, "#EXTM3U\n#EXT-X-TARGETDURATION:1\n#EXT-X-MEDIA-SEQUENCE:" + n
                        + "\n#EXTINF:1.0,\n" + CDN + "/v/seg" + n + ".ts?proof=seg%2B" + n + "\n", null);
            }
            if ("/v/seg0.ts".equals(path)) return stream(chain, "first-turn");
            if ("/v/seg1.ts".equals(path)) return stream(chain, "second-turn");
            return form(chain, 404, "", null);
        })) {
            Answer root = local(relay.url(), null);
            assertEquals(200, root.code);
            String child = link(root);
            Answer first = local(child, null);
            Answer fresh = local(child, "bytes=0-");
            assertTrue(first.text().contains("#EXT-X-MEDIA-SEQUENCE:0"));
            assertTrue(fresh.text().contains("#EXT-X-MEDIA-SEQUENCE:1"));
            assertEquals("first-turn", new String(local(link(first), null).body, 564, 10, StandardCharsets.US_ASCII));
            assertEquals("second-turn", new String(local(link(fresh), null).body, 564, 11, StandardCharsets.US_ASCII));
            assertNotEquals(child, link(local(relay.url(), null)));
            assertEquals(2, roots.get());
            assertEquals(2, windows.get());
            assertTrue(observed.contains(ROOT + "/from/master.m3u8?proof=original%2Bvalue"));
            assertTrue(observed.contains(ROOT + "/region/master.m3u8?proof=location%2Bvalue"));
            assertTrue(observed.contains(ROOT + "/region/active/index.m3u8?proof=child%2B1"));
            assertTrue(observed.contains(CDN + "/v/seg1.ts?proof=seg%2B1"));
            for (Answer transformed : new Answer[]{root, first, fresh}) {
                assertFalse(transformed.text().contains("bilivideo.com"));
                assertFalse(transformed.text().contains("proof="));
                assertFalse(transformed.text().contains("https://"));
            }
        }
    }

    @Test public void deniesCrossOriginRedirectsUnsignedTargetInputsAndDoesNotReuseOldManifestAfterExpiry() throws Exception {
        AtomicInteger upstream = new AtomicInteger();
        try (LiveHttpsRelay relay = proxy(ROOT + "/index.m3u8", chain -> {
            headersAreAnonymous(chain);
            switch (upstream.incrementAndGet()) {
                case 1: return form(chain, 200, "#EXTM3U\n#EXT-X-TARGETDURATION:1\n#EXTINF:1.0,\nready.ts\n", null);
                case 2: return form(chain, 403, "expired", null);
                case 3: return form(chain, 302, "", CDN + "/retarget.m3u8");
                default: return form(chain, 500, "", null);
            }
        })) {
            String invalid = relay.url().replaceFirst("/[a-f0-9]{32}/", "/00000000000000000000000000000000/");
            assertEquals(404, local(invalid, null).code);
            assertEquals(404, local(relay.url() + "?url=" + ROOT, null).code);
            assertEquals(416, local(relay.url(), "bytes=9-").code);
            assertEquals(0, upstream.get());
            String stale = link(local(relay.url(), null));
            assertEquals(403, local(relay.url(), null).code);
            assertEquals(403, local(relay.url(), null).code);
            assertEquals(3, upstream.get());
            assertTrue(stale.startsWith("http://127.0.0.1:"));
        }
    }

    @Test public void failsClosedOnAnyUntrustedPlaylistUriOrOverlargePlaylist() throws Exception {
        AtomicInteger requests = new AtomicInteger();
        try (LiveHttpsRelay relay = proxy(ROOT + "/index.m3u8", chain -> {
            if (requests.incrementAndGet() == 1)
                return form(chain, 200, "#EXTM3U\n#EXTINF:1.0,\nvalid.ts\n#EXTINF:1.0,\nhttps://unknown.invalid/a.ts\n", null);
            if (requests.get() == 2)
                return form(chain, 200, "#EXTM3U\n#EXT-X-KEY:METHOD=AES-128,URI=\"key\"\n#EXTINF:1.0,\nvalid.ts\n", null);
            StringBuilder massive = new StringBuilder("#EXTM3U\n");
            for (int i = 0; i < 14000; ++i) massive.append("#01234567890123456789\n");
            return form(chain, 200, massive.toString(), null);
        })) {
            assertEquals(403, local(relay.url(), null).code);
            assertEquals(415, local(relay.url(), null).code);
            assertEquals(502, local(relay.url(), null).code);
            assertEquals(3, requests.get());
        }
    }

    @Test public void rewritesFmp4InitAndFragmentsButRejectsAPlaylistDisguisedAsTs() throws Exception {
        try (LiveHttpsRelay relay = proxy(ROOT + "/index.m3u8", chain -> {
            String p = chain.request().url().encodedPath();
            if ("/index.m3u8".equals(p)) return form(chain, 200, "#EXTM3U\n"
                    + "#EXT-X-MAP:URI=\"init.mp4?proof=1%2B2\"\n"
                    + "#EXTINF:1.0,\nvideo.m4s?proof=3%2B4\n#EXTINF:1.0,\nmislabelled.ts\n", null);
            if ("/init.mp4".equals(p)) {
                assertEquals("proof=1%2B2", chain.request().url().encodedQuery());
                return form(chain, 200, "1234ftypfixture", null);
            }
            if ("/video.m4s".equals(p)) {
                assertEquals("proof=3%2B4", chain.request().url().encodedQuery());
                return form(chain, 200, "1234mooffixture", null);
            }
            return form(chain, 200, "#EXTM3U\n#EXTINF:1.0,\nhttps://outer.invalid/other.ts\n", null);
        })) {
            String playlist = local(relay.url(), null).text();
            java.util.regex.Matcher map = java.util.regex.Pattern.compile("URI=\"([^\"]+)\"").matcher(playlist);
            assertTrue(map.find());
            assertEquals("1234ftypfixture", local(map.group(1), null).text());
            List<String> resources = new ArrayList<>();
            for (String line : playlist.split("\n")) if (line.startsWith("http://127.0.0.1:")) resources.add(line);
            assertEquals(2, resources.size());
            assertEquals("1234mooffixture", local(resources.get(0), "bytes=0-").text());
            Answer rejected = local(resources.get(1), null);
            assertEquals(415, rejected.code);
            assertEquals(0, rejected.body.length);
        }
    }

    @Test public void flvValidatesHeaderAndRefusesUnvalidatedOffsetsOrRangeMismatch() throws Exception {
        AtomicInteger requests = new AtomicInteger();
        try (LiveHttpsRelay relay = proxy(ROOT + "/live.flv?proof=synthetic", chain -> {
            headersAreAnonymous(chain);
            int n = requests.incrementAndGet();
            if (n == 1) return form(chain, 200, "FLV\u0001abcd", null);
            if (n == 2) return form(chain, 200, "<html>wrong body</html>", null);
            return form(chain, 206, "FLV\u0001abcd", null).newBuilder()
                    .header("Content-Range", "bytes 1-8/9").build();
        })) {
            assertEquals(416, local(relay.url(), "bytes=128-").code);
            assertEquals(0, requests.get());
            Answer playable = local(relay.url(), "bytes=0-");
            assertEquals(200, playable.code);
            assertArrayEquals(new byte[]{70, 76, 86, 1, 97, 98, 99, 100}, playable.body);
            assertEquals(415, local(relay.url(), null).code);
            assertEquals(416, local(relay.url(), "bytes=0-").code);
        }
    }

    @Test public void limitsReferencesBeforePublishingAndEvictsOldRoutesFromSlidingWindows() throws Exception {
        AtomicInteger windows = new AtomicInteger();
        try (LiveHttpsRelay relay = proxy(ROOT + "/index.m3u8", chain -> {
            int window = windows.getAndIncrement();
            StringBuilder p = new StringBuilder("#EXTM3U\n#EXT-X-TARGETDURATION:1\n");
            for (int j = 0; j < (window == 0 ? 97 : 90); ++j)
                p.append("#EXTINF:1.0,\nseg").append(window).append('_').append(j).append(".ts\n");
            return form(chain, 200, p.toString(), null);
        })) {
            assertEquals(413, local(relay.url(), null).code);
            String old = link(local(relay.url(), null));
            local(relay.url(), null);
            local(relay.url(), null);
            assertEquals(404, local(old, null).code);
            assertEquals(4, windows.get());
        }
    }

    @Test public void closeSignalRevokesBlockedPeerWithoutAnyPlayerRetirementThread() throws Exception {
        java.util.concurrent.CountDownLatch insideUpstream = new java.util.concurrent.CountDownLatch(1);
        java.util.concurrent.CountDownLatch holdUpstream = new java.util.concurrent.CountDownLatch(1);
        try (LiveHttpsRelay relay = proxy(ROOT + "/live.flv", c -> {
            insideUpstream.countDown();
            try { holdUpstream.await(5, java.util.concurrent.TimeUnit.SECONDS); }
            catch (InterruptedException e) { throw new java.io.InterruptedIOException("test origin retired"); }
            return form(c, 404, "", null);
        })) {
            java.util.concurrent.FutureTask<Boolean> requester = new java.util.concurrent.FutureTask<>(() -> {
                try { local(relay.url(), null); return false; }
                catch (IOException closedSocket) { return true; }
            });
            Thread peer = new Thread(requester, "live-relay-test-peer");
            peer.setDaemon(true);
            peer.start();
            assertTrue(insideUpstream.await(2, java.util.concurrent.TimeUnit.SECONDS));
            relay.requestClose(); // Does not call closeBeforeNativeRelease or start any cleanup executor.
            assertTrue(requester.get(2, java.util.concurrent.TimeUnit.SECONDS));
        } finally {
            holdUpstream.countDown();
        }
        try (LiveHttpsRelay replacement = proxy(ROOT + "/next.flv", c -> form(c, 404, "", null))) {
            assertEquals(404, local(replacement.url(), null).code);
        }
    }

    @Test public void oneActiveRelayAndClosingItRevokesLoopbackAccess() throws Exception {
        String address;
        try (LiveHttpsRelay relay = proxy(ROOT + "/live.flv", c -> form(c, 404, "", null))) {
            address = relay.url();
            try (LiveHttpsRelay unexpected = proxy(ROOT + "/other.flv", c -> form(c, 500, "", null))) {
                fail("second collector must not start");
            } catch (LiveHttpsRelay.Denied expected) {
                assertEquals(503, expected.status);
            }
        }
        try {
            local(address, null);
            fail("retired local server is still accessible");
        } catch (IOException expected) {
            // Listener is closed; the capability can no longer serve data.
        }
        try (LiveHttpsRelay replacement = proxy(ROOT + "/live.flv", c -> form(c, 404, "", null))) {
            assertNotNull(replacement.url());
        }
    }

    private static LiveHttpsRelay proxy(String origin, Interceptor fake) throws IOException {
        OkHttpClient client = new OkHttpClient.Builder().addInterceptor(fake).build();
        long deadline = System.nanoTime() + java.util.concurrent.TimeUnit.MILLISECONDS.toNanos(250);
        for (;;) {
            try {
                return LiveHttpsRelay.start(HttpUrl.parse(origin), client, LiveHttpsRelay.PRODUCTION);
            } catch (LiveHttpsRelay.Denied busy) {
                if (busy.status != 503 || System.nanoTime() > deadline) throw busy;
                try { Thread.sleep(10); }
                catch (InterruptedException interrupted) { Thread.currentThread().interrupt(); throw busy; }
            }
        }
    }

    private static Response stream(Interceptor.Chain c, String marker) {
        byte[] extra = marker.getBytes(StandardCharsets.US_ASCII);
        byte[] ts = new byte[564 + extra.length];
        for (int i : new int[]{0,188,376}) {
            ts[i] = 0x47; ts[i+3] = 0x10;
        }
        System.arraycopy(extra, 0, ts, 564, extra.length);
        return form(c, 200, "", null).newBuilder()
                .body(ResponseBody.create(MediaType.parse("video/mp2t"), ts)).build();
    }

    private static void headersAreAnonymous(Interceptor.Chain c) {
        assertNull(c.request().header("Cookie"));
        assertNull(c.request().header("Authorization"));
        assertEquals("identity", c.request().header("Accept-Encoding"));
        HttpUrl referer = HttpUrl.parse(c.request().header("Referer"));
        assertNotNull(referer);
        assertTrue(referer.isHttps());
        assertEquals("www.bilibili.com", referer.host());
        assertEquals("/", referer.encodedPath());
    }

    private static Response form(Interceptor.Chain c, int code, String payload, String location) {
        Response.Builder response = new Response.Builder().request(c.request()).protocol(Protocol.HTTP_1_1).code(code)
                .message("fixture").body(ResponseBody.create(MediaType.parse("application/octet-stream"),
                        payload.getBytes(StandardCharsets.UTF_8)));
        if (location != null) response.header("Location", location);
        return response.build();
    }

    private static String link(Answer a) {
        for (String line : a.text().split("\n"))
            if (line.startsWith("http://127.0.0.1:")) return line;
        throw new AssertionError("fixture missing local media link");
    }

    private static Answer local(String url, String range) throws IOException {
        HttpURLConnection c = (HttpURLConnection) new URL(url).openConnection(Proxy.NO_PROXY);
        c.setConnectTimeout(3000);
        c.setReadTimeout(3000);
        if (range != null) c.setRequestProperty("Range", range);
        int status = c.getResponseCode();
        if (status >= 400) {
            c.disconnect();
            return new Answer(status, new byte[0]);
        }
        try (InputStream in = c.getInputStream(); ByteArrayOutputStream out = new ByteArrayOutputStream()) {
            byte[] buffer = new byte[1024];
            for (int n; (n = in.read(buffer)) != -1 ;) out.write(buffer, 0, n);
            return new Answer(status, out.toByteArray());
        } finally {
            c.disconnect();
        }
    }

    private static final class Answer {
        final int code;
        final byte[] body;
        Answer(int code, byte[] body) { this.code = code; this.body = body; }
        String text() { return new String(body, StandardCharsets.UTF_8); }
    }
}
