package com.RobinNotBad.BiliClient.ui;

import android.app.Instrumentation;
import android.os.Bundle;
import android.content.SharedPreferences;
import com.RobinNotBad.BiliClient.api.ReplyApi;
import com.RobinNotBad.BiliClient.model.Reply;
import com.RobinNotBad.BiliClient.model.SettingSection;
import com.RobinNotBad.BiliClient.activity.settings.SettingRepliesActivity;
import com.RobinNotBad.BiliClient.util.NetWorkUtil;
import com.RobinNotBad.BiliClient.util.SharedPreferencesUtil;

import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.concurrent.atomic.AtomicReference;
import org.json.JSONObject;
import okhttp3.OkHttpClient;
import okhttp3.Request;
import okhttp3.Response;
import okhttp3.ResponseBody;
import okhttp3.Protocol;
import okhttp3.MediaType;
import static org.junit.Assert.*;

/** Native Android 4.4/5/9 runner verifies actual URL construction, parsing and refusal without AndroidX. */
final class LegacyCommentPagingAcceptance {
    private final Instrumentation inst;
    LegacyCommentPagingAcceptance(Instrumentation inst){this.inst=inst;}
    private void receipt(String stage) {
        Bundle b=new Bundle();b.putString("stream","COMMENT_PAGING_STAGE "+stage+"\n");inst.sendStatus(0,b);
    }
    private static ReplyApi.ReplyResult read(String cursor,int sort,boolean old,boolean first,List<Reply> out,long gen) throws Exception {
        Method method=ReplyApi.class.getMethod("getRepliesForGeneration",long.class,long.class,String.class,
                int.class,int.class,List.class,boolean.class,boolean.class,long.class);
        return (ReplyApi.ReplyResult)method.invoke(null,42L,0L,cursor,1,sort,out,old,first,gen);
    }
    private static String row(int id){return "{\"rpid\":"+id+",\"content\":{\"message\":\"fixture "+id+"\"}}";}
    private static String page(int num,String count,String rows){
        return "{\"code\":0,\"data\":{\"page\":{\"num\":"+num+",\"size\":20"+count+"},\"replies\":["+rows+"]}}";
    }
    @SuppressWarnings("unchecked") void run() throws Exception {
        SharedPreferences prefs=SharedPreferencesUtil.getSharedPreferences();
        assertEquals(0,prefs.getLong(SharedPreferencesUtil.mid,0));assertTrue(prefs.getString(SharedPreferencesUtil.cookies,"").isEmpty());
        Method legacyKey=SharedPreferencesUtil.class.getMethod("getBoolean",String.class,boolean.class);
        final String key="reply_legacy_paging";
        prefs.edit().remove(key).remove(SharedPreferencesUtil.FOLDED_REPLY_HINT).commit();
        assertFalse((Boolean)legacyKey.invoke(null,key,false));
        int foundCount=0,foundRoute=0;
        for(SettingSection section:SettingRepliesActivity.buildSections(inst.getTargetContext())) {
            if(key.equals(section.id)){foundRoute++;assertEquals("false",section.defaultValue);}
            if(SharedPreferencesUtil.FOLDED_REPLY_HINT.equals(section.id)){foundCount++;assertEquals("false",section.defaultValue);}
        }
        assertEquals(1,foundCount);assertEquals(1,foundRoute);
        receipt("defaults");
        Field field=NetWorkUtil.class.getDeclaredField("INSTANCE");field.setAccessible(true);
        AtomicReference<OkHttpClient> clients=(AtomicReference<OkHttpClient>)field.get(null);
        OkHttpClient previous=clients.get();List<String> calls=new ArrayList<>();
        final long generation=NetWorkUtil.getAccountGeneration();
        // Use existing WBI signing path against in-process fixture, not a new network connection.
        OkHttpClient fixture=new OkHttpClient.Builder().addInterceptor(chain->{
            Request r=chain.request();assertEquals("GET",r.method());assertTrue(r.url().isHttps());
            assertEquals("api.bilibili.com",r.url().host());String path=r.url().encodedPath();
            int status=200;String body;
            if("/x/web-interface/nav".equals(path)){
                String keyImage="https://fixture.invalid/00000000000000000000000000000000.png";
                body="{\"code\":0,\"data\":{\"wbi_img\":{\"img_url\":\""+keyImage+"\",\"sub_url\":\""+keyImage+"\"}}}";
            }else if("/x/v2/reply/wbi/main".equals(path)){
                assertEquals("42",r.url().queryParameter("oid"));assertNotNull(r.url().queryParameter("w_rid"));
                assertNull(r.url().queryParameter("pn"));calls.add("wbi");
                body="{\"code\":0,\"data\":{\"cursor\":{\"is_begin\":true,\"is_end\":true,\"all_count\":2},\"replies\":["+row(1)+"]}}";
            }else{
                assertEquals("/x/v2/reply",path);assertEquals("42",r.url().queryParameter("oid"));
                assertEquals("1",r.url().queryParameter("type"));assertEquals("20",r.url().queryParameter("ps"));
                assertNull(r.url().queryParameter("pagination_str"));assertNull(r.url().queryParameter("w_rid"));
                String pn=r.url().queryParameter("pn"),sort=r.url().queryParameter("sort");
                calls.add(pn+":"+sort);
                if("2".equals(pn))body=page(2,",\"count\":21,\"acount\":70",row(2));
                else if("1".equals(pn)&&"1".equals(sort))body=page(1,",\"count\":21,\"acount\":70",row(1));
                else if("1".equals(pn)&&"0".equals(sort)){status=412;body="<!DOCTYPE html><html>fixture</html>";}
                else throw new AssertionError("unexpected legacy request");
            }
            return new Response.Builder().request(r).protocol(Protocol.HTTP_1_1).code(status).message("offline")
                    .body(ResponseBody.create(MediaType.parse("application/json"),body)).build();
        }).build();
        clients.set(fixture);
        try{
            List<Reply> rows=new ArrayList<>();
            ReplyApi.ReplyResult wbi=read("",3,false,true,rows,generation);
            assertTrue(wbi.isEnd());assertEquals(2,wbi.allCount);assertEquals(1,rows.size());
            assertEquals(Arrays.asList("wbi"),calls);receipt("wbi-default");
            prefs.edit().putBoolean(key,true).commit();rows.clear();
            ReplyApi.ReplyResult first=read("",3,true,true,rows,generation);
            assertTrue(first.isSuccess());assertFalse(first.isEnd());assertEquals("p:2",first.nextOffset);
            assertEquals(70,first.allCount);assertEquals(1,rows.size());receipt("legacy-short");
            rows.clear();prefs.edit().putBoolean(key,false).commit();
            ReplyApi.ReplyResult second=read(first.nextOffset,3,true,false,rows,generation);
            assertTrue(second.isEnd());assertEquals(70,second.allCount);assertEquals(2,rows.get(0).rpid);
            assertEquals(Arrays.asList("wbi","1:1","2:1"),calls);receipt("legacy-next");
            assertFalse(read("p:0",3,true,false,new ArrayList<>(),generation).isSuccess());
            assertEquals(3,calls.size());receipt("invalid-no-request");
            ReplyApi.ReplyResult error=read("",2,true,true,new ArrayList<>(),generation);
            assertEquals(412,error.apiCode);assertFalse(error.isSuccess());
            assertEquals(Arrays.asList("wbi","1:1","2:1","1:0"),calls);
            receipt("denial-no-fallback");
        }finally{clients.set(previous);prefs.edit().remove(key).commit();}
        new EndHintDeviceContract(inst, false).run();
        receipt("comment-end-viewport");
        new EndHintDeviceContract(inst, true).run();
        receipt("dynamic-end-viewport");
    }
}
