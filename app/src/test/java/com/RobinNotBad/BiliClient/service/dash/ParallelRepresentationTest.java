package com.RobinNotBad.BiliClient.service.dash;

import java.io.*;
import java.net.*;
import java.nio.ByteBuffer;
import java.util.*;
import java.util.concurrent.*;
import java.util.concurrent.atomic.*;
import okhttp3.*;
import okio.*;
import org.junit.Test;
import static org.junit.Assert.*;

/** Read the real loopback /s0 response with a deliberately short origin body. The replacement
 * stays at exactly the same URL and length. A partial reply must not cross its identity boundary. */
public final class ParallelRepresentationTest {
    static final int N=16384, CUT=2048, PARTS=3, FIRST=16+32+12*PARTS;
    static final byte[] src=sample(false),other=sample(true);
    static byte[] sample(boolean changed){
        ByteBuffer b=ByteBuffer.allocate(FIRST+N*PARTS);
        b.putInt(8).putInt(0x66747970).putInt(8).putInt(0x6d6f6f76);
        b.putInt(FIRST-16).putInt(0x73696478).putInt(0).putInt(1).putInt(1000)
            .putInt(0).putInt(0).putShort((short)0).putShort((short)PARTS);
        for(int i=0;i<PARTS;i++)b.putInt(N).putInt(1000).putInt(0x90000000);
        while(b.hasRemaining())b.put((byte)(b.position()%223+(changed?17:0)));return b.array();
    }
    static IndexedDashCore.Track spec(boolean video){
        return new IndexedDashCore.Track(Collections.singletonList("https://fixture.example/"+(video?"v":"a")),
            64000,video?"avc1":"mp4a.40.2","0-15","16-"+(FIRST-1));
    }
    static final IndexedTransport.Policy policy=new IndexedTransport.Policy(){
        public boolean trusted(String h){return h.equals("fixture.example");}
        public Map<String,String> headers(HttpUrl u){return Collections.emptyMap();}
    };
    static byte[] get(String u)throws IOException{
        HttpURLConnection c=(HttpURLConnection)new URL(u).openConnection(java.net.Proxy.NO_PROXY);
        c.setConnectTimeout(1000);c.setReadTimeout(4000);ByteArrayOutputStream out=new ByteArrayOutputStream();
        try(InputStream in=c.getInputStream()){
            byte[] b=new byte[1024];int n;while((n=in.read(b))!=-1)out.write(b,0,n);
        }catch(IOException cut){/* A short, intentionally closed local response is allowed. */}
        finally{c.disconnect();}return out.toByteArray();
    }
    static byte[] run(int state,int pause)throws Exception{
        AtomicInteger requests=new AtomicInteger();CountDownLatch firstBytes=new CountDownLatch(1);
        OkHttpClient client=new OkHttpClient.Builder().addInterceptor(ch->{
            String[] r=ch.request().header("Range").substring(6).split("-");int lo=Integer.parseInt(r[0]),hi=Integer.parseInt(r[1]);
            boolean media=ch.request().url().encodedPath().equals("/v") && lo>=FIRST;
            int attempt=media?requests.incrementAndGet():0;
            boolean interrupted=media && attempt==1,changed=media && attempt>1 && state!=2;
            byte[] object=changed?other:src;int count=hi-lo+1;Buffer b=new Buffer().write(object,lo,interrupted?CUT:count);
            Source source=new ForwardingSource(b){
                boolean sent;
                public long read(Buffer sink,long want)throws IOException{
                    if(interrupted && sent)try{Thread.sleep(pause);}catch(InterruptedException e){Thread.currentThread().interrupt();throw new IOException(e);}
                    long n=super.read(sink,want);if(interrupted && n>0){sent=true;firstBytes.countDown();}return n;
                }
            };
            ResponseBody rb=ResponseBody.create(null,(long)count,Okio.buffer(source));
            Response.Builder res=new Response.Builder().request(ch.request()).protocol(Protocol.HTTP_1_1)
                .code(206).message("fixture").header("Content-Range","bytes "+lo+"-"+hi+"/"+src.length).body(rb);
            if(state!=0)res.header("ETag",changed?"\"B\"":"\"A\"");
            return res.build();
        }).build();
        try(IndexedDashCore core=new IndexedDashCore(spec(true),spec(false),3000,null,client,policy,true,0)){
            String manifest=core.url();assertTrue(new String(get(manifest),"UTF-8").contains("SegmentURL"));
            assertTrue(firstBytes.await(3,TimeUnit.SECONDS));byte[] actual=get(manifest.substring(0,manifest.lastIndexOf('/')+1)+"v.mp4/s0.m4s");
            assertTrue("must actually start a media response",actual.length>0);
            return actual;
        }
    }
    @Test public void interruptionCannotSpliceDifferentSameLengthEntityEvenWhenEtagAbsent()throws Exception{
        for(int pause:new int[]{150,250}){
            byte[] a=run(0,pause);byte[] truncated=Arrays.copyOfRange(src,FIRST,FIRST+a.length);
            assertTrue("must be either a partial A or a full fresh B; never A-prefix plus B-suffix",
                (a.length<=N && Arrays.equals(a,truncated)) || Arrays.equals(a,Arrays.copyOfRange(other,FIRST,FIRST+N)));
        }
    }
    @Test public void changedStrongValidatorRejectsPartialReassembly()throws Exception{
        byte[] a=run(1,150);assertTrue(a.length<N);assertArrayEquals(Arrays.copyOfRange(src,FIRST,FIRST+a.length),a);
    }
    @Test public void stableStrongValidatorResumesAtFirstMissingByte()throws Exception{
        byte[] a=run(2,250);assertArrayEquals(Arrays.copyOfRange(src,FIRST,FIRST+N),a);
    }
}
