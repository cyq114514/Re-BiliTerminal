package com.RobinNotBad.BiliClient.hiwear;
import java.io.File;
import java.io.IOException;
import java.util.List;
import okhttp3.*;
import org.json.*;
import org.junit.Test;
import org.junit.Rule;
import org.junit.rules.TemporaryFolder;
import static org.junit.Assert.*;
@org.junit.runner.RunWith(org.robolectric.RobolectricTestRunner.class)
@org.robolectric.annotation.Config(sdk=33)
public class HiwearAttachmentCatalogTest {
    @Rule public TemporaryFolder temp=new TemporaryFolder();
    static HiwearAttachmentCatalog.Notice notice(){return new HiwearAttachmentCatalog.Notice(6087,42,7,"Qcumber100","FIXTURE-N1");}
    static JSONObject attachment(long id,String filename,String mime,long bytes,String href)throws JSONException{
        return new JSONObject().put("id",id).put("fileName",filename).put("mimeType",mime).put("fileSize",bytes).put("url",href);
    }
    static JSONObject reply(JSONArray attachments)throws JSONException {
        JSONObject p=new JSONObject().put("id",42).put("position",7).put("authorName","Qcumber100")
                .put("content","【公告】合成公告\n测试正文\n公告编号：FIXTURE-N1\n最后更新：FIXTURE").put("attachments",attachments);
        return new JSONObject().put("result",true).put("posts",new JSONArray().put(p));
    }
    @Test public void onlyExactNoticeAndNativeAttachmentMetadataAreEligible()throws Exception {
        HiwearSessions s=new HiwearSessions(new HiwearSessionsTest.Mem());
        JSONArray array=new JSONArray().put(attachment(12,"valid.bin","application/octet-stream",4,"https://bbs.hiwear.net/attachments/12/?signature=PRIVATE_FIXTURE"))
                .put(attachment(13,"foreign.bin","application/octet-stream",4,"https://else.invalid/attachments/13/"))
                .put(attachment(14,"markup.html","text/html",4,""))
                .put(attachment(15,"oversize.bin","application/octet-stream",HiwearAttachmentTransfer.MAX_BYTES+1,""))
                .put(attachment(16,"wrong_id.bin","application/octet-stream",4,"https://bbs.hiwear.net/attachments/22/"))
                .put(attachment(17,"bad-size.bin","application/octet-stream",-1,""));
        JSONObject result=reply(array);
        List<HiwearAttachmentCatalog.Attachment> eligible=HiwearAttachmentCatalog.parse(result,notice(),s.active());
        assertEquals(1,eligible.size());assertEquals(12,eligible.get(0).id);assertEquals("valid.bin",eligible.get(0).name);
        assertFalse(eligible.get(0).name.contains("PRIVATE_FIXTURE"));
        JSONObject alias=new JSONObject(result.toString());
        alias.getJSONArray("posts").getJSONObject(0).put("authorName","qcumber100");
        try{HiwearAttachmentCatalog.parse(alias,notice(),s.active());fail("raw spelling changed");}
        catch(IOException expected){}
        assertEquals(1,HiwearAttachmentCatalog.parse(alias,
                new HiwearAttachmentCatalog.Notice(6087,42,7,"qcumber100","FIXTURE-N1"),s.active()).size());
        for(String key:new String[]{"authorName","id","position","content","isDeleted"}) {
            JSONObject wrong=new JSONObject(result.toString());JSONObject post=wrong.getJSONArray("posts").getJSONObject(0);
            post.put(key,key.equals("authorName")?"Other":key.equals("content")?"【公告】替换\n公告编号：OTHER":
                    key.equals("isDeleted")?true:1);
            try{HiwearAttachmentCatalog.parse(wrong,notice(),s.active());fail(key);}catch(IOException expected){}
        }
        s.begin("other",false,false);assertFalse(eligible.get(0).belongsTo(s.active()));
    }

    @Test public void explicitQueryThenSaveUsesSameOwnerAndReportsBytesAndRejectsMimeSubstitute() throws Exception {
        HiwearSessions s=new HiwearSessions(new HiwearSessionsTest.Mem());HiwearForegroundTest.Pump io=new HiwearForegroundTest.Pump(),main=new HiwearForegroundTest.Pump();
        final byte[] data={(byte)0x89,80,78,71,13,10,26,10,5};int[] calls={0},saved={0};final java.util.List<Long> progress=new java.util.ArrayList<>();
        OkHttpClient fake=new OkHttpClient.Builder().addInterceptor(c->{
            calls[0]++;
            if(c.request().method().equals("POST")) {
                assertEquals(com.RobinNotBad.BiliClient.api.HiwearAnnouncementApi.ENDPOINT,c.request().url().toString());
                okio.Buffer b=new okio.Buffer();c.request().body().writeTo(b);
                try {
                    JSONObject req=new JSONObject(b.readUtf8());assertEquals("getThread",req.getString("method"));
                    JSONObject params=req.getJSONObject("params");assertEquals(6087,params.getLong("topicId"));
                    assertEquals(7,params.getInt("startNum"));assertEquals(7,params.getInt("lastNum"));
                    return HiwearTransferTest.res(c.request(),200,"application/json",reply(new JSONArray().put(attachment(12,"valid.bin","image/png",data.length,""))).toString().getBytes("UTF-8"),null);
                }catch(JSONException problem){throw new AssertionError(problem);}
            }
            assertEquals("/attachments/12/",c.request().url().encodedPath());
            return HiwearTransferTest.res(c.request(),200,"image/png",data,null);
        }).build();
        HiwearForeground screen=new HiwearForeground(s,new HiwearAccountClient(fake),new HiwearAttachmentTransfer(fake),
                new HiwearAttachmentCatalog(fake),temp.getRoot(),io,main);
        final HiwearAttachmentCatalog.Attachment[] selected={null};
        screen.listAttachments(notice(),(items,message)->{assertEquals(1,items.size());selected[0]=items.get(0);});
        assertEquals(0,calls[0]);io.run();main.run();assertEquals(1,calls[0]);
        screen.save(selected[0],(bytes,total)->{assertEquals(data.length,total);progress.add(bytes);},(ok,msg,methods,file)->{
            assertTrue(ok);assertEquals(data.length,file.length());saved[0]++;});
        assertEquals(1,calls[0]);io.run();main.run();assertEquals(2,calls[0]);assertEquals(1,saved[0]);
        assertEquals(java.util.Arrays.asList(0L,(long)data.length),progress);
        s.logout();
        screen.save(selected[0],null,(ok,msg,p,f)->assertFalse(ok));io.run();main.run();assertEquals(2,calls[0]);
        try{new HiwearAttachmentTransfer(new OkHttpClient.Builder().addInterceptor(c->HiwearTransferTest.res(c.request(),200,"image/jpeg",data,null)).build()).save(new HiwearAttachmentTransfer.Job(),s.active(),12,"","substitute.bin",data.length,"image/png",temp.getRoot(),null);fail();}
        catch(IOException expected){}
        try{new HiwearAttachmentTransfer(new OkHttpClient.Builder().addInterceptor(c->HiwearTransferTest.res(c.request(),200,"image/png",new byte[]{1,2,3,4},null)).build()).save(new HiwearAttachmentTransfer.Job(),s.active(),12,"","bad.png",4,"image/png",temp.getRoot(),null);fail();}
        catch(IOException expected){}
        assertEquals(1,HiwearDownloadFiles.history(temp.getRoot()).size());
    }
}
