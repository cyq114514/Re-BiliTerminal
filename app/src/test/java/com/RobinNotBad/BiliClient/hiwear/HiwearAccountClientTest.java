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
}
