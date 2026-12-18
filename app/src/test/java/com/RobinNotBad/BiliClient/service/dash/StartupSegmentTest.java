package com.RobinNotBad.BiliClient.service.dash;

import org.junit.Test;
import java.io.IOException;
import java.nio.ByteBuffer;
import java.util.Arrays;
import java.util.Collections;
import java.util.Map;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import okhttp3.*;
import static org.junit.Assert.*;

public class StartupSegmentTest {
    private static final IndexedTransport.Policy POLICY = new IndexedTransport.Policy() {
        public boolean trusted(String host) { return false; }
        public Map<String,String> headers(HttpUrl u) { return Collections.emptyMap(); }
    };

    private static IndexedDashCore.Track track(String path) {
        return new IndexedDashCore.Track(Collections.singletonList("https://origin.example/" + path),
                32000, null, "0-15", "16-71");
    }

    private static Response fixture(Interceptor.Chain chain) {
        byte[] file = new byte[473];
        ByteBuffer.wrap(file).putInt(8).putInt(0x66747970).putInt(8).putInt(0x6d6f6f76)
                .put(DashIndexTest.sidx(0, 0, 0, 2));
        Arrays.fill(file, 72, 272, (byte) 1);
        Arrays.fill(file, 272, 473, (byte) 2);
        String extent = chain.request().header("Range").substring(6);
        String[] range = extent.split("-");
        byte[] bytes = Arrays.copyOfRange(file, Integer.parseInt(range[0]), Integer.parseInt(range[1]) + 1);
        return new Response.Builder().request(chain.request()).protocol(Protocol.HTTP_1_1)
                .message("fixture").code(206).header("Content-Range", "bytes " + extent + "/473")
                .body(ResponseBody.create(null, bytes)).build();
    }

    private static byte[] get(IndexedDashCore core, String path) throws IOException {
        String url = core.url().replace("manifest.mpd", path);
        try (Response response = new OkHttpClient().newCall(new Request.Builder().url(url).build()).execute()) {
            assertEquals(200, response.code());
            return response.body().bytes();
        }
    }

    @Test public void bothTracksOverlapBeforeManifestAndReuseResponses() throws Exception {
        CountDownLatch started = new CountDownLatch(2), release = new CountDownLatch(1);
        AtomicInteger requests = new AtomicInteger(), hits = new AtomicInteger();
        OkHttpClient origin = new OkHttpClient.Builder().addInterceptor(chain -> {
            if ("bytes=72-472".equals(chain.request().header("Range"))) {
                requests.incrementAndGet();
                started.countDown();
                try {
                    if (!release.await(5, TimeUnit.SECONDS)) throw new IOException("timeout");
                } catch (InterruptedException e) { throw new IOException(e); }
            }
            return fixture(chain);
        }).build();
        try (IndexedDashCore core = new IndexedDashCore(track("v"), track("a"), 2000, 0,
                (name,v,id,x,y,z) -> { if (name.equals("startup_hit")) hits.incrementAndGet(); }, origin, POLICY)) {
            assertTrue(started.await(3, TimeUnit.SECONDS));
            assertTrue(new String(get(core, "manifest.mpd"), "UTF-8").contains("SegmentList"));
            release.countDown();
            for (String path : Arrays.asList("v.mp4/", "a.m4a/")) {
                assertEquals(16, get(core, path + "init.mp4").length);
                assertEquals(200, get(core, path + "s0.m4s").length);
                assertEquals(2, get(core, path + "s1.m4s")[0]);
            }
            assertEquals(2, requests.get());
            assertEquals(2, hits.get());
        } finally { release.countDown(); }
    }

    @Test public void startupProbeDoesNotConsumeResumeResponse() throws Exception {
        AtomicInteger targets = new AtomicInteger(), hits = new AtomicInteger();
        OkHttpClient origin = new OkHttpClient.Builder().addInterceptor(chain -> {
            if ("bytes=272-472".equals(chain.request().header("Range"))) targets.incrementAndGet();
            return fixture(chain);
        }).build();
        try (IndexedDashCore core = new IndexedDashCore(track("v"), track("a"), 2000, 1000,
                (name,v,id,x,y,z) -> { if (name.equals("startup_hit")) hits.incrementAndGet(); }, origin, POLICY)) {
            assertEquals(1, get(core, "v.mp4/s0.m4s")[0]);
            assertEquals(2, get(core, "v.mp4/s1.m4s")[0]);
            assertEquals(2, get(core, "a.m4a/s1.m4s")[0]);
            assertEquals(2, targets.get());
            assertEquals(2, hits.get());
        }
    }

    @Test public void failedSpeculationRetriesOnDemand() throws Exception {
        AtomicInteger video = new AtomicInteger();
        OkHttpClient origin = new OkHttpClient.Builder().addInterceptor(chain -> {
            if (chain.request().url().encodedPath().equals("/v")
                    && "bytes=72-472".equals(chain.request().header("Range"))
                    && video.incrementAndGet() == 1) throw new IOException("fixture");
            return fixture(chain);
        }).build();
        try (IndexedDashCore core = new IndexedDashCore(track("v"), track("a"), 2000, 0, null, origin, POLICY)) {
            assertEquals(1, get(core, "v.mp4/s0.m4s")[0]);
            assertEquals(2, video.get());
        }
    }

    @Test public void partialRequestUsesExactRangeInsteadOfPrefetchedBody() throws Exception {
        OkHttpClient origin = new OkHttpClient.Builder().addInterceptor(StartupSegmentTest::fixture).build();
        try (IndexedDashCore core = new IndexedDashCore(track("v"), track("a"), 2000, null, origin, POLICY)) {
            String url = core.url().replace("manifest.mpd", "v.mp4/s0.m4s");
            Request request = new Request.Builder().url(url).header("Range", "bytes=15-24").build();
            try (Response response = new OkHttpClient().newCall(request).execute()) {
                assertEquals(206, response.code());
                assertEquals("bytes 15-24/200", response.header("Content-Range"));
                assertEquals(10, response.body().bytes().length);
            }
        }
    }

    @Test public void timelineUsesEarliestAndVariableDurations() throws Exception {
        DashIndex.Sidx index = DashIndex.parse(DashIndexTest.sidx(0, 0, 24000, 2), 16, 473);
        assertEquals(0, StartupSegment.locate(index, 1499));
        assertEquals(1, StartupSegment.locate(index, 1500));
        assertEquals(1, StartupSegment.locate(index, 2500));
        assertEquals(-1, StartupSegment.locate(index, 2501));
    }

    @Test public void closeCancelsBothUnclaimedCalls() throws Exception {
        CountDownLatch started = new CountDownLatch(2), cancelled = new CountDownLatch(2);
        OkHttpClient origin = new OkHttpClient.Builder().addInterceptor(chain -> {
            if ("bytes=72-472".equals(chain.request().header("Range"))) {
                started.countDown();
                try {
                    while (!chain.call().isCanceled()) Thread.sleep(10);
                } catch (InterruptedException ignored) { }
                if (chain.call().isCanceled()) cancelled.countDown();
                throw new IOException("stopped");
            }
            return fixture(chain);
        }).build();
        try (IndexedDashCore core = new IndexedDashCore(track("v"), track("a"), 2000, 0, null, origin, POLICY)) {
            assertTrue(started.await(3, TimeUnit.SECONDS));
        }
        assertTrue(cancelled.await(3, TimeUnit.SECONDS));
    }
}
