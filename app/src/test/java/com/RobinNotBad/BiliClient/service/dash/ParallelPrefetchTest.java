package com.RobinNotBad.BiliClient.service.dash;

import java.io.*;
import java.net.URL;
import java.nio.ByteBuffer;
import java.util.*;
import java.util.concurrent.*;
import java.util.concurrent.atomic.*;
import okhttp3.*;
import okio.*;
import org.junit.Test;
import static org.junit.Assert.*;

public class ParallelPrefetchTest {
    private static final IndexedTransport.Policy POLICY=new IndexedTransport.Policy(){
        public boolean trusted(String h){return false;}
        public Map<String,String> headers(HttpUrl u){return Collections.emptyMap();}
    };
    private static final int INIT=16;
    private static byte[] media(int... durations) {
        int sid=32+12*durations.length;
        byte[] bytes=new byte[INIT+sid+durations.length*65536];ByteBuffer b=ByteBuffer.wrap(bytes);
        b.putInt(8).putInt(0x66747970).putInt(8).putInt(0x6d6f6f76); // ftyp/moov
        b.putInt(sid).putInt(0x73696478).putInt(0).putInt(1).putInt(1000).putInt(0).putInt(0);
        b.putShort((short)0).putShort((short)durations.length);
        for(int d:durations)b.putInt(65536).putInt(d).putInt(0);
        for(int i=b.position();i<bytes.length;i++)bytes[i]=(byte)(i*31+7);
        return bytes;
    }
    private static final class Harness implements Closeable{
        final byte[] v=media(4000,4000,4000),a=media(2000,2000,2000,2000,2000,2000);
        final List<String> counts=Collections.synchronizedList(new ArrayList<>());
        final CountDownLatch both=new CountDownLatch(2), gate=new CountDownLatch(1);
        final CountDownLatch videoRead = new CountDownLatch(1), audioRead = new CountDownLatch(1);
        final AtomicInteger denies=new AtomicInteger(),plans=new AtomicInteger(),handoffs=new AtomicInteger(),platformFallbacks=new AtomicInteger();
        final IndexedDashCore core;
        int off(byte[] b){return INIT+ByteBuffer.wrap(b,INIT,4).getInt();}
        IndexedDashCore.Track track(String name,byte[] b){
            return new IndexedDashCore.Track(Collections.singletonList("https://media.example/"+name),1024,"avc1","0-15","16-"+(off(b)-1));
        }
        Harness(boolean enable,boolean slow,boolean fail)throws Exception{this(enable,slow,fail,28);}
        Harness(boolean enable,boolean slow,boolean fail,int sdk)throws Exception{
            this(enable, slow, fail, sdk, false);
        }
        Harness(boolean enable,boolean slow,boolean fail,int sdk,boolean pinReadsUntilShutdown)throws Exception{
            OkHttpClient client=new OkHttpClient.Builder().addInterceptor(ch->{
                String name=ch.request().url().encodedPath().substring(1);byte[] b=name.equals("v")?v:a;
                String[] pair=ch.request().header("Range").substring(6).split("-");
                int left=Integer.parseInt(pair[0]),right=Integer.parseInt(pair[1]);
                counts.add(name+":"+left+"-"+right);
                int code=206;
                if(left>=off(b)){
                    both.countDown();
                    if(fail && name.equals("v") && denies.getAndIncrement()==0)code=403;
                }
                final Buffer buffer=new Buffer().write(b,left,right-left+1);
                final int length=right-left+1;
                BufferedSource s=Okio.buffer(new ForwardingSource(buffer){
                    int total;
                    @Override public long read(Buffer sink,long n)throws IOException{
                        if(slow && left>=off(b) && total>=8192)try{
                            if (pinReadsUntilShutdown) {
                                (name.equals("v") ? videoRead : audioRead).countDown();
                                // A fake origin has no real socket: Call.cancel() cannot release this gate.
                                // The lane's shutdownNow interrupts it; test cleanup releases it on failures.
                                gate.await();
                            } else if(!gate.await(5,TimeUnit.SECONDS))throw new IOException("test gate timed out");
                        }catch(InterruptedException e){throw new IOException(e);}
                        long count=super.read(sink,Math.min(n,8192));if(count>0)total+=count;return count;
                    }
                });
                ResponseBody body=new ResponseBody(){
                    public MediaType contentType(){return null;}
                    public long contentLength(){return length;}
                    public BufferedSource source(){return s;}
                };
                return new Response.Builder().request(ch.request()).protocol(Protocol.HTTP_1_1)
                    .message("fixture").code(code).header("ETag","\"fixed\"")
                    .header("Content-Range","bytes "+left+"-"+right+"/"+b.length).body(body).build();
            }).build();
            core=new IndexedDashCore(track("v",v),track("a",a),12000,(name,video,id,x,y,z)->{
                if("prefetch_plan".equals(name))plans.incrementAndGet();
                if("prefetch_interactive_fallback".equals(name))handoffs.incrementAndGet();
                if("parallel_platform_fallback".equals(name))platformFallbacks.incrementAndGet();
            },client,POLICY,enable,0,sdk);
            if (!pinReadsUntilShutdown) requireIndexedManifest();
        }
        void requireIndexedManifest() throws IOException {
            assertTrue(new String(get("manifest.mpd"),"UTF-8").contains("SegmentTimeline"));
        }
        byte[] get(String suffix)throws IOException {
            String url=core.url().replace("manifest.mpd",suffix);
            java.net.URLConnection c=new URL(url).openConnection();c.setReadTimeout(3000);
            try(InputStream in=c.getInputStream(); ByteArrayOutputStream b=new ByteArrayOutputStream()){
                byte[] buf=new byte[8192];int n;while((n=in.read(buf))!=-1)b.write(buf,0,n);return b.toByteArray();
            }
        }
        int count(String prefix){int n=0;synchronized(counts){for(String s:counts)if(s.startsWith(prefix))n++;}return n;}
        public void close(){gate.countDown();core.close();}
    }
    @Test public void listenerWorkerFailureWithBoundFlightsDoesNotStartAnyCleanupThread() throws Exception {
        try (Harness h = new Harness(true, true, false, 30, true); Closeable cleanup = releaseAfterAssertions(h)) {
            // Issue the request that starts the pinned flights only after both cleanup owners are registered.
            h.requireIndexedManifest();
            assertTrue("video did not reach bound body read", h.videoRead.await(5, TimeUnit.SECONDS));
            assertTrue("audio did not reach bound body read", h.audioRead.await(5, TimeUnit.SECONDS));
            List<Call> bound;
            synchronized (h.core.media) { bound = new ArrayList<>(h.core.media.active); }
            assertEquals(2, bound.size());
            for (Call call : bound) assertFalse(call.isCanceled());

            AtomicReference<Thread> listener = new AtomicReference<>();
            AtomicReference<Throwable> uncaught = new AtomicReference<>();
            AtomicInteger extraStarts = new AtomicInteger();
            CountDownLatch attempted = new CountDownLatch(1);
            OutOfMemoryError unavailable = new OutOfMemoryError("pthread_create (1040KB stack) failed: Try again");
            // Once the acceptor's worker start fails, reject any further child it attempts to
            // construct (including the default ThreadFactory of a lazy cancellation executor).
            // No process-wide thread/heap limit or default uncaught handler is modified.
            InheritableThreadLocal<Boolean> noMoreChildren = new InheritableThreadLocal<Boolean>() {
                @Override protected Boolean childValue(Boolean parentValue) {
                    extraStarts.incrementAndGet();
                    throw unavailable;
                }
            };
            h.core.workers.setThreadFactory(task -> {
                Thread caller = Thread.currentThread();
                listener.set(caller);
                caller.setUncaughtExceptionHandler((t, e) -> uncaught.set(e));
                Thread worker = new Thread(task) {
                    @Override public synchronized void start() {
                        attempted.countDown();
                        throw unavailable;
                    }
                };
                noMoreChildren.set(true);  // affects this acceptor only; it exits in this test
                return worker;
            });
            try (java.net.Socket peer = new java.net.Socket("127.0.0.1", h.core.server.getLocalPort())) {
                peer.setSoTimeout(5000);
                assertTrue(attempted.await(3, TimeUnit.SECONDS));
                listener.get().join(5000);
                assertFalse(listener.get().isAlive());
                assertEquals("teardown attempted another child thread", 0, extraStarts.get());
                assertNull(uncaught.get());
                assertEquals(-1, peer.getInputStream().read());
                assertTrue(h.core.server.isClosed());
                assertTrue(h.core.workers.isShutdown());
                assertTrue(h.core.prep.isShutdown());
                for (Call call : bound) assertTrue("active origin call not canceled", call.isCanceled());
                for (boolean video : new boolean[]{true, false})
                    assertTrue(h.core.parallel.lane(video).worker.awaitTermination(5, TimeUnit.SECONDS));
                assertTrue("cancellation executor left open", cancellationExecutor(h).isShutdown());
            }
        }
    }

