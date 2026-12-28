package com.RobinNotBad.BiliClient.hiwear;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.concurrent.atomic.AtomicInteger;
import okhttp3.*;
import okio.Buffer;
import org.json.JSONObject;
import org.junit.Test;
import static org.junit.Assert.*;

@org.junit.runner.RunWith(org.robolectric.RobolectricTestRunner.class)
@org.robolectric.annotation.Config(sdk = 33)
public class HiwearAccountClientTest {
    /** Application interceptor supplies the fixture; the CookieJar callback is exercised separately. */
    @Test public void twoStepLoginKeepsFlagsAndRequiresCurrentHandleAndServerIdentity() throws Exception {
        HiwearSessionsTest.Mem m=new HiwearSessionsTest.Mem();HiwearSessions s=new HiwearSessions(m);
        HiwearSessions.Handle h=s.begin("mock", false, true);AtomicInteger count=new AtomicInteger();
        OkHttpClient fake=new OkHttpClient.Builder().addInterceptor(chain->{
            Request r=chain.request();Buffer body=new Buffer();r.body().writeTo(body);
            try {JSONObject j=new JSONObject(body.readUtf8());assertEquals("login",j.getString("method"));
                assertEquals(false,j.getJSONObject("params").getBoolean("remember"));
                if(count.get()>0)assertTrue(j.getJSONObject("params").getBoolean("trustDevice"));
            }catch(org.json.JSONException bad){throw new AssertionError(bad);}
            String response=count.getAndIncrement()==0?"{\"tfaRequired\":true,\"providers\":[{\"id\":\"key\",\"type\":\"passkey\"},{\"id\":\"email\",\"type\":\"code\"}]}":
                "{\"result\":true,\"user\":{\"username\":\"mock\"}}";
            h.saveFromResponse(HiwearSessions.ORIGIN,HiwearSessionsTest.jar(true));
            return HiwearTransferTest.res(r,200,"application/json",response.getBytes(StandardCharsets.UTF_8),null);
        }).build();
        HiwearAccountClient client=new HiwearAccountClient(fake);
        HiwearAccountClient.Result first=client.login(h,"placeholder",null,null);
        assertTrue(first.challenge);assertEquals(java.util.Arrays.asList("email"),first.providers);assertFalse(h.signedIn());assertTrue(m.raw.isEmpty());
        try{client.login(h,"placeholder","key","000000");fail();}catch(IOException expected){}
        try{client.login(h,"placeholder","unadvertised","000000");fail();}catch(IOException expected){}
        assertEquals(1,count.get());
        assertTrue(client.login(h,"placeholder","email","000000").success);
        assertFalse(h.signedIn());assertTrue(m.raw.isEmpty());
        assertTrue(h.acceptConfirmation());assertTrue(h.signedIn());assertFalse(m.raw.contains("fixtureAccount"));
    }
    @Test public void malformedOversizedRedirectAndStaleResponsesFailClosed() throws Exception {
        for(int i=0;i<5;i++) {
            final int n=i;HiwearSessions s=new HiwearSessions(new HiwearSessionsTest.Mem()); HiwearSessions.Handle h=s.begin("test",true,false);
            OkHttpClient fake=new OkHttpClient.Builder().addInterceptor(c->{if(n==0)s.logout();
                h.saveFromResponse(HiwearSessions.ORIGIN,HiwearSessionsTest.jar(true));
                byte[] b=n==1?new byte[65537]:(n==2?"not json":n==4?"{\"result\":true}":"{\"result\":true,\"user\":{\"username\":\"test\"}}").getBytes(StandardCharsets.UTF_8);
                return HiwearTransferTest.res(c.request(),n==3?302:200,"application/json",b,
                        n==3?"https://example.invalid/?fixture=PRIVATE_FIXTURE":null);}).build();
            try{ assertFalse(new HiwearAccountClient(fake).login(h,"placeholder",null,null).success); }catch(IOException expected){assertFalse(expected.toString().contains("PRIVATE_FIXTURE"));}
            assertFalse(h.signedIn());assertFalse(s.active().signedIn());
        }
    }
    @Test public void unadvertisedOrUnsupportedOtpCannotCauseANewRequest() throws Exception {
        HiwearSessions sessions=new HiwearSessions(new HiwearSessionsTest.Mem());
        HiwearSessions.Handle h=sessions.begin("test",true,true);AtomicInteger n=new AtomicInteger();
        OkHttpClient fake=new OkHttpClient.Builder().addInterceptor(c->{
            n.incrementAndGet();
            String body="{\"tfaRequired\":true,\"providerId\":\"push\",\"providers\":[{\"id\":\"push\",\"type\":\"push\"},{\"id\":\"untyped\"},{\"id\":\"key\",\"type\":\"passkey\"}]}";
            return HiwearTransferTest.res(c.request(),200,"application/json",body.getBytes(StandardCharsets.UTF_8),null);
        }).build();
        HiwearAccountClient client=new HiwearAccountClient(fake);
        HiwearAccountClient.Result r=client.login(h,"placeholder",null,null);
        assertFalse(r.success);assertFalse(r.challenge);assertTrue(r.providers.isEmpty());
        try{client.login(h,"placeholder","push","111111");fail();}catch(IOException expected){}
        assertEquals(1,n.get());assertFalse(h.isCurrent());assertFalse(h.signedIn());
    }
    @Test public void onlyVerifiedPostMayMutateAndResponseMustConfirmDirection() throws Exception {
        HiwearSessions sessions = new HiwearSessions(new HiwearSessionsTest.Mem());
        HiwearSessions.Handle owner = sessions.begin("fixture", false, false);
        HiwearAttachmentCatalog.Notice notice = new HiwearAttachmentCatalog.Notice(6087, 8, 2, "Qcumber100", "N");
        AtomicInteger requests = new AtomicInteger();
        JSONObject item = new JSONObject().put("authorName", "Qcumber100").put("id", 8).put("position", 2)
                .put("content", "【公告】合成数据\n公告编号：N").put("canLike", true).put("isLiked", false);
        JSONObject result = new JSONObject().put("result", true).put("likeCount", 1).put("isLiked", true);
        JSONObject thread = new JSONObject().put("result", true).put("posts", new org.json.JSONArray().put(item));
        HiwearAccountClient client = new HiwearAccountClient(new OkHttpClient.Builder().addInterceptor(chain -> {
            requests.incrementAndGet();
            Buffer body = new Buffer();
            chain.request().body().writeTo(body);
            try {
                JSONObject request = new JSONObject(body.readUtf8());
                String method = request.getString("method");
                JSONObject params = request.getJSONObject("params");
                if ("getThread".equals(method)) {
                    assertEquals(6087, params.getInt("topicId"));
                    assertEquals(2, params.getInt("startNum"));
                    assertEquals(2, params.getInt("lastNum"));
                } else {
                    assertEquals(item.getBoolean("isLiked") ? "unlikePost" : "likePost", method);
                    assertEquals("8", params.getString("postId"));
                    assertEquals("likePost".equals(method), params.has("reactionId"));
                }
                String json = ("getThread".equals(method) ? thread : result).toString();
                return HiwearTransferTest.res(chain.request(), 200, "application/json", json.getBytes(StandardCharsets.UTF_8), null);
            } catch (org.json.JSONException bad) { throw new AssertionError(bad); }
        }).build());
        HiwearAccountClient.Action like = HiwearAccountClient.Action.LIKE;
        try { client.interact(owner, notice, like, new HiwearCallSlot()); fail("pending login"); }
        catch (IOException expected) { assertEquals(0, requests.get()); }
        owner.saveFromResponse(HiwearSessions.ORIGIN, HiwearSessionsTest.jar(false));
        assertTrue(owner.stageConfirmation("fixture"));
        assertTrue(owner.acceptConfirmation());
        item.put("id", 99);
        try { client.interact(owner, notice, like, new HiwearCallSlot()); fail("wrong post"); }
        catch (IOException expected) { assertEquals(1, requests.get()); }
        item.put("id", 8);
        assertTrue(client.interact(owner, notice, like, new HiwearCallSlot()).message.contains("已点赞"));
        item.put("isLiked", true);
        try { client.interact(owner, notice, like, new HiwearCallSlot()); fail("already liked"); }
        catch (IOException expected) { assertEquals(4, requests.get()); }
        HiwearAccountClient.Action unlike = HiwearAccountClient.Action.UNLIKE;
        try { client.interact(owner, notice, unlike, new HiwearCallSlot()); fail("unconfirmed direction"); }
        catch (IOException expected) { assertEquals(6, requests.get()); }
        result.put("isLiked", false).put("likeCount", 0);
        assertTrue(client.interact(owner, notice, unlike, new HiwearCallSlot()).message.contains("已取消赞"));
        assertEquals(8, requests.get());
        item.put("isLiked", false);
        for (Object invalid : new Object[]{JSONObject.NULL, "false", 0, true}) {
            item.put("isDeleted", invalid);
            int before = requests.get();
            try { client.interact(owner, notice, like, new HiwearCallSlot()); fail("invalid deletion"); }
            catch (IOException expected) { assertEquals(before + 1, requests.get()); }
        }
        item.put("isDeleted", false).put("content", new JSONObject());
        try { client.interact(owner, notice, like, new HiwearCallSlot()); fail("not a string"); }
        catch (IOException expected) { assertEquals(13, requests.get()); }
    }

