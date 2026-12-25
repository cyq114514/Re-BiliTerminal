package com.RobinNotBad.BiliClient.api;

import static org.junit.Assert.*;

import android.app.Application;
import android.content.Context;
import android.content.SharedPreferences;
import androidx.test.core.app.ApplicationProvider;

import com.RobinNotBad.BiliClient.model.Reply;
import com.RobinNotBad.BiliClient.util.NetWorkUtil;
import com.RobinNotBad.BiliClient.util.SharedPreferencesUtil;

import org.json.JSONObject;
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
import java.util.Arrays;
import java.util.Collections;
import java.util.HashSet;
import java.util.List;
import java.util.concurrent.atomic.AtomicReference;

import okhttp3.MediaType;
import okhttp3.OkHttpClient;
import okhttp3.Protocol;
import okhttp3.Request;
import okhttp3.Response;
import okhttp3.ResponseBody;

/** Exact real API requests, in-process synthetic responses on the production interceptor chain. */
@RunWith(RobolectricTestRunner.class)
@Config(sdk = 33, application = Application.class)
public class ReplyLegacyPagingTest {
    private static final String LEGACY = "/x/v2/reply", WBI = "/x/v2/reply/wbi/main";
    private static final String HTML = "<!DOCTYPE html><html>fixture</html>";
    private AtomicReference<OkHttpClient> clients;
    private OkHttpClient previous;
    private SharedPreferences previousPrefs;
    private ArrayList<String> previousHeaders;
    private final List<String> calls = new ArrayList<>();
    private long generation;

    @Before @SuppressWarnings("unchecked") public void setup() throws Exception {
        Field field = NetWorkUtil.class.getDeclaredField("INSTANCE");
        field.setAccessible(true);
        clients = (AtomicReference<OkHttpClient>) field.get(null);
        previous = clients.get();
        previousPrefs = SharedPreferencesUtil.sharedPreferences;
        previousHeaders = NetWorkUtil.webHeaders;
        Context ctx = ApplicationProvider.getApplicationContext();
        SharedPreferences prefs = ctx.getSharedPreferences("reply-legacy-test", Context.MODE_PRIVATE);
        prefs.edit().clear().putString("wbi_mixin_key","0123456789abcdef0123456789abcdef")
                .putLong("last_wbi_time", System.currentTimeMillis()).commit();
        SharedPreferencesUtil.sharedPreferences = prefs;
        NetWorkUtil.webHeaders = new ArrayList<>(Arrays.asList("Cookie","fixture=session", "User-Agent","test"));
        generation = NetWorkUtil.getAccountGeneration();
    }
    @After public void restore() {
        clients.set(previous);
        SharedPreferencesUtil.sharedPreferences = previousPrefs;
        NetWorkUtil.webHeaders = previousHeaders;
    }

    interface Fixture { Response respond(Request r, int call) throws IOException; }
    private void fixture(Fixture f) {
        calls.clear();
        clients.set(null);
        // Keep the real redirect, trace and cookie interception. The last application
        // interceptor is a hermetic origin and never calls chain.proceed.
        clients.set(NetWorkUtil.getOkHttpInstance().newBuilder().addInterceptor(chain -> {
            Request r = chain.request();
            assertEquals("GET", r.method());
            assertTrue(r.url().isHttps());
            assertEquals("api.bilibili.com",r.url().host());
            assertEquals("fixture=session",r.header("Cookie"));
            assertEquals(Long.valueOf(generation),r.tag(Long.class));
            String path = r.url().encodedPath();
            assertEquals("42",r.url().queryParameter("oid"));
            assertEquals("1",r.url().queryParameter("type"));
            if (LEGACY.equals(path)) {
                assertNull(r.url().queryParameter("pagination_str"));
                assertNull(r.url().queryParameter("seek_rpid"));
                assertNull(r.url().queryParameter("w_rid"));
                assertEquals("20",r.url().queryParameter("ps"));
                calls.add("p:" + r.url().queryParameter("pn") + ":" + r.url().queryParameter("sort"));
            } else {
                assertEquals(WBI,path);
                assertNotNull(r.url().queryParameter("w_rid"));
                assertNotNull(r.url().queryParameter("wts"));
                assertNull(r.url().queryParameter("pn"));
                try {
                    calls.add("w:" + new JSONObject(r.url().queryParameter("pagination_str")).getString("offset")
                            + ":" + r.url().queryParameter("seek_rpid"));
                } catch (Exception e) { throw new AssertionError(e); }
            }
            return f.respond(r,calls.size());
        }).build());
    }
    private static Response response(Request r, int status, String body) {
        return new Response.Builder().request(r).protocol(Protocol.HTTP_1_1).code(status)
                .message("offline").body(ResponseBody.create(MediaType.parse("application/json"),body)).build();
    }
    private static String row(int rpid) { return "{\"rpid\":" + rpid
            + ",\"oid\":42,\"type\":1,\"root\":0,\"content\":{\"message\":\"fixture " + rpid + "\"}}"; }
    private static String legacy(int pn, String counts, String replies, String pinned) {
        return "{\"code\":0,\"data\":{\"page\":{\"num\":" + pn + ",\"size\":20" + counts
                + "},\"replies\":" + replies + pinned + "}}";
    }
    private static String wbi(String offset, String total) {
        return "{\"code\":0,\"data\":{\"cursor\":{\"is_begin\":true,\"is_end\":" + offset.isEmpty()
                + ",\"pagination_reply\":{\"next_offset\":\"" + offset + "\"}" + total
                + "},\"replies\":[" + row(11) + "]}}";
    }
    private ReplyApi.ReplyResult read(long seek, String cursor, int sort, boolean legacy,
                                      boolean first, List<Reply> rows) throws Exception {
        // Resolve at runtime so this test-only acceptance commit can run against the
        // unfixed main: a missing implementation is a real failing test, not compile red.
        Method method = ReplyApi.class.getMethod("getRepliesForGeneration", long.class, long.class,
                String.class, int.class, int.class, List.class, boolean.class, boolean.class, long.class);
        try { return (ReplyApi.ReplyResult) method.invoke(null,42L,seek,cursor,1,sort,rows,legacy,first,generation); }
        catch (InvocationTargetException ex) {
            Throwable cause = ex.getCause();
            if (cause instanceof AssertionError) throw (AssertionError) cause;
            throw ex;
        }
    }

