package com.RobinNotBad.BiliClient.service.dash;

import java.io.IOException;
import java.util.*;
import java.util.concurrent.atomic.AtomicInteger;
import okhttp3.*;
import org.junit.Test;
import static org.junit.Assert.*;

public final class IndexedTransportTest {
    private static final IndexedTransport.Policy POLICY = new IndexedTransport.Policy() {
        public boolean trusted(String host) {return host.equals("mirror.example");}
        public Map<String,String> headers(HttpUrl u) {return Collections.singletonMap("Cookie","test-only");}
    };
    private static Response reply(Interceptor.Chain chain,int code,String... h) {
        Response.Builder b=new Response.Builder().request(chain.request()).protocol(Protocol.HTTP_1_1)
                .message("fixture").code(code).body(ResponseBody.create(null,new byte[]{1,2}));
        for(int i=0;i<h.length;i+=2)b.header(h[i],h[i+1]);
        return b.build();
    }
    private static IndexedTransport client(Interceptor i) {return new IndexedTransport(new OkHttpClient.Builder().addInterceptor(i).build(),POLICY,null);}
    private static IndexedTransport.Track track(String... urls)throws IOException{return new IndexedTransport.Track(true,Arrays.asList(urls),POLICY);}
    private static void failed(IndexedTransport c, IndexedTransport.Track t) {
        try(IndexedTransport.Reply ignored=c.open(t,0,1)){fail("expected failure");}catch(IOException expected){}
        assertTrue(c.active.isEmpty());
    }
    @Test public void closingIndexedCoreWakesExistingListenerAndReleasesWorkers() throws Exception {
        IndexedDashCore.Track track = new IndexedDashCore.Track(
                Collections.singletonList("https://mirror.example/movie"), 100000, "", "", "");
        OkHttpClient fake = new OkHttpClient.Builder()
                .addInterceptor(chain -> { throw new IOException("offline fixture"); }).build();
        try (IndexedDashCore core = new IndexedDashCore(track, track, 60000, null, fake, POLICY);
             java.net.Socket peer = new java.net.Socket("127.0.0.1", core.server.getLocalPort())) {
            peer.setSoTimeout(5000);
            core.close();
            core.close();
            assertTrue(core.server.isClosed());
            assertTrue(core.prep.awaitTermination(5, java.util.concurrent.TimeUnit.SECONDS));
            assertTrue(core.workers.awaitTermination(5, java.util.concurrent.TimeUnit.SECONDS));
            // A queued connection can reset instead of returning EOF when the listener closes.
            try { assertEquals(-1, peer.getInputStream().read()); }
            catch (java.net.SocketException reset) { /* also closed */ }
            assertTrue(core.index.active.isEmpty());
            assertTrue(core.media.active.isEmpty());
        }
    }
    @Test public void pooledRetryCannotCoverTlsTimeoutOrInvalidMedia() {
        assertTrue(IndexedTransport.staleSocket(new java.net.SocketException("closed")));
        assertTrue(IndexedTransport.staleSocket(new IOException("read",new java.io.EOFException())));
        assertFalse(IndexedTransport.staleSocket(new java.net.SocketTimeoutException()));
        javax.net.ssl.SSLHandshakeException tls=new javax.net.ssl.SSLHandshakeException("certificate rejected");
        tls.initCause(new java.io.EOFException());
        assertFalse(IndexedTransport.staleSocket(tls));
        assertFalse(IndexedTransport.staleSocket(new IOException("range unavailable")));
        assertFalse(IndexedTransport.staleSocket(new IOException("representation changed")));
    }
    @Test public void validatesVirtualRangeAndRefusesOverflow(){
        assertArrayEquals(new long[]{3,9},IndexedDashCore.bounds("bytes=3-",10));
        assertArrayEquals(new long[]{9,9},IndexedDashCore.bounds("bytes=9-11",10));
        assertNull(IndexedDashCore.bounds("bytes=10-",10));
        assertNull(IndexedDashCore.bounds("bytes=9223372036854775808-",-1));
        assertNull(IndexedDashCore.bounds("bytes=0-1,4-9",10));
    }
    @Test public void executableIoFailureAndRejectedRedirectLeaveNoInFlightCalls()throws Exception {
        try(IndexedTransport c=client(chain->{throw new IOException("test interruption");})) {
            failed(c,track("https://origin.example/file"));
        }
        AtomicInteger n=new AtomicInteger();
        try(IndexedTransport c=client(chain->{
            n.incrementAndGet();assertNull(chain.request().header("Cookie"));
            return reply(chain,302,"Location","https://other.example/different");
        })){ failed(c,track("https://origin.example/file")); assertEquals(1,n.get()); }
    }
    @Test public void weakOrChangedIdentityCannotStitchAlternateRanges()throws Exception {
        IndexedTransport.Track t=track("https://origin.example/file","https://mirror.example/file");
        assertTrue(t.accept(t.urls.get(0),64,null));
        assertFalse(t.accept(t.urls.get(1),64,null));
        assertFalse(t.accept(t.urls.get(0),63,null));
        IndexedTransport.Track tagged=track("https://origin.example/file","https://mirror.example/file");
        assertTrue(tagged.accept(tagged.urls.get(0),64,"\"A\""));
        assertFalse(tagged.accept(tagged.urls.get(1),64,"\"B\""));
        assertTrue(tagged.accept(tagged.urls.get(1),64,"\"A\""));
        assertEquals(tagged.urls.get(1),tagged.order().get(0));
    }
    @Test public void rangeIgnoringHostOnlyServesWholeObjectFromZero()throws Exception {
        try(IndexedTransport c=client(ch->reply(ch,200))) {
            IndexedTransport.Track t=track("https://origin.example/f");
            failed(c,t);
            try(IndexedTransport.Reply r=c.open(t,0,-1)){assertEquals(2,r.total);}
            try(IndexedTransport.Reply ignored=c.open(t,1,-1)){fail("must not label a full body as a tail");}
            catch(IOException expected){}
            assertTrue(c.active.isEmpty());
        }
    }
    @Test public void malformedAndWrongPartialResponsesAreNotConsumed()throws Exception {
        try(IndexedTransport c=client(ch->reply(ch,206,"Content-Range","bytes 1-2/20"))) {
            failed(c,track("https://origin.example/f"));
        }
        try(IndexedTransport c=client(ch->reply(ch,206,"Content-Type","multipart/byteranges","Content-Range","bytes 0-1/20"))) {
            failed(c,track("https://origin.example/f"));
        }
    }
    @Test public void repeatedRangesReuseOnlyValidatedStrongDestination()throws Exception {
        final AtomicInteger aliases=new AtomicInteger(), targeted=new AtomicInteger();
        try(IndexedTransport c=client(ch->{
            assertEquals("bytes=0-1",ch.request().header("Range"));
            if(ch.request().url().host().equals("origin.example")){
                aliases.incrementAndGet();assertNull(ch.request().header("Cookie"));
                return reply(ch,302,"Location","https://mirror.example/v");
            }
            assertEquals("test-only",ch.request().header("Cookie"));targeted.incrementAndGet();
            return reply(ch,206,"Content-Range","bytes 0-1/20","ETag","\"A\"");
        })){
            IndexedTransport.Track t=track("https://origin.example/f");
            for(int i=0;i<3;i++)try(IndexedTransport.Reply r=c.open(t,0,1)){
                assertArrayEquals(new byte[]{1,2},r.response.body().bytes());
            }
            assertEquals(1,aliases.get());assertEquals(3,targeted.get());assertTrue(c.active.isEmpty());
        }
    }
    @Test public void expiredSignedUrlAndWeakValidatorsAreNotCached()throws Exception {
        assertEquals(0,IndexedTransport.expiry(HttpUrl.parse("https://mirror.example/v?deadline=1600000000"),1700000000000L));
        assertNull(IndexedTransport.strong("W/\"A\""));assertNull(IndexedTransport.strong("\"bad tag\""));
        final AtomicInteger aliases=new AtomicInteger();
        try(IndexedTransport c=client(ch->{
            if(ch.request().url().host().equals("origin.example")){
                aliases.incrementAndGet();return reply(ch,302,"Location","https://mirror.example/v");
            }
            return reply(ch,206,"Content-Range","bytes 0-1/20","ETag","W/\"A\"");
        })){
            IndexedTransport.Track t=track("https://origin.example/f");
            for(int i=0;i<2;i++)try(IndexedTransport.Reply r=c.open(t,0,1)){assertEquals(20,r.total);}
            assertEquals(2,aliases.get());
        }
    }
}