    @Test public void q100HandshakeAndVerifiedIdProfileUseOneSessionAndKnownProviderOnly() throws Exception {
        HiwearSessionsTest.Mem mem=new HiwearSessionsTest.Mem();
        HiwearSessions sessions=new HiwearSessions(mem);
        HiwearSessions.Handle h=sessions.begin("fixture@example.invalid",true,false);
        AtomicInteger calls=new AtomicInteger();
        AtomicInteger profileId=new AtomicInteger(42);
        OkHttpClient mock=new OkHttpClient.Builder().addInterceptor(chain->{
            Request r=chain.request();
            assertEquals("https://bbs.hiwear.net/forumcopilot.php",r.url().toString());
            assertEquals("Mozilla/5.0 (Linux; Android 12) BiliTerminal",r.header("User-Agent"));
            assertEquals("https://bbs.hiwear.net/",r.header("Referer"));
            assertEquals(12000,chain.connectTimeoutMillis());
            assertEquals(18000,chain.readTimeoutMillis());
            Buffer b=new Buffer();r.body().writeTo(b);
            try {
                JSONObject req=new JSONObject(b.readUtf8()),params=req.getJSONObject("params");
                String response;
                int n=calls.incrementAndGet();
                if(n==1){
                    assertEquals("login",req.getString("method"));
                    assertEquals("fixture@example.invalid",params.getString("loginname"));
                    assertTrue(params.getBoolean("remember"));assertFalse(params.has("trustDevice"));
                    // Legacy Q100 code default only for known exact ids. Explicit
                    // non-code, malformed, unknown and unadvertised remain rejected.
                    response="{\"tfaRequired\":true,\"providerId\":\"totp\",\"providers\":["
                            +"{\"id\":\"email\",\"type\":\"code\"},{\"id\":\"totp\"},"
                            +"{\"id\":\"untyped\"},{\"id\":\"push\",\"type\":\"push\"},"
                            +"{\"id\":\"backup\",\"type\":null},{\"id\":\"app\",\"type\":\"passkey\"}]}";
                }else if(n==2){
                    assertEquals("login",req.getString("method"));assertEquals("totp",params.getString("tfaProvider"));
                    assertEquals("123456",params.getString("tfaCode"));assertFalse(params.getBoolean("trustDevice"));
                    h.saveFromResponse(HiwearSessions.ORIGIN,HiwearSessionsTest.jar(true));
                    response="{\"result\":true,\"user\":{\"username\":\"fixture\",\"id\":\"42\"}}";
                }else{
                    assertEquals("getUserInfo",req.getString("method"));assertEquals("42",params.getString("userId"));
                    assertFalse(params.has("username"));
                    response="{\"result\":true,\"username\":\"fixture\",\"id\":\""+profileId.get()+"\"}";
                }
                return HiwearTransferTest.res(r,200,"application/json",response.getBytes(StandardCharsets.UTF_8),null);
            }catch(org.json.JSONException bad){throw new AssertionError(bad);}
        }).build();
        HiwearAccountClient client=new HiwearAccountClient(mock);
        java.lang.reflect.Field transport=HiwearAccountClient.class.getDeclaredField("accountTransport");
        transport.setAccessible(true);
        OkHttpClient pinned=(OkHttpClient)transport.get(client);
        assertEquals(java.util.Collections.singletonList(Protocol.HTTP_1_1),pinned.protocols());
        assertEquals(40000,pinned.callTimeoutMillis());
        assertFalse(pinned.followRedirects());assertFalse(pinned.followSslRedirects());
        assertFalse(pinned.retryOnConnectionFailure());assertSame(CookieJar.NO_COOKIES,pinned.cookieJar());

        HiwearAccountClient.Result challenge=client.login(h,"synthetic",null,null);
        assertTrue(challenge.challenge);assertEquals(java.util.Arrays.asList("totp","email"),challenge.providers);
        for(String bad:new String[]{"untyped","push","backup","app","unadvertised"}){
            try{client.login(h,"synthetic",bad,"123456");fail("unsupported code provider");}catch(IOException expected){}
        }
        assertEquals(1,calls.get());assertFalse(h.signedIn());assertEquals("",mem.raw);
        assertTrue(client.login(h,"synthetic","totp","123456").success);
        assertFalse(h.signedIn());assertEquals("",mem.raw);
        assertTrue(h.acceptConfirmation());assertEquals("42",h.displayUserId());
        HiwearSessions.Handle restored=new HiwearSessions(mem).active();
        assertTrue(restored.signedIn());assertEquals("42",restored.displayUserId());
        assertFalse(mem.raw.contains("synthetic"));assertFalse(mem.raw.contains("123456"));
        assertTrue(client.interact(restored,null,HiwearAccountClient.Action.PROFILE,new HiwearCallSlot()).message.contains("ID 42"));
        profileId.set(43);
        try{client.interact(restored,null,HiwearAccountClient.Action.PROFILE,new HiwearCallSlot());fail("wrong profile id");}
        catch(IOException expected){}
        assertEquals(4,calls.get());assertTrue(restored.signedIn());
    }

