package com.RobinNotBad.BiliClient.service;
import okhttp3.*;
import org.junit.Test;
import com.sun.net.httpserver.*;
import java.net.*;
import java.util.concurrent.*;
import java.util.concurrent.atomic.*;

public final class DashRangeHandoffTest {
 static void test(int type) throws Exception {
   CountDownLatch entered=new CountDownLatch(1), release=new CountDownLatch(1);
   AtomicInteger requests=new AtomicInteger();
   ExecutorService pool=Executors.newCachedThreadPool();
   HttpServer server=HttpServer.create(new InetSocketAddress("127.0.0.1",0),0);
   server.setExecutor(pool);
   server.createContext("/", ex -> {
       requests.incrementAndGet();
       entered.countDown();
       try {release.await(3,TimeUnit.SECONDS);
           byte[] out={4,5,6,7};
           ex.getResponseHeaders().set("Content-Range",type==1?"bytes 3-6/8":"bytes 4-7/8");
           ex.sendResponseHeaders(type==2?200:206, out.length);
           ex.getResponseBody().write(out);
       } catch(Exception e) {} finally {ex.close();}
   });
   server.start();
   try {
      OkHttpClient client=new OkHttpClient.Builder().build();
      Call call=client.newCall(new okhttp3.Request.Builder().url("http://127.0.0.1:"+server.getAddress().getPort()+"/").header("Range","bytes=4-").build());
      try(DashRangeHandoff h = new DashRangeHandoff("bytes=4-",4,8,call)){
         h.start(pool);
         if(!entered.await(2,TimeUnit.SECONDS)) throw new AssertionError("no pending read");
         if(type==3 || type==4) {
            try(Response r=h.take(type==3?"bytes=5-":"bytes=4-",type==4?9:8,0)){
               if(r!=null || call.isCanceled())throw new AssertionError("misclaim");
            }
         } else if(type==5){ h.close(); if(!call.isCanceled()) throw new AssertionError("unclosed"); }
         else if(type==6){if(h.take("bytes=4-",8,25)!=null || !call.isCanceled())throw new AssertionError("timeout"); }
         else {
            pool.submit(() -> {try{Thread.sleep(50);}catch(InterruptedException e){} release.countDown();});
            try(Response r=h.take("bytes=4-",8,750)){
               if(type!=0){if(r!=null)throw new AssertionError("invalid accepted");}
               else if(r==null||!java.util.Arrays.equals(r.body().bytes(),new byte[]{4,5,6,7})||
                         requests.get()!=1||h.take("bytes=4-",8,0)!=null)throw new AssertionError("not reused exactly once");
            }
         }
      }
   } finally {release.countDown(); server.stop(0); pool.shutdownNow();}
 }
 @Test public void exactRangeAdoptsInFlightRequestOnlyOnce() throws Exception { test(0); }
 @Test public void refusesInvalid206Response() throws Exception { test(1); }
 @Test public void refusesFull200Response() throws Exception { test(2); }
 @Test public void wrongRangeDoesNotConsumeWarmResponse() throws Exception { test(3); }
 @Test public void wrongLengthDoesNotConsumeWarmResponse() throws Exception { test(4); }
 @Test public void closesPendingUpstreamOnRelease() throws Exception { test(5); }
 @Test public void discardsPendingUpstreamAtAdoptionDeadline() throws Exception { test(6); }
}
