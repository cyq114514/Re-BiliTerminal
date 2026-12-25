package com.RobinNotBad.BiliClient.util;

import static org.junit.Assert.*;

import android.app.Application;
import android.content.Context;
import android.content.SharedPreferences;
import androidx.test.core.app.ApplicationProvider;

import com.RobinNotBad.BiliClient.api.ReplyApi;
import com.RobinNotBad.BiliClient.model.Reply;

import org.junit.After;
import org.junit.Before;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.annotation.Config;

import java.io.IOException;
import java.lang.reflect.Field;
import java.lang.reflect.InvocationTargetException;
import java.lang.reflect.Method;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;

import okhttp3.MediaType;
import okhttp3.HttpUrl;
import okhttp3.OkHttpClient;
import okhttp3.Protocol;
import okhttp3.Request;
import okhttp3.Response;
import okhttp3.ResponseBody;

/** Full production cookie interceptor and account switches, no real network or credentials. */
@RunWith(RobolectricTestRunner.class)
@Config(sdk = 33, application = Application.class, manifest = Config.NONE)
public class CommentReadGenerationTest {
    private SharedPreferences prior, prefs;
    private AtomicReference<OkHttpClient> clients;
    private OkHttpClient previousClient;
    private ArrayList<String> previousHeaders;

