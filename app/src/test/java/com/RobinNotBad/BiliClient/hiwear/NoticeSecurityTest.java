package com.RobinNotBad.BiliClient.hiwear;

import java.io.File;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import okhttp3.*;
import okio.Buffer;
import org.json.JSONObject;
import org.junit.Rule;
import org.junit.Test;
import org.junit.rules.TemporaryFolder;
import static org.junit.Assert.*;

@org.junit.runner.RunWith(org.robolectric.RobolectricTestRunner.class)
@org.robolectric.annotation.Config(sdk = 33)
public class NoticeSecurityTest {
    private static final String URL = "https://github.com/a/b/releases/download/v1/test.apk";
    private static final String CDN = "https://release-assets.githubusercontent.com/github-production-release-asset/1/2?sig=test";
    @Rule public TemporaryFolder temp = new TemporaryFolder();
    private final HiwearSessions sessions = new HiwearSessions(new HiwearSessionsTest.Mem());

    private HiwearSessions.Handle login() {
        HiwearSessions.Handle owner=sessions.begin("fixture",false,false);
        owner.saveFromResponse(HiwearSessions.ORIGIN,HiwearSessionsTest.jar(false));
        assertTrue(owner.stageConfirmation("fixture"));
        assertTrue(owner.acceptConfirmation());
        return owner;
    }

    @Test public void exactHostAndPathEvenInsideBbcode() {
        String forum="https://bbs.hiwear.net/attachments/3/";
        assertEquals(Arrays.asList(URL,forum),NoticeLinks.extract("[URL=\""+URL+"\"]apk[/URL] "+forum+"。 "+URL));
        for (String bad : new String[]{"http://github.com","https://github.com.evil","https://evilgithub.com",
                "https://user@github.com","https://github.com:81","https://github.com.","https://evil.org"})
            assertNull(bad,NoticeLinks.source(URL.replace("https://github.com",bad)));
        assertNull(NoticeLinks.source(URL+"?secret=1"));
        assertNull(NoticeLinks.source(URL.replace("test.apk","x%2Fy")));
        assertNull(NoticeLinks.source("https://bbs.hiwear.net/login.apk"));
        assertFalse(NoticeLinks.redirect(HttpUrl.parse(forum),HttpUrl.parse(CDN)));
    }

    @Test public void anonymousEvenWhenSignedInAndCancelledFilesNeverPublished() throws Exception {
        HiwearSessions.Handle owner=login();
        for(String target:new String[]{CDN,CDN.replace("https:","http:"),CDN.replace(".com/",".com.evil/"),
                "https://bbs.hiwear.net/attachments/1/"}) {
            File dir=temp.newFolder();
            List<Request> calls=new ArrayList<>();
            OkHttpClient fixture=new OkHttpClient.Builder().cookieJar(owner).addInterceptor(chain->{
                Request r=chain.request();
                calls.add(r);
                assertNull(r.header("Cookie"));
                assertNull(r.header("Authorization"));
                return HiwearTransferTest.res(r,calls.size()==1?302:200,"application/zip",
                        new byte[]{80,75,3,4,1},target);
            }).build();
            HiwearAttachmentTransfer.Job job=new HiwearAttachmentTransfer.Job();
            HiwearAttachmentTransfer transfer=new HiwearAttachmentTransfer(fixture);
            assertSame(CookieJar.NO_COOKIES,transfer.publicTransport().cookieJar());
            assertFalse(transfer.publicTransport().followRedirects());
            try {
                transfer.savePublic(job,owner,URL,dir,(n,total)->{
                    if(n>0)job.cancel();
                });
                fail("blocked or cancelled");
            } catch(IOException expected) { assertEquals(0,dir.list().length); }
            assertEquals(target.equals(CDN)?2:1,calls.size());
        }
    }

    @Test public void publicProfileDoesNotTrustAnotherUsername() throws Exception {
        HiwearSessions.Handle owner=login();
        OkHttpClient fixture=new OkHttpClient.Builder().addInterceptor(chain->{
            assertNull(chain.request().header("Cookie"));
            return HiwearTransferTest.res(chain.request(),200,"application/json",
                    "{\"result\":true,\"username\":\"other\"}".getBytes(StandardCharsets.UTF_8),null);
        }).build();
        try { new HiwearAccountClient(fixture).publicProfile(owner,new HiwearCallSlot()); fail(); }
        catch(IOException expected) {}
    }

    @Test public void onlyExplicitConfirmedReactionsAndNoReplayAcrossAccounts() throws Exception {
        HiwearSessions.Handle owner=login();
        List<String> methods=new ArrayList<>();
        boolean[] liked={false}, denied={false};
        OkHttpClient fixture=new OkHttpClient.Builder().addInterceptor(chain->{
            Buffer body=new Buffer();
            chain.request().body().writeTo(body);
            try {
                JSONObject request=new JSONObject(body.readUtf8());
                String method=request.getString("method");
                methods.add(method);
                JSONObject result=new JSONObject().put("result",true);
                if ("getThread".equals(method)) {
                    JSONObject post=new JSONObject().put("id",4).put("position",2).put("authorName","Qcumber100")
                            .put("content","【公告】fixture\n内容\n公告编号：T").put("canLike",true)
                            .put("likeCount",3).put("isLiked",liked[0]);
                    result.put("posts",new org.json.JSONArray().put(post));
                } else {
                    assertEquals("4",request.getJSONObject("params").getString("postId"));
                    if ("likePost".equals(method)) assertEquals(1,request.getJSONObject("params").getInt("reactionId"));
                    liked[0]=!liked[0];
                    result.put("result",!denied[0]).put("isLiked",liked[0]).put("likeCount",liked[0]?4:3);
                }
                return HiwearTransferTest.res(chain.request(),200,"application/json",
                        result.toString().getBytes(StandardCharsets.UTF_8),null);
            } catch(org.json.JSONException error) { throw new IOException(error); }
        }).build();
        HiwearAccountClient api=new HiwearAccountClient(fixture);
        HiwearAttachmentCatalog.Notice notice=new HiwearAttachmentCatalog.Notice(6087,4,2,"Qcumber100","T");
        HiwearForeground.Reaction off=api.reaction(owner,notice,null,new HiwearCallSlot());
        assertFalse(off.liked);
        assertEquals(1,methods.size());
        HiwearForeground.Reaction on=api.reaction(owner,notice,off,new HiwearCallSlot());
        assertTrue(on.liked);
        assertEquals(4,on.count);
        assertFalse(api.reaction(owner,notice,on,new HiwearCallSlot()).liked);
        assertEquals(Arrays.asList("getThread","getThread","likePost","getThread","unlikePost"),methods);
        denied[0]=true;
        try { api.reaction(owner,notice,off,new HiwearCallSlot()); fail(); } catch(IOException expected) {}
        try { api.reaction(owner,notice,off,new HiwearCallSlot()); fail(); } catch(IOException expected) {}
        assertEquals(8,methods.size());
        sessions.logout();
        try { api.reaction(login(),notice,on,new HiwearCallSlot()); fail(); } catch(IOException expected) {}
        assertEquals(8,methods.size());
    }
}
