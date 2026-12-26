package com.RobinNotBad.BiliClient.hiwear;

import android.content.Context;
import android.os.Handler;
import android.os.Looper;
import com.RobinNotBad.BiliClient.api.HiwearAnnouncementApi;
import java.io.File;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.Collections;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.atomic.AtomicInteger;
import okhttp3.*;
import okio.Buffer;
import org.json.JSONObject;
import static org.junit.Assert.*;

/** Disposable account, in-process application interceptor, no real server or retained credentials. */
public final class HiwearStageThreeFixture implements AutoCloseable {
    public static final String LINK="https://github.com/fixture/app/releases/download/v1/test.txt";
    public final AtomicInteger writes=new AtomicInteger();
    public final File directory;
    public volatile boolean reject;
    private boolean liked;
    private final ExecutorService io=Executors.newSingleThreadExecutor();
    private final HiwearSessions sessions=new HiwearSessions(new HiwearSessions.Store() {
        public String read(){return "";}
        public void write(String value){assertTrue(value.isEmpty());}
    });

    public HiwearStageThreeFixture(Context app) {
        assertNull(HiwearAccountActivity.testFactory);
        directory=new File(app.getCacheDir(),"announcement-test-"+System.nanoTime());
        HiwearSessions.Handle user=sessions.begin("fixture",false,false);
        user.saveFromResponse(HiwearSessions.ORIGIN,Collections.singletonList(Cookie.parse(
                HiwearSessions.ORIGIN,"xf_session=synthetic; Path=/; Secure; HttpOnly")));
        assertTrue(user.stageConfirmation("fixture"));
        assertTrue(user.acceptConfirmation());
        OkHttpClient fake=new OkHttpClient.Builder().addInterceptor(chain->respond(chain.request())).build();
        Handler main=new Handler(Looper.getMainLooper());
        HiwearAccountActivity.installTestFactory(ctx->new HiwearForeground(sessions,
                new HiwearAccountClient(fake),new HiwearAttachmentTransfer(fake),directory,io,main::post));
    }

    private Response respond(Request request)throws IOException {
        assertNull(request.header("Authorization"));
        String payload,type;
        if(LINK.equals(request.url().toString())) {
            assertNull(request.header("Cookie"));
            type="text/plain";
            payload="fixture data";
        } else {
            assertEquals(HiwearAnnouncementApi.ENDPOINT,request.url().toString());
            type="application/json";
            Buffer bytes=new Buffer();
            request.body().writeTo(bytes);
            try {
                String method=new JSONObject(bytes.readUtf8()).getString("method");
                if("getThread".equals(method)) {
                    payload="{\"result\":true,\"posts\":[{\"id\":4,\"position\":1,\"authorName\":\"Qcumber100\","
                            +"\"content\":\"【公告】窗口验收\\n公告编号：CHECK3\",\"canLike\":true,"
                            +"\"isLiked\":"+liked+",\"likeCount\":"+(liked?1:0)+"}]}";
                } else {
                    assertEquals(liked?"unlikePost":"likePost",method);
                    writes.incrementAndGet();
                    if(!reject)liked=!liked;
                    payload="{\"result\":"+!reject+",\"isLiked\":"+liked+",\"likeCount\":"+(liked?1:0)+"}";
                }
            } catch(org.json.JSONException invalid) {throw new IOException(invalid);}
        }
        return new Response.Builder().request(request).code(200).message("fixture").protocol(Protocol.HTTP_1_1)
                .header("Content-Type",type).body(ResponseBody.create(MediaType.parse(type),
                        payload.getBytes(StandardCharsets.UTF_8))).build();
    }

    public void logout(){sessions.logout();}
    @Override public void close(){
        HiwearAccountActivity.installTestFactory(null);
        io.shutdownNow();
        new File(directory,"test.txt").delete();
        directory.delete();
    }
}
