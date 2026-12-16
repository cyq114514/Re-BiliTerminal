package com.RobinNotBad.BiliClient.service;
import okhttp3.*;
import org.junit.Test;
import java.net.*;
import java.io.*;
import java.nio.charset.StandardCharsets;
import java.util.concurrent.*;
import java.util.concurrent.atomic.*;

public final class DashRangeHandoffTest {
 static void test(int type) throws Exception {
   CountDownLatch entered=new CountDownLatch(1), release=new CountDownLatch(1);
   AtomicInteger requests=new AtomicInteger();
   ExecutorService pool=Executors.newCachedThreadPool();
   ServerSocket server = new ServerSocket(0, 1, InetAddress.getByName("127.0.0.1"));
   pool.submit(() -> {
       try (Socket socket = server.accept()) {
           socket.setSoTimeout(2500);
           BufferedReader reader = new BufferedReader(new InputStreamReader(
                   socket.getInputStream(), StandardCharsets.US_ASCII));
           for (String line; (line = reader.readLine()) != null && !line.isEmpty(); ) {}
           requests.incrementAndGet();
           entered.countDown();
           if (!release.await(3, TimeUnit.SECONDS)) return;
           String status = type == 2 ? "200 OK" : "206 Partial Content";
           String range = type == 1 ? "bytes 3-6/8" : "bytes 4-7/8";
           OutputStream out = socket.getOutputStream();
           out.write(("HTTP/1.1 " + status + "\r\nContent-Range: " + range
                   + "\r\nContent-Length: 4\r\nConnection: close\r\n\r\n")
                   .getBytes(StandardCharsets.US_ASCII));
           out.write(new byte[]{4, 5, 6, 7});
           out.flush();
       } catch (IOException ignored) {
           // The cancellation cases deliberately close the peer before sending a response.
       } catch (InterruptedException stop) {
           Thread.currentThread().interrupt();
       }
   });
   try {
      OkHttpClient client=new OkHttpClient.Builder().build();
      Call call=client.newCall(new okhttp3.Request.Builder().url("http://127.0.0.1:"+server.getLocalPort()+"/").header("Range","bytes=4-").build());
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
   } finally {release.countDown(); server.close(); pool.shutdownNow();}
 }
 @Test public void exactRangeAdoptsInFlightRequestOnlyOnce() throws Exception { test(0); }
 @Test public void refusesInvalid206Response() throws Exception { test(1); }
 @Test public void refusesFull200Response() throws Exception { test(2); }
 @Test public void wrongRangeDoesNotConsumeWarmResponse() throws Exception { test(3); }
 @Test public void wrongLengthDoesNotConsumeWarmResponse() throws Exception { test(4); }
 @Test public void closesPendingUpstreamOnRelease() throws Exception { test(5); }
 @Test public void discardsPendingUpstreamAtAdoptionDeadline() throws Exception { test(6); }
 @Test public void proxyTeardownCancelsBodyAfterHandoffButDisarmDoesNot() throws Exception {
  var executor = Executors.newCachedThreadPool();
  var sourceStarted = new CountDownLatch(1);
  var release = new CountDownLatch(1);
  try(var server = new ServerSocket(0, 4, InetAddress.getByName("127.0.0.1"))) {
   Future<?> producer = executor.submit(() -> {
    try (var sock = server.accept()) {
     var reader = new BufferedReader(new InputStreamReader(sock.getInputStream(), StandardCharsets.US_ASCII));
     for (String line; (line=reader.readLine()) != null && !line.isEmpty(); ) {}
     sock.getOutputStream().write(("HTTP/1.1 206 Partial Content\r\n" +
       "Content-Range: bytes 200-999/1000\r\nContent-Length: 800\r\nConnection: close\r\n\r\nX").getBytes(StandardCharsets.US_ASCII));
     release.await(5, TimeUnit.SECONDS);
    } catch(Exception e) { throw new RuntimeException(e); }
   });
   var client = new OkHttpClient.Builder().readTimeout(8, TimeUnit.SECONDS).build();
   var call = client.newCall(new okhttp3.Request.Builder().url("http://127.0.0.1:"+server.getLocalPort()+"/audio")
     .header("Range","bytes=200-").build());
   try (var warm = new DashRangeHandoff("bytes=200-",200,1000,call)) {
    warm.start(executor);
    try (var response = warm.take("bytes=200-",1000,2000)) {
     if (response==null || response.body().source().readByte() != 'X') throw new AssertionError("handoff");
     Future<Boolean> consumer = executor.submit(() -> {
      try {
       sourceStarted.countDown();
       response.body().source().readByte();
       return false;
      } catch (IOException expected) {return true;}
     });
     if (!sourceStarted.await(2, TimeUnit.SECONDS)) throw new AssertionError("no consumer");
     if (client.dispatcher().runningCallsCount() != 0) throw new AssertionError("dispatcher retained call");
     warm.close();
     client.dispatcher().cancelAll();
     try {
      consumer.get(250, TimeUnit.MILLISECONDS);
      throw new AssertionError("dispatcher or transferred warm.close unexpectedly unblocked read");
     } catch(TimeoutException expected) {
      // Expected: the original Call is still reading.
     }
     warm.abort();
     if (!consumer.get(2, TimeUnit.SECONDS)) throw new AssertionError("read succeeded unexpectedly");
     
    }
   }
   release.countDown();
   producer.get(2, TimeUnit.SECONDS);
  } finally {release.countDown(); executor.shutdownNow();}
 }

 @Test public void cappedRangeCanBeUsedNormallyButCannotWinFullTailRace() {
   if(!DashResumeRange.accepts(206, "bytes 200-219/1000","identity",20,200,1000))
      throw new AssertionError("legacy must tolerate legitimate capped responses");
   if(DashResumeRange.coversFullTail("bytes 200-219/1000",200,1000)
       ||!DashResumeRange.coversFullTail("bytes 200-999/1000",200,1000))
      throw new AssertionError("unexpected range win condition");
 }
}
