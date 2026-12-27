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

import okhttp3.HttpUrl;
import okhttp3.OkHttpClient;
import okhttp3.Protocol;
import okhttp3.Request;
import okhttp3.Response;
import okhttp3.ResponseBody;
import okio.Buffer;
import okio.ForwardingSource;
import okio.Okio;

import static org.junit.Assert.*;

/** Exercise the public loopback segment URLs, with an in-memory origin held one byte either side of a boundary. */
public class AdjacentRangeBoundaryTest {
    private static final int SIZE = 4096;
    private static final int HEADER = 8 + 32 + 12 * 12;

    @Test public void fullSuccessorIsReadableWhileThirdFragmentIsBlocked() throws Exception {
        exercise(SIZE, 1);
    }

    @Test public void missingLastByteRequiresIndependentRange() throws Exception {
        exercise(SIZE - 1, 2);
    }

    private static void exercise(int published, int expectedRequests) throws Exception {
        byte[] data = new byte[HEADER + 12 * SIZE];
        ByteBuffer b = ByteBuffer.wrap(data);
        b.putInt(8).putInt(0x66747970); // ftyp
        b.putInt(HEADER - 8).putInt(0x73696478).putInt(0).putInt(1).putInt(1000);
        b.putInt(0).putInt(0).putInt(12);
        for (int i = 0; i < 12; i++) b.putInt(SIZE).putInt(500).putInt(0);
        for (int i = HEADER; i < data.length; i++) data[i] = (byte)(1 + i % 127);

        CountDownLatch blocked = new CountDownLatch(1);
        CountDownLatch release = new CountDownLatch(1);
        AtomicInteger requests = new AtomicInteger();
        int start = HEADER + 4 * SIZE; // outside the startup window
        OkHttpClient origin = new OkHttpClient.Builder().addInterceptor(chain -> {
            Request req = chain.request();
            String[] range = req.header("Range").substring(6).split("-");
            int lo = Integer.parseInt(range[0]), hi = Integer.parseInt(range[1]);
            int length = hi - lo + 1;
            boolean hold = lo >= start && requests.incrementAndGet() == 1;
            if (hold && (lo != start || length != 4 * SIZE)) throw new IOException("unexpected adjacent extent");
            Buffer source = new Buffer().write(data, lo, length);
            ForwardingSource stream = new ForwardingSource(source) {
                int remaining = SIZE + published;
                @Override public long read(Buffer sink, long count) throws IOException {
                    if (!hold) return super.read(sink, count);
                    if (remaining == 0) {
                        // The proxy cannot arrive here until it has consumed the preceding read.
                        blocked.countDown();
                        try {
                            if (!release.await(15, TimeUnit.SECONDS)) throw new IOException("release timeout");
                        } catch (InterruptedException e) {
                            Thread.currentThread().interrupt();
                            throw new IOException(e);
                        }
                        return -1; // deliberately truncate the unrelated suffix
                    }
                    long n = super.read(sink, Math.min(count, remaining));
                    if (n > 0) remaining -= (int)n;
                    return n;
                }
            };
            return new Response.Builder().request(req).protocol(Protocol.HTTP_1_1)
                    .code(206).message("Partial Content")
                    .header("Content-Range", "bytes " + lo + "-" + hi + "/" + data.length)
                    .body(ResponseBody.create(null, length, Okio.buffer(stream))).build();
        }).build();
        IndexedTransport.Policy policy = new IndexedTransport.Policy() {
            public boolean trusted(String host) { return false; }
            public Map<String,String> headers(HttpUrl url) { return Collections.emptyMap(); }
        };
        OkHttpClient local = new OkHttpClient.Builder().proxy(java.net.Proxy.NO_PROXY)
                .readTimeout(5, TimeUnit.SECONDS).build();
        try (IndexedDashCore core = new IndexedDashCore(track(true), track(false), 6000, null, origin, policy)) {
            try {
                String base = core.url().replace("manifest.mpd", "v.mp4/s");
                assertArrayEquals(Arrays.copyOfRange(data, start, start + SIZE), get(local, base + "4.m4s"));
                assertTrue("producer did not reach byte boundary", blocked.await(5, TimeUnit.SECONDS));
                assertArrayEquals(Arrays.copyOfRange(data, start + SIZE, start + 2 * SIZE), get(local, base + "5.m4s"));
                assertEquals("unexpected upstream media requests", expectedRequests, requests.get());
            } finally {
                release.countDown();
            }
        } finally {
            local.connectionPool().evictAll();
        }
    }

    private static IndexedDashCore.Track track(boolean video) {
        return new IndexedDashCore.Track(Collections.singletonList("https://fixture.invalid/" + (video ? "v" : "a")),
                64000, video ? "avc1.42C01E" : "mp4a.40.2", "0-7", "8-" + (HEADER - 1));
    }

    private static byte[] get(OkHttpClient client, String url) throws IOException {
        try (Response response = client.newCall(new Request.Builder().url(url).build()).execute()) {
            assertEquals(200, response.code());
            return response.body().bytes();
        }
    }
}
