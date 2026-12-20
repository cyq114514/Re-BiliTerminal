package com.RobinNotBad.BiliClient.util;
import okhttp3.*;
import okio.Buffer;
import okio.BufferedSource;
import java.io.IOException;
import java.util.concurrent.atomic.AtomicInteger;
import org.junit.*;
import static org.junit.Assert.*;
/** Harmless local fixtures. Only metadata may enter the exportable HTTP ring. */
public final class TracePrivacyBoundaryTest {
 private boolean before;
 @Before public void start() {before=NetWorkUtil.HTTP_TRACE; NetWorkUtil.HTTP_TRACE=true; Logu.clearRing();}
 @After public void end() {Logu.clearRing();NetWorkUtil.HTTP_TRACE=before;}
 @Test public void noBodyProbeAndNoFreeFormLogInSnapshot() throws Exception {
  AtomicInteger sourceAccess = new AtomicInteger();
  ResponseBody body = new ResponseBody(){
   final Buffer buffer = new Buffer().writeUtf8("reply-fixture");
   public MediaType contentType(){return MediaType.parse("application/json");}
   public long contentLength(){return -1;}
   public BufferedSource source(){sourceAccess.incrementAndGet();return buffer;}
  };
  OkHttpClient client = new OkHttpClient.Builder().addInterceptor(new HttpTraceInterceptor())
   .addInterceptor(c->new Response.Builder().request(c.request()).code(200).message("OK")
    .header("Content-Type","application/json").protocol(Protocol.HTTP_1_1).body(body).build()).build();
  Logu.w("fixture","unrelated-business-fixture");
  Request request=new Request.Builder().url("https://api.example.invalid/private-fixture?keyword=search-fixture")
    .header("X-Test","header-fixture").post(RequestBody.create(MediaType.parse("text/plain"),"request-fixture")).build();
  try (Response res=client.newCall(request).execute()) {
   assertEquals("Tracing cannot even request the response source",0,sourceAccess.get());
   assertEquals("reply-fixture",res.body().string());
  }
  String snapshot=Logu.ringSnapshot();
  assertTrue(snapshot,snapshot.contains("status=200") && snapshot.contains("https://api.example.invalid"));
  for(String marker:new String[]{"private-fixture","search-fixture","request-fixture","reply-fixture","header-fixture","unrelated-business-fixture"})
   assertFalse("Must never export "+marker,snapshot.contains(marker));
 }
 @Test public void errorsKeepClassButDiscardDetails() throws Exception {
  OkHttpClient c=new OkHttpClient.Builder().addInterceptor(new HttpTraceInterceptor()).addInterceptor(chain->{throw new IOException("diagnostic-fixture");}).build();
  try {c.newCall(new Request.Builder().url("https://api.example.invalid/").build()).execute(); fail();}
  catch(IOException expected) {assertEquals("diagnostic-fixture",expected.getMessage());}
  String s=Logu.ringSnapshot();
  assertTrue(s,s.contains("err=IOException"));assertFalse(s,s.contains("diagnostic-fixture"));
 }
}
