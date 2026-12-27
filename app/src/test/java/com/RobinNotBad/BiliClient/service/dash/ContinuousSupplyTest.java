package com.RobinNotBad.BiliClient.service.dash;

import com.sun.net.httpserver.HttpExchange;
import com.sun.net.httpserver.HttpServer;
import java.io.*;
import java.net.*;
import java.nio.ByteBuffer;
import java.util.*;
import java.util.concurrent.*;
import java.util.concurrent.atomic.AtomicInteger;
import okhttp3.HttpUrl;
import okhttp3.OkHttpClient;
import org.junit.Test;
import static org.junit.Assert.*;

/** Synthetic SIDX data over real local sockets. No Android decoder or external network. */
public class ContinuousSupplyTest {
    private static final int N=32, SIZE=16384, START=48+12*N, MS=85;
    private static final IndexedTransport.Policy POLICY=new IndexedTransport.Policy(){
        public boolean trusted(String host){return false;}
        public Map<String,String> headers(HttpUrl url){return Collections.emptyMap();}
    };
    private static byte[] data(int seed){
        ByteBuffer b=ByteBuffer.allocate(START+N*SIZE);
        b.putInt(8).putInt(0x66747970).putInt(8).putInt(0x6d6f6f76);
        b.putInt(START-16).putInt(0x73696478).putInt(0).putInt(1).putInt(1000).putLong(0);
        b.putShort((short)0).putShort((short)N);
        for(int i=0;i<N;i++)b.putInt(SIZE).putInt(MS).putInt(0);
        Random random=new Random(seed);while(b.hasRemaining())b.putInt(random.nextInt());
        return b.array();
    }
    private static IndexedDashCore.Track track(String name){
        return new IndexedDashCore.Track(Collections.singletonList("https://fixture.invalid/"+name),
                1500000,"avc1","0-15","16-"+(START-1));
    }
    private static final class Origin implements AutoCloseable {
        final byte[] video=data(5),audio=data(11);
        final AtomicInteger gets=new AtomicInteger(),bytes=new AtomicInteger();
        final CountDownLatch release=new CountDownLatch(1),sent=new CountDownLatch(1);
        final ExecutorService workers=Executors.newFixedThreadPool(6);
        final HttpServer server;
        final IndexedDashCore core;
        final boolean paced,truncate;
        Origin(boolean paced)throws Exception{this(paced,false);}
        Origin(boolean paced,boolean truncate)throws Exception{
            this.paced=paced;this.truncate=truncate;
            server=HttpServer.create(new InetSocketAddress("127.0.0.1",0),8);
            server.setExecutor(workers);
            server.createContext("/",this::serve);
            server.start();
            OkHttpClient client=new OkHttpClient.Builder().proxy(Proxy.NO_PROXY).addInterceptor(chain->{
                HttpUrl url=chain.request().url();
                if(!url.host().equals("fixture.invalid"))throw new IOException("unexpected origin");
                return chain.proceed(chain.request().newBuilder().url(url.newBuilder().scheme("http")
                        .host("127.0.0.1").port(server.getAddress().getPort()).build()).build());
            }).build();
            IndexedDashCore created=null;
            try{
                core=created=new IndexedDashCore(track("v"),track("a"),N*MS,null,client,POLICY,false,0,19);
                assertTrue(new String(get("manifest.mpd"),"UTF-8").contains("SegmentTimeline"));
            }catch(Exception|Error failure){
                if(created!=null)created.close();
                server.stop(0);workers.shutdownNow();throw failure;
            }
        }
        void serve(HttpExchange x)throws IOException{
            try{
                byte[] buf=x.getRequestURI().getPath().equals("/v")?video:audio;
                String[] range=x.getRequestHeaders().getFirst("Range").substring(6).split("-");
                int first=Integer.parseInt(range[0]),last=Integer.parseInt(range[1]);
                boolean media=first>=START;
                if(media){gets.incrementAndGet();if(paced)Thread.sleep(105);}
                x.getResponseHeaders().add("Content-Range","bytes "+first+"-"+last+"/"+buf.length);
                x.sendResponseHeaders(206,last-first+1);
                for(int pos=first;pos<=last;pos+=SIZE){
                    if(media&&paced&&pos>first)Thread.sleep(55);
                    if(truncate&&buf==video&&first==START&&pos==START+SIZE){
                        // Publish less than one successor, including a deliberately bad prefix.
                        x.getResponseBody().write(new byte[SIZE-1]);x.getResponseBody().flush();
                        sent.countDown();return;
                    }
                    if(!paced&&buf==video&&first==START&&pos==START+2*SIZE){
                        sent.countDown();
                        if(!release.await(5,TimeUnit.SECONDS))throw new IOException("test deadline");
                    }
                    int n=Math.min(SIZE,last-pos+1);
                    x.getResponseBody().write(buf,pos,n);x.getResponseBody().flush();
                    if(media)bytes.addAndGet(n);
                }
            }catch(InterruptedException e){Thread.currentThread().interrupt();}
            finally{x.close();}
        }
        byte[] get(String suffix)throws IOException{return get(suffix,null);}
        byte[] get(String suffix,String range)throws IOException{
            URLConnection c=new URL(core.url().replace("manifest.mpd",suffix)).openConnection(Proxy.NO_PROXY);
            if(range!=null)c.setRequestProperty("Range",range);
            c.setConnectTimeout(2000);c.setReadTimeout(3000);
            try(InputStream in=c.getInputStream(); ByteArrayOutputStream b=new ByteArrayOutputStream()){
                byte[] tmp=new byte[8192];int n;while((n=in.read(tmp))!=-1)b.write(tmp,0,n);
                return b.toByteArray();
            }
        }
        void read(boolean v,int i)throws IOException{
            int start=START+i*SIZE;
            assertArrayEquals(Arrays.copyOfRange(v?video:audio,start,start+SIZE),
                    get((v?"v.mp4":"a.m4a")+"/s"+i+".m4s"));
        }
        public void close(){release.countDown();core.close();server.stop(0);workers.shutdownNow();}
    }
    @Test public void requestedSegmentDoesNotWaitForLaterSegments()throws Exception{
        try(Origin o=new Origin(false)){
            o.read(true,0);o.read(false,0);
            assertTrue(o.sent.await(2,TimeUnit.SECONDS));
            o.read(true,1);
            assertArrayEquals(Arrays.copyOfRange(o.video,START+SIZE+19,START+2*SIZE),
                    o.get("v.mp4/s1.m4s","bytes=19-"));
            assertEquals("one GET per track while later video bytes are held",2,o.gets.get());
        }
    }
    @Test public void earlyEofNeverPublishesAnIncompleteRequest()throws Exception{
        try(Origin o=new Origin(false,true)){
            o.read(true,0);o.read(false,0);
            assertTrue(o.sent.await(2,TimeUnit.SECONDS));
            o.read(true,1);
            assertEquals("whole successor fetched independently",3,o.gets.get());
        }
    }
    @Test public void seekPastHeldTailLeavesOtherTrackUsable()throws Exception{
        try(Origin o=new Origin(false)){
            o.read(true,0);o.read(false,0);
            assertTrue(o.sent.await(2,TimeUnit.SECONDS));
            o.read(true,14);o.read(false,1);
            assertEquals(3,o.gets.get());
            o.release.countDown();
            o.read(true,15);
            assertEquals("old producer cannot replace current window",3,o.gets.get());
        }
    }
    @Test public void closeRetiresBlockedProducerBeforeOriginIsReleased()throws Exception{
        try(Origin o=new Origin(false)){
            o.read(true,0);o.read(false,0);
            assertTrue(o.sent.await(2,TimeUnit.SECONDS));
            o.read(true,1);
            o.core.close();
            o.core.close();
            assertTrue(o.core.server.isClosed());
            assertTrue("held upstream must be cancelled",o.core.workers.awaitTermination(3,TimeUnit.SECONDS));
            assertTrue(o.core.prep.awaitTermination(1,TimeUnit.SECONDS));
            assertEquals("origin gate not released by test",1,o.release.getCount());
        }
    }
    @Test public void sustainedPairedRanges()throws Exception{
        ExecutorService consumer=Executors.newSingleThreadExecutor();
        try(Origin o=new Origin(true)){
            long started=System.nanoTime(),deadline=0,starved=0;
            int stops=0;
            for(int i=0;i<N;i++){
                final int part=i;
                Future<?> audio=consumer.submit(()->{o.read(false,part);return null;});
                o.read(true,i);audio.get(4,TimeUnit.SECONDS);
                long elapsed=TimeUnit.NANOSECONDS.toMillis(System.nanoTime()-started);
                // Simple consumer clock: start after two pairs, debit time only after startup.
                if(i==1)deadline=elapsed+2*MS;
                if(i>1){
                    if(elapsed>deadline){stops++;starved+=elapsed-deadline;deadline=elapsed;}
                    deadline+=MS;
                }
                if(Boolean.getBoolean("supply.trace"))
                    System.out.printf("t=%d pair=%d delivered=%d queue_ms=%d stops=%d deficit_ms=%d%n",
                            elapsed,i,(i+1)*2*SIZE,i==0?0:deadline-elapsed,stops,starved);
            }
            System.out.printf("media_gets=%d bytes=%d stops=%d deficit_ms=%d%n",o.gets.get(),o.bytes.get(),stops,starved);
            assertEquals("no overlapping re-downloads",2*N/4,o.gets.get());
        }finally{consumer.shutdownNow();}
    }
}
