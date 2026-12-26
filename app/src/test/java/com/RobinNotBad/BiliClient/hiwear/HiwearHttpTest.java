package com.RobinNotBad.BiliClient.hiwear;

import java.io.*;
import java.net.*;
import java.nio.charset.StandardCharsets;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;
import okhttp3.*;
import org.junit.Test;
import static org.junit.Assert.*;

/** Real lower-chain retry behavior using loopback ONLY, no third-party endpoints/accounts. */
public class HiwearHttpTest {
    @Test public void pinnedClientOldRetries503ButBothProtectedVerbsSendExactlyOneExchange() throws Exception {
        for(String method:new String[]{"GET","POST"}) {
            assertEquals(2,probe(method,false));
            assertEquals(1,probe(method,true));
        }
    }
    private static int probe(String method,boolean guarded)throws Exception {
        AtomicInteger calls=new AtomicInteger();
        AtomicReference<Throwable> bad=new AtomicReference<>();
        try(ServerSocket server=new ServerSocket(0,3,InetAddress.getByName("127.0.0.1"))){
            server.setSoTimeout(1000);
            Thread wire=new Thread(()->{
                try {
                    while(calls.get()<3){
                        try(Socket socket=server.accept()) {
                            socket.setSoTimeout(2000);
                            InputStream in=socket.getInputStream();
                            String first=line(in);
                            if(first==null || !first.startsWith(method+" "))throw new IOException("expected fixture request");
                            String header;int contentLength=0;
                            while((header=line(in))!=null && !header.isEmpty()) {
                                if(header.toLowerCase(java.util.Locale.US).startsWith("content-length:"))
                                    contentLength=Integer.parseInt(header.substring(header.indexOf(':')+1).trim());
                            }
                            for(int i=0;i<contentLength;i++)if(in.read()==-1)throw new EOFException();
                            int n=calls.incrementAndGet();
                            String reply=n==1?"HTTP/1.1 503 Service Unavailable\r\nRetry-After: 0\r\n":"HTTP/1.1 200 OK\r\n";
                            socket.getOutputStream().write((reply+"Content-Length: 2\r\nConnection: close\r\n\r\n{}").getBytes(StandardCharsets.US_ASCII));
                            socket.getOutputStream().flush();if(n>=2)return;
                        }
                    }
                }catch(SocketTimeoutException noMore){}catch(Throwable e){bad.set(e);}
            },"hiwear-loopback-fixture");
            wire.start();
            OkHttpClient.Builder b=new OkHttpClient.Builder().proxy(Proxy.NO_PROXY).followRedirects(false)
                    .followSslRedirects(false).retryOnConnectionFailure(false);
            OkHttpClient client=(guarded?HiwearHttp.oneAttempt(b,4):b).build();
            Request.Builder request=new Request.Builder().url("http://127.0.0.1:"+server.getLocalPort()+"/offline-fixture");
            if("POST".equals(method))request.post(RequestBody.create(MediaType.parse("application/json"),"{}"));
            try(Response r=client.newCall(request.build()).execute()){
                assertFalse("guard must not accept/retry 503",guarded);assertEquals(200,r.code());
            }catch(IOException e){assertTrue("unexpected old-client failure",guarded);}
            finally{client.connectionPool().evictAll();client.dispatcher().executorService().shutdown();}
            wire.join(4000);assertFalse(wire.isAlive());assertNull(bad.get());return calls.get();
        }
    }
    private static String line(InputStream in)throws IOException {
        ByteArrayOutputStream buf=new ByteArrayOutputStream();int b;
        while((b=in.read())!=-1) {
            if(b==10)return new String(buf.toByteArray(),StandardCharsets.US_ASCII);
            if(b!=13)buf.write(b);
            if(buf.size()>8192)throw new IOException("fixture header exceeded");
        }
        return null;
    }
}
