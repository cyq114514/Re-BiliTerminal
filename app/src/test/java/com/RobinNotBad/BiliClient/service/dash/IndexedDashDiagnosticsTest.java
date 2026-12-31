package com.RobinNotBad.BiliClient.service.dash;

import org.junit.Test;
import java.io.IOException;
import java.nio.ByteBuffer;
import java.net.Proxy;
import java.util.*;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import okhttp3.*;
import static org.junit.Assert.*;

/** Real local HTTP entry point, in-memory deterministic origin; no external media or credentials. */
public class IndexedDashDiagnosticsTest {
    private static final int INIT = 16;
    private static final int HEADER = INIT + 32 + 36;
    private static final int[] SIZES = {120, 17, 376};
    private static final IndexedTransport.Policy POLICY = new IndexedTransport.Policy() {
        public boolean trusted(String h) { return false; }
        public Map<String,String> headers(HttpUrl u) { return Collections.emptyMap(); }
    };
    private static byte[] media(int scale, int earliest, int... durations) {
        byte[] data = new byte[HEADER + SIZES[0] + SIZES[1] + SIZES[2]];
        ByteBuffer out = ByteBuffer.wrap(data);
        out.putInt(8).putInt(0x66747970).putInt(8).putInt(0x6d6f6f76);
        out.putInt(HEADER - INIT).putInt(0x73696478).putInt(0).putInt(1).putInt(scale);
        out.putInt(earliest).putInt(0).putShort((short)0).putShort((short)durations.length);
        for (int i=0; i<durations.length; i++) out.putInt(SIZES[i]).putInt(durations[i]).putInt(0);
        for (int i=HEADER; i<data.length; i++) data[i] = (byte)(i*31+7);
        return data;
    }
    private static IndexedDashCore.Track track(boolean video) {
        return new IndexedDashCore.Track(Collections.singletonList("https://fixture.invalid/" + (video ? "v" : "a")),
                64000, video ? "avc1.42C01E" : "mp4a.40.2", "0-15", "16-" + (HEADER-1));
    }
    private static byte[] get(OkHttpClient client, String url, String range) throws IOException {
        Request.Builder request = new Request.Builder().url(url);
        if (range != null) request.header("Range", range);
        try (Response reply = client.newCall(request.build()).execute()) {
            assertEquals(range == null ? 200 : 206, reply.code());
            return reply.body().bytes();
        }
    }
    private static final class Event {
        final String name;
        final boolean video;
        final long request,a,b,c;
        Event(String n, boolean v, long id, long x, long y, long z) {
            name=n; video=v; request=id; a=x; b=y; c=z;
        }
    }
    private static Event find(List<Event> log, String name, boolean video, long request) {
        synchronized (log) {
            for (Event e : log)
                if (e.video==video && name.equals(e.name) && (request<0 || request==e.request)) return e;
        }
        throw new AssertionError("missing " + name + " " + video + " " + request);
    }
    private static void values(Event e, long a, long b, long c) {
        assertEquals(a,e.a); assertEquals(b,e.b); assertEquals(c,e.c);
    }
    @Test public void identicalHttpAndExactWitnessInBothLanes() throws Exception {
        for (boolean parallel : new boolean[]{false, true}) {
            assertArrayEquals(exercise(parallel, false), exercise(parallel, true));
        }
    }
    private static byte[] exercise(boolean parallel, boolean capture) throws Exception {
        byte[] video = media(1000, 500, 119250, 250, 284000);
        byte[] audio = media(48000, 0, 5760000, 2400000, 11232000);
        List<Event> events = Collections.synchronizedList(new ArrayList<>());
        CountDownLatch ends = new CountDownLatch(2);
        OkHttpClient upstream = new OkHttpClient.Builder().addInterceptor(chain -> {
            Request req = chain.request();
            String[] range = req.header("Range").substring(6).split("-");
            int first = Integer.parseInt(range[0]), last = Integer.parseInt(range[1]);
            byte[] data = "/v".equals(req.url().encodedPath()) ? video : audio;
            return new Response.Builder().request(req).protocol(Protocol.HTTP_1_1).code(206)
                    .message("Partial Content").header("Content-Range", "bytes "+first+"-"+last+"/"+data.length)
                    .header("ETag", "\"fixture\"").body(ResponseBody.create(null, Arrays.copyOfRange(data,first,last+1))).build();
        }).build();
        IndexedDashCore.Listener listener = capture ? (n,v,id,x,y,z)-> {
            events.add(new Event(n,v,id,x,y,z));
            if ("local_end".equals(n)) ends.countDown();
        } : null;
        OkHttpClient local = new OkHttpClient.Builder().proxy(Proxy.NO_PROXY).readTimeout(5,TimeUnit.SECONDS).build();
        try (IndexedDashCore core = new IndexedDashCore(track(true),track(false),404000,listener,upstream,POLICY,parallel,0)) {
            byte[] manifest = get(local,core.url(),null);
            String base = core.url().replace("manifest.mpd","");
            byte[] tiny = get(local,base+"v.mp4/s1.m4s",null);
            byte[] audioSlice = get(local,base+"a.m4a/s1.m4s","bytes=1-3");
            assertArrayEquals(Arrays.copyOfRange(video,HEADER+120,HEADER+137),tiny);
            assertArrayEquals(Arrays.copyOfRange(audio,HEADER+121,HEADER+124),audioSlice);
            if (!capture) {
                assertTrue(events.isEmpty());
                return manifest;
            }
            assertTrue("local completion witness", ends.await(5,TimeUnit.SECONDS));
            for (boolean trackVideo : new boolean[]{true,false}) {
                values(find(events,"presentation_declared",trackVideo,-1),404000,0,0);
                values(find(events,"index_timing",trackVideo,-1),trackVideo?1000:48000,
                        trackVideo?500:0,trackVideo?403500:19392000);
                values(find(events,"index_extent",trackVideo,-1),trackVideo?404000:19392000,video.length,3);
                values(find(events,"index_tail",trackVideo,-1),HEADER+137,video.length-1,2);
                Event begin=find(events,"local_begin",trackVideo,-1);
                values(begin,HEADER+120,HEADER+136,1);
                Event range=find(events,"local_range",trackVideo,begin.request);
                values(range,HEADER+120+(trackVideo?0:1),HEADER+120+(trackVideo?16:3),trackVideo?0:1);
                Event end=find(events,"local_end",trackVideo,begin.request);
                assertEquals(trackVideo?200:206,end.a);
                assertEquals(trackVideo?17:3,end.b);
            }
            return manifest;
        } finally {
            upstream.connectionPool().evictAll();
            local.connectionPool().evictAll();
        }
    }
}