    @Test public void explicitLegacyShortPagesAndPinnedDuplicatesUseRootCountNotAggregate() throws Exception {
        fixture((r,n) -> n == 1
                ? response(r,200,legacy(1,",\"count\":41,\"acount\":104","["+row(11)+"]",",\"upper\":{\"top\":"+row(11).replace("\"oid\":42,","")+"}"))
                : n == 2 ? response(r,200,legacy(2,",\"count\":41,\"acount\":104","["+row(11)+","+row(21)+"]",""))
                : response(r,200,legacy(3,",\"count\":41,\"acount\":104","["+row(31)+"]","")));
        List<Reply> one = new ArrayList<>(), two = new ArrayList<>(), three = new ArrayList<>();
        ReplyApi.ReplyResult first = read(0,"",3,true,true,one);
        assertTrue(first.isSuccess()); assertFalse(first.isEnd());
        assertEquals("p:2",first.nextOffset); assertEquals(104,first.allCount);
        assertEquals(2,one.size()); assertTrue(one.get(0).isTop); assertEquals(42L,one.get(0).oid);
        HashSet<Long> seen = new HashSet<>(); ReplyApi.filterDuplicateReplies(one,seen);
        assertEquals(1,one.size());
        ReplyApi.ReplyResult second = read(0,first.nextOffset,3,true,false,two);
        assertFalse(second.isEnd()); assertEquals("p:3",second.nextOffset);
        ReplyApi.filterDuplicateReplies(two,seen); assertEquals(21L,two.get(0).rpid); assertEquals(1,two.size());
        assertTrue(read(0,second.nextOffset,3,true,false,three).isEnd());
        assertEquals(Arrays.asList("p:1:1","p:2:1","p:3:1"),calls);
    }
    @Test public void explicitEmptyUnknownAndZeroAreNotRootCounts() throws Exception {
        fixture((r,n)->response(r,200,legacy(n,"",n==1?"["+row(11)+"]":"null","")));
        ReplyApi.ReplyResult start=read(0,"",2,true,true,new ArrayList<>());
        assertFalse(start.isEnd()); assertEquals(-1,start.allCount);
        ReplyApi.ReplyResult end=read(0,start.nextOffset,2,true,false,new ArrayList<>());
        assertTrue(end.isEnd()); assertEquals(-1,end.allCount);
        assertEquals(Arrays.asList("p:1:0","p:2:0"),calls);
        fixture((r,n)->response(r,200,legacy(1,",\"count\":0,\"acount\":0","[]","")));
        ReplyApi.ReplyResult zero=read(0,"",3,true,true,new ArrayList<>());
        assertTrue(zero.isEnd());assertEquals(0,zero.allCount);
    }
    @Test public void legacyCursorMustBeCanonicalAndNeverRestartAtOne() throws Exception {
        fixture((r,n)->{throw new AssertionError("invalid page emitted network request");});
        for(String malformed : Arrays.asList(null,"","p:0","p:1","p:-2","p:+2","p:02","p: 2","p:2147483648",
                "wbi:opaque","plain:other","foo","2")) {
            assertFalse(read(0,malformed,3,true,false,new ArrayList<>()).isSuccess());
        }
        assertFalse(read(0,"p:2",3,true,true,new ArrayList<>()).isSuccess());
        assertFalse(read(0,"",99,true,true,new ArrayList<>()).isSuccess());
        assertTrue(calls.isEmpty());
    }
    @Test public void wbiOpaqueLegacyLookingOffsetAndSeekStillUseSignedRoute() throws Exception {
        fixture((r,n)->response(r,200,wbi(n==1?"p:2":"",",\"all_count\":2")));
        ReplyApi.ReplyResult first=read(0,"",3,false,true,new ArrayList<>());
        assertEquals("wbi:p:2",first.nextOffset);
        assertTrue(read(0,first.nextOffset,3,false,false,new ArrayList<>()).isEnd());
        assertTrue(read(91,"",3,true,true,new ArrayList<>()).isEnd());
        assertEquals(Arrays.asList("w::null","w:p:2:null","w::91"),calls);
        fixture((r,n)->response(r,200,wbi("",",\"all_count\":9")));
        assertTrue(ReplyApi.getRepliesLazyWithRetry(42,0,"p:2",1,3,new ArrayList<>()).isSuccess());
        assertEquals(Collections.singletonList("w:p:2:null"),calls);
    }
    @Test public void explicitBusinessAndHttpDenialsNotRetriedOrRoutedElsewhere() throws Exception {
        for (int code : new int[]{-101,-403,-404,-352,12002,12014,12045}) {
            fixture((r,n)->response(r,200,"{\"code\":"+code+"}"));
            List<Reply> rows = new ArrayList<>();
            ReplyApi.ReplyResult denied=read(0,"p:2",3,true,false,rows);
            assertEquals(code,denied.apiCode);assertFalse(denied.isSuccess());assertTrue(rows.isEmpty());
            assertEquals(Collections.singletonList("p:2:1"),calls);
        }
        for (int status : new int[]{401,403,412,429,503}) {
            fixture((r,n)->response(r,status,HTML));
            assertEquals(status,read(0,"",3,true,true,new ArrayList<>()).apiCode);
            assertEquals(Collections.singletonList("p:1:1"),calls);
        }
        fixture((r,n)->response(r,200,HTML));
        assertFalse(read(0,"",3,true,true,new ArrayList<>()).isSuccess());
        assertEquals(Collections.singletonList("p:1:1"),calls);
    }
    @Test public void redirectsAreStoppedByTheProductionInterceptor() throws Exception {
        fixture((r,n)->response(r,302,"").newBuilder()
                .header("Location","/x/v2/reply/wbi/main?oid=42&type=1").build());
        assertEquals(302,read(0,"p:2",3,true,false,new ArrayList<>()).apiCode);
        assertEquals(Collections.singletonList("p:2:1"),calls);
    }
    @Test public void malformedMetadataOrRowNeverPartiallyCommitsOrPretendsEmpty() throws Exception {
        List<String> invalid=Arrays.asList(
                legacy(1,",\"count\":-1","["+row(11)+"]",""),
                legacy(1,",\"acount\":1.5","["+row(11)+"]",""),
                legacy(1,"","["+row(11)+",{}]",""),
                legacy(1,"","{}",""),
                legacy(2,"","["+row(11)+"]",""),
                legacy(1,"","["+row(11).replace("\"oid\":42","\"oid\":43")+"]",""),
                legacy(1,",\"count\":0","["+row(11)+"]",""),
                "{\"code\":0,\"data\":{\"page\":{\"num\":1,\"size\":20}}}",
                "{\"code\":0,\"data\":{\"page\":{\"num\":1,\"size\":0},\"replies\":[]}}",
                "{\"code\":0.25,\"data\":{\"page\":{\"num\":1,\"size\":20},\"replies\":[]}}");
        for(String body:invalid) {
            fixture((r,n)->response(r,200,body)); List<Reply> out=new ArrayList<>();
            assertFalse(read(0,"",3,true,true,out).isSuccess());assertTrue(out.isEmpty());
            assertEquals(Collections.singletonList("p:1:1"),calls);
        }
        fixture((r,n)->response(r,200,legacy(Integer.MAX_VALUE,"","["+row(11)+"]","")));
        assertFalse(read(0,"p:2147483647",3,true,false,new ArrayList<>()).isSuccess());
        assertEquals(Collections.singletonList("p:2147483647:1"),calls);
    }
    @Test public void transientTransportRetriesOnlyExactPageOnce() throws Exception {
        fixture((r,n)->{throw new IOException("fixture transport");});
        assertFalse(read(0,"p:2",3,true,false,new ArrayList<>()).isSuccess());
        assertEquals(Arrays.asList("p:2:1","p:2:1"),calls);
    }
}