    @Before @SuppressWarnings("unchecked") public void setup() throws Exception {
        prior=SharedPreferencesUtil.sharedPreferences;
        prefs=ApplicationProvider.getApplicationContext().getSharedPreferences("comment-generation-fixture",Context.MODE_PRIVATE);
        prefs.edit().clear().commit();SharedPreferencesUtil.sharedPreferences=prefs;
        Field f=NetWorkUtil.class.getDeclaredField("INSTANCE"); f.setAccessible(true);
        clients=(AtomicReference<OkHttpClient>) f.get(null);previousClient=clients.get();
        previousHeaders=NetWorkUtil.webHeaders;
        login(101,"first-session");
    }
    @After public void restore() {
        clients.set(previousClient); prefs.edit().clear().commit();
        SharedPreferencesUtil.sharedPreferences=prior;
        NetWorkUtil.webHeaders=previousHeaders;
    }
    private static String pair(String name,String value){ return name+"="+value; }
    private static void login(long mid,String label) {
        AccountManager.importWebSession(new WebSession(0,mid,
                pair("DedeUserID",Long.toString(mid))+"; "+pair("SESSDATA",label+"-synthetic"),label+"-token"));
    }
    private static ReplyApi.ReplyResult read(long gen,String cursor, List<Reply> result,boolean first) throws Exception {
        Method m=ReplyApi.class.getMethod("getRepliesForGeneration", long.class,long.class,String.class,
                int.class,int.class,List.class,boolean.class,boolean.class,long.class);
        return (ReplyApi.ReplyResult)m.invoke(null,42L,0L,cursor,1,3,result,true,first,gen);
    }
    @Test public void delayedLegacyResponseAfterABACannotPublishRowsOrCookieOrRestartOldPage() throws Exception {
        long old=NetWorkUtil.getAccountGeneration();
        CountDownLatch entered=new CountDownLatch(1), release=new CountDownLatch(1);
        AtomicInteger calls=new AtomicInteger();
        clients.set(null);
        clients.set(NetWorkUtil.getOkHttpInstance().newBuilder().addInterceptor(chain->{
            Request r=chain.request();
            int n=calls.incrementAndGet();
            assertEquals("/x/v2/reply",r.url().encodedPath());
            if(n==1) {
                assertTrue(r.header("Cookie").contains("first-session-synthetic"));
                assertEquals(Long.valueOf(old),r.tag(Long.class));
                assertEquals("2",r.url().queryParameter("pn"));
                entered.countDown();
                try { if(!release.await(5,TimeUnit.SECONDS)) throw new IOException("fixture wait"); }
                catch(InterruptedException e) { throw new IOException(e); }
            } else {
                assertTrue(r.header("Cookie").contains("new-session-synthetic"));
                assertEquals(Long.valueOf(NetWorkUtil.getAccountGeneration()),r.tag(Long.class));
                assertEquals("1",r.url().queryParameter("pn"));
            }
            return new Response.Builder().request(r).protocol(Protocol.HTTP_1_1).code(200).message("offline")
                    .header("Set-Cookie",(n==1?"stale_fixture_marker":"fresh_fixture_marker")+"=seen; Domain=.bilibili.com")
                    .body(ResponseBody.create(MediaType.parse("application/json"),
                            "{\"code\":0,\"data\":{\"page\":{\"num\":"+(n==1?2:1)+",\"size\":20,\"count\":50,\"acount\":50},\"replies\":[{\"rpid\":11,\"content\":{\"message\":\"fixture\"}}]}}")).build();
        }).build());
        AtomicReference<Throwable> error=new AtomicReference<>();
        AtomicReference<ReplyApi.ReplyResult> result=new AtomicReference<>();
        List<Reply> rows=new ArrayList<>();
        Thread background=new Thread(()->{try{result.set(read(old,"p:2",rows,false));}catch(Throwable e){error.set(e);}});
        background.start();
        try {
            if(!entered.await(5,TimeUnit.SECONDS)) throw new AssertionError("real old request did not enter fixture",error.get());
            login(202,"other-session");login(101,"new-session");
        } finally { release.countDown();background.join(6000); }
        assertFalse(background.isAlive());
        assertNull(error.get());assertNotNull(result.get());assertFalse(result.get().isSuccess());
        assertTrue(rows.isEmpty());
        assertFalse(AccountManager.currentWebSession().cookies.contains("stale_fixture_marker"));
        assertTrue(AccountManager.currentWebSession().cookies.contains("new-session-synthetic"));
        assertFalse(read(old,"p:2",new ArrayList<>(),false).isSuccess());
        assertEquals(1,calls.get());
        assertTrue(read(NetWorkUtil.getAccountGeneration(),"",new ArrayList<>(),true).isSuccess());
        assertEquals(2,calls.get());
        assertTrue(AccountManager.currentWebSession().cookies.contains("fresh_fixture_marker"));
    }
    @Test public void coldSignedCommentNavCannotPublishStaleCookieOrKeyAfterABA() throws Exception {
        long old=NetWorkUtil.getAccountGeneration();
        prefs.edit().remove("wbi_mixin_key").remove("last_wbi_time").commit();
        CountDownLatch entered=new CountDownLatch(1),release=new CountDownLatch(1);
        AtomicInteger calls=new AtomicInteger();
        clients.set(null);
        clients.set(NetWorkUtil.getOkHttpInstance().newBuilder().addInterceptor(chain->{
            Request r=chain.request();assertEquals("/x/web-interface/nav",r.url().encodedPath());
            assertEquals(1,calls.incrementAndGet());assertEquals(Long.valueOf(old),r.tag(Long.class));
            assertTrue(r.header("Cookie").contains("first-session-synthetic"));
            entered.countDown();
            try {if(!release.await(5,TimeUnit.SECONDS))throw new IOException("fixture wait");}
            catch(InterruptedException e){throw new IOException(e);}
            String image="https://fixture.invalid/00000000000000000000000000000000.png";
            return new Response.Builder().request(r).protocol(Protocol.HTTP_1_1).code(200).message("offline")
                    .header("Set-Cookie","stale_nav_marker=seen; Domain=.bilibili.com")
                    .body(ResponseBody.create(MediaType.parse("application/json"),
                            "{\"code\":0,\"data\":{\"wbi_img\":{\"img_url\":\""+image+"\",\"sub_url\":\""+image+"\"}}}")).build();
        }).build());
        AtomicReference<Throwable> error=new AtomicReference<>();
        AtomicReference<ReplyApi.ReplyResult> result=new AtomicReference<>();
        List<Reply> rows=new ArrayList<>();
        Thread task=new Thread(()->{try{
            // Existing public WBI entry on both A and B: the negative control must
            // really fetch the delayed old signing key, not fail for a missing new method.
            result.set(ReplyApi.getRepliesLazyWithRetry(42L,0L,"",1,3,rows));
        }catch(Throwable e){error.set(e);}});
        task.start();
        try {
            if(!entered.await(5,TimeUnit.SECONDS))throw new AssertionError("cold nav did not enter actual fixture",error.get());
            login(202,"other-session");login(101,"new-session");
        } finally {release.countDown();task.join(6000);}
        assertFalse(task.isAlive());assertNull(error.get());
        assertNotNull(result.get());assertFalse(result.get().isSuccess());assertTrue(rows.isEmpty());
        assertEquals(1,calls.get());assertFalse(prefs.contains("wbi_mixin_key"));
        assertFalse(AccountManager.currentWebSession().cookies.contains("stale_nav_marker"));
        assertTrue(AccountManager.currentWebSession().cookies.contains("new-session-synthetic"));
    }