    // Test-only inspection: no public executor hook in production.
    private static ExecutorService cancellationExecutor(Harness h) throws ReflectiveOperationException {
        java.lang.reflect.Field field = ParallelPrefetch.class.getDeclaredField("cancels");
        field.setAccessible(true);
        return (ExecutorService) field.get(h.core.parallel);
    }

    // An unfixed implementation may strand a blocked reader or executor. Dispose of it AFTER
    // assertions, including on failure, so an intentional old-version negative can finish.
    private static Closeable releaseAfterAssertions(Harness h) throws ReflectiveOperationException {
        ExecutorService cancels = cancellationExecutor(h);
        return () -> {
            h.gate.countDown();
            try { h.core.parallel.lane(true).worker.shutdownNow(); }
            finally {
                try { h.core.parallel.lane(false).worker.shutdownNow(); }
                finally { cancels.shutdownNow(); }
            }
        };
    }
    @Test public void offKeepsMainStartupPrewarmWithoutExperimentalPlanning()throws Exception{
        try(Harness h=new Harness(false,false,false)){
            assertTrue(h.both.await(2,TimeUnit.SECONDS));
            assertEquals(4,h.counts.size()); // two indexes and the two existing startup responses
            assertEquals(0,h.plans.get());
            assertArrayEquals(Arrays.copyOfRange(h.a,h.off(h.a),h.off(h.a)+65536),h.get("a.m4a/s0.m4s"));
        }
    }
    @Test public void kitkatSavedOptInAndBaselineShareIdenticalRequestPath()throws Exception {
        assertFalse(IndexedDashCore.isParallelSupported(19));assertFalse(IndexedDashCore.isParallelSupported(20));
        assertTrue(IndexedDashCore.isParallelSupported(21));assertTrue(IndexedDashCore.isParallelSupported(28));
        try(Harness requested=new Harness(true,false,false,19);Harness off=new Harness(false,false,false,19)){
            assertNull(requested.core.parallel);
            assertEquals(1,requested.platformFallbacks.get());assertEquals(0,off.platformFallbacks.get());
            assertTrue(requested.both.await(2,TimeUnit.SECONDS));
            assertTrue(off.both.await(2,TimeUnit.SECONDS));
            assertEquals(4,requested.counts.size());assertEquals(4,off.counts.size());
            requested.core.startupSeekTarget(4000);requested.core.seekTarget(6000);
            assertArrayEquals(off.get("v.mp4/s0.m4s"),requested.get("v.mp4/s0.m4s"));
            assertArrayEquals(off.get("a.m4a/s2.m4s"),requested.get("a.m4a/s2.m4s"));
            assertEquals(0,requested.plans.get());assertEquals(0,requested.handoffs.get());
            ArrayList<String> a=new ArrayList<>(requested.counts),b=new ArrayList<>(off.counts);
            Collections.sort(a);Collections.sort(b);assertEquals(b,a);
        }
    }
    @Test public void startsBothBeforeDemandAndStreamsWithoutWaitingForWholeBody()throws Exception{
        try(Harness h=new Harness(true,true,false)){
            assertTrue(h.both.await(2,TimeUnit.SECONDS));
            java.net.URLConnection c=new URL(h.core.url().replace("manifest.mpd","a.m4a/s0.m4s")).openConnection();
            c.setReadTimeout(1000);
            try(InputStream in=c.getInputStream()){
                assertEquals(h.a[h.off(h.a)]&255,in.read()); // tail gate still closed
                h.gate.countDown();
                int count=1;byte[] buf=new byte[8192];int n;while((n=in.read(buf))!=-1)count+=n;
                assertEquals(65536,count);
            }
            assertEquals(1,h.count("a:"+h.off(h.a)+"-"));
            // The 4-second video part was partially prefetched. No second fetch of its prefix.
            assertArrayEquals(Arrays.copyOfRange(h.v,h.off(h.v),h.off(h.v)+65536),h.get("v.mp4/s0.m4s"));
            assertEquals(1,h.count("v:"+h.off(h.v)+"-"));
            assertEquals(1,h.count("v:"+(h.off(h.v)+32768)+"-"));
            assertEquals(5,h.counts.size()); // two indexes, two prefetches, one video tail
        }
    }
    @Test public void rapidSeeksCannotTruncateAClaimedResponse() throws Exception {
        try(Harness h=new Harness(true,true,false)){
            assertTrue(h.both.await(2,TimeUnit.SECONDS));
            java.net.URLConnection c=new URL(h.core.url().replace("manifest.mpd","a.m4a/s0.m4s")).openConnection();
            c.setReadTimeout(1500);
            try(InputStream in=c.getInputStream();ByteArrayOutputStream received=new ByteArrayOutputStream()){
                // Receiving the first byte proves an already-sent 200 header and an attached client.
                assertEquals(h.a[h.off(h.a)]&255,in.read());
                received.write(h.a[h.off(h.a)]);
                h.core.seekTarget(8500);h.core.seekTarget(4500);h.core.seekTarget(10500);h.core.seekTarget(6500);
                h.gate.countDown();
                byte[] buffer=new byte[8192];int n;while((n=in.read(buffer))!=-1)received.write(buffer,0,n);
                assertArrayEquals(Arrays.copyOfRange(h.a,h.off(h.a),h.off(h.a)+65536),received.toByteArray());
            }
            assertArrayEquals(Arrays.copyOfRange(h.a,h.off(h.a)+3*65536,h.off(h.a)+4*65536),h.get("a.m4a/s3.m4s"));
            assertArrayEquals(Arrays.copyOfRange(h.v,h.off(h.v)+65536,h.off(h.v)+2*65536),h.get("v.mp4/s1.m4s"));
        }
    }
    @Test public void explicitSeekStopsExperimentWithoutExtraJumpOrRearming()throws Exception {
        try(Harness h=new Harness(true,false,false)){
            assertTrue(h.both.await(2,TimeUnit.SECONDS));assertEquals(2,h.plans.get());
            h.core.seekTarget(6000);
            h.core.seekTarget(2500);
            h.core.startupSeekTarget(8500);
            assertArrayEquals(Arrays.copyOfRange(h.a,h.off(h.a)+4*65536,h.off(h.a)+5*65536),h.get("a.m4a/s4.m4s"));
            assertTrue(h.core.interactiveDemandOnly);assertEquals(2,h.plans.get());assertEquals(1,h.handoffs.get());
        }
    }
    @Test public void seekMatchesEachTrackTimelineNotOrdinalAndRepeatedTargetDeduplicates()throws Exception{
        try(Harness h=new Harness(true,false,false)){
            h.core.startupSeekTarget(8500);
            assertArrayEquals(Arrays.copyOfRange(h.a,h.off(h.a)+4*65536,h.off(h.a)+5*65536),h.get("a.m4a/s4.m4s"));
            h.core.startupSeekTarget(8900);
            assertArrayEquals(Arrays.copyOfRange(h.v,h.off(h.v)+2*65536,h.v.length),h.get("v.mp4/s2.m4s"));
            assertEquals(1,h.count("v:"+(h.off(h.v)+2*65536)+"-"));
            assertEquals(1,h.count("a:"+(h.off(h.a)+4*65536)+"-"));
        }
    }
    @Test public void repeatedTargetDoesNotRestartPrefetchAfterForegroundTakesOverQueuedRange()throws Exception{
        try(Harness h=new Harness(true,false,false)){
            assertTrue(h.both.await(2,TimeUnit.SECONDS));
            CountDownLatch occupied=new CountDownLatch(1),unblock=new CountDownLatch(1);
            h.core.parallel.lane(false).worker.execute(()->{
                occupied.countDown();
                try {unblock.await();} catch(InterruptedException e){Thread.currentThread().interrupt();}
            });
            try {
                assertTrue(occupied.await(2,TimeUnit.SECONDS));
                h.core.startupSeekTarget(8500);
                int first=h.off(h.a)+4*65536;
                // The matching prefetch is queued, so the decoder must not wait for it.
                assertArrayEquals(Arrays.copyOfRange(h.a,first,first+65536),h.get("a.m4a/s4.m4s"));
                assertEquals(1,h.count("a:"+first+"-"));
                assertEquals(4,h.plans.get());
                h.core.startupSeekTarget(8900); // same normalized audio and video ranges
                assertEquals(4,h.plans.get());
                h.core.startupSeekTarget(4100); // a different range on both tracks
                assertEquals(6,h.plans.get());
            } finally {unblock.countDown();}
        }
    }
    @Test public void refusedSpeculationFallsBackToVerifiedDemandAndCloseIsIdempotent()throws Exception{
        try(Harness h=new Harness(true,false,true)){
            assertTrue(h.both.await(2,TimeUnit.SECONDS));
            assertArrayEquals(Arrays.copyOfRange(h.v,h.off(h.v),h.off(h.v)+65536),h.get("v.mp4/s0.m4s"));
            h.core.close();h.core.close();
        }
    }
}