    @Test public void loginRejectionOnlyExposesFixedKnownMeaningNeverRawServerText() throws Exception {
        for(String message:new String[]{"请求的用户未找到。","PRIVATE_FIXTURE"}){
            HiwearSessions sessions=new HiwearSessions(new HiwearSessionsTest.Mem());
            HiwearSessions.Handle owner=sessions.begin("fixture",false,false);
            HiwearAccountClient client=new HiwearAccountClient(new OkHttpClient.Builder().addInterceptor(chain->{
                String json="{\"result\":false,\"resultText\":\""+message+"\"}";
                return HiwearTransferTest.res(chain.request(),200,"application/json",json.getBytes(StandardCharsets.UTF_8),null);
            }).build());
            HiwearAccountClient.Result result=client.login(owner,"synthetic",null,null);
            assertFalse(result.success);assertFalse(owner.signedIn());
            if(message.equals("PRIVATE_FIXTURE"))assertNull(result.failureMessage);
            else assertEquals("未找到 HiWear 用户名或邮箱，请检查后重试。",result.failureMessage);
        }
        for(Object bad:new Object[]{null,JSONObject.NULL,true,1.0,"01","-1","1e2","9223372036854775808"})
            assertEquals("",HiwearSessions.userId(bad));
        assertEquals("42",HiwearSessions.userId(42L));
    }
}