    @Test public void rejectedMetadataCannotSupplyKnownZeroOrWbiKey() throws Exception {
        AtomicInteger hits=new AtomicInteger();
        clients.set(null);
        clients.set(NetWorkUtil.getOkHttpInstance().newBuilder().addInterceptor(chain->{
            Request req=chain.request();
            int hit=hits.incrementAndGet();
            String path=req.url().encodedPath();
            String image="https://fixture.invalid/00000000000000000000000000000000.png";
            String body;
            if(hit==1) {
                assertEquals("/x/v2/reply/count",path);
                body="{\"code\":0,\"data\":{\"count\":0}}";
            }else {
                assertEquals(2,hit);assertEquals("/x/web-interface/nav",path);
                body="{\"code\":0,\"data\":{\"wbi_img\":{\"img_url\":\""+image+"\",\"sub_url\":\""+image+"\"}}}";
            }
            return new Response.Builder().request(req).protocol(Protocol.HTTP_1_1).code(403).message("offline")
                    .body(ResponseBody.create(MediaType.parse("application/json"),body)).build();
        }).build());
        try { assertEquals(-1,ReplyApi.getReplyCount(42L,1)); } catch(IOException expected) { }
        prefs.edit().remove("wbi_mixin_key").remove("last_wbi_time").commit();
        List<Reply> rows=new ArrayList<>();
        assertFalse(ReplyApi.getRepliesLazyWithRetry(42L,0L,"",1,3,rows).isSuccess());
        assertTrue(rows.isEmpty());assertEquals(2,hits.get());
        assertFalse(prefs.contains("wbi_mixin_key"));
    }

    @Test public void staleBuildAndForeignOriginCannotCaptureNewCookie() throws Exception {
        Method build=NetWorkUtil.class.getDeclaredMethod("buildCommentReadRequest",String.class,long.class,boolean.class);
        build.setAccessible(true);long old=NetWorkUtil.getAccountGeneration();
        HttpUrl fixtureUrl=new HttpUrl.Builder().scheme("https").host(NetWorkUtil.ACCOUNT_READ_API_HOST)
                .addPathSegments("x/v2/reply").addQueryParameter("pn","2").build();
        Request r=(Request)build.invoke(null,fixtureUrl.toString(),old,true);
        assertEquals(Long.valueOf(old),r.tag(Long.class));
        assertTrue(r.header("Cookie").contains("first-session-synthetic"));
        login(202,"new-account");
        try {build.invoke(null,r.url().toString(),old,true);fail("stale build accepted");}
        catch(InvocationTargetException expected){assertTrue(expected.getCause() instanceof IOException);}
        long now=NetWorkUtil.getAccountGeneration();
        for(HttpUrl url:new HttpUrl[]{fixtureUrl.newBuilder().scheme("http").port(80).build(),
                fixtureUrl.newBuilder().port(444).build(),fixtureUrl.newBuilder().host("example.invalid").build(),
                fixtureUrl.newBuilder().addPathSegment("main").build()}) {
            try{build.invoke(null,url.toString(),now,true);fail("foreign legacy request");}
            catch(InvocationTargetException expected){assertTrue(expected.getCause() instanceof IOException);}
        }
    }
}
