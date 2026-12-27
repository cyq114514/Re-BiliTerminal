package com.RobinNotBad.BiliClient.hiwear;
import java.io.File;
import java.util.ArrayDeque;
import java.util.Queue;
import java.util.concurrent.Executor;
import org.junit.Rule;
import org.junit.Test;
import org.junit.rules.TemporaryFolder;
import okhttp3.OkHttpClient;
import static org.junit.Assert.*;
@org.junit.runner.RunWith(org.robolectric.RobolectricTestRunner.class)
@org.robolectric.annotation.Config(sdk = 33)
public class HiwearForegroundTest {
    @Rule public TemporaryFolder dir=new TemporaryFolder();
    static class Pump implements Executor {
        Queue<Runnable> q=new ArrayDeque<>();
        public void execute(Runnable r) {q.add(r);}
        void run(){while(!q.isEmpty())q.remove().run();}
    }

    @Test public void closingScreenAfterHttpBeforeUiCannotReinstallLoginOrDeliverOldResult(){
        HiwearSessionsTest.Mem mem=new HiwearSessionsTest.Mem();HiwearSessions s=new HiwearSessions(mem);
        Pump io=new Pump(),main=new Pump();
        OkHttpClient transport=new OkHttpClient.Builder().addInterceptor(c->{
            s.active().saveFromResponse(HiwearSessions.ORIGIN,HiwearSessionsTest.jar(true));
            byte[] b="{\"result\":true,\"user\":{\"username\":\"test\"}}".getBytes(java.nio.charset.StandardCharsets.UTF_8);
            return HiwearTransferTest.res(c.request(),200,"application/json",b,null);}).build();
        HiwearForeground screen=new HiwearForeground(s,new HiwearAccountClient(transport),new HiwearAttachmentTransfer(transport),dir.getRoot(),io,main);
        screen.login("test","fixture",true,true,(a,b,c,d)->fail("obsolete owner"));
        io.run();assertFalse(s.active().signedIn());assertEquals("",mem.raw);
        screen.detach();main.run();assertFalse(s.active().signedIn());assertEquals("",mem.raw);
    }

    @Test public void ordinaryLoginDoesNotRememberOrTrustByDefault(){
        HiwearSessionsTest.Mem mem=new HiwearSessionsTest.Mem();HiwearSessions s=new HiwearSessions(mem);
        Pump io=new Pump(),main=new Pump();int[] count={0};
        OkHttpClient mock=new OkHttpClient.Builder().addInterceptor(c->{
            s.active().saveFromResponse(HiwearSessions.ORIGIN,HiwearSessionsTest.jar(true));
            return HiwearTransferTest.res(c.request(),200,"application/json","{\"result\":true,\"user\":{\"username\":\"fixture\"}}".getBytes(java.nio.charset.StandardCharsets.UTF_8),null);}).build();
        HiwearForeground screen=new HiwearForeground(s,new HiwearAccountClient(mock),new HiwearAttachmentTransfer(mock),dir.getRoot(),io,main);
        screen.login("fixture","placeholder",(ok,msg,methods,file)->{assertTrue(ok);count[0]++;});io.run();main.run();io.run();main.run();
        assertTrue(screen.signedIn()); assertEquals("fixture",screen.displayName()); assertEquals(1,count[0]);assertEquals("",mem.raw);
        screen.detach(); assertTrue(s.active().signedIn()); assertFalse(new HiwearSessions(mem).active().signedIn());
    }
    @Test public void explicitPrivateSaveRequiresNoStorageGrantAndRetiredWorkerCannotDeliver(){
        HiwearSessions s=new HiwearSessions(new HiwearSessionsTest.Mem());
        Pump io=new Pump(),main=new Pump();int[] calls={0},completed={0};
        OkHttpClient transport=new OkHttpClient.Builder().addInterceptor(c->{calls[0]++;
            return HiwearTransferTest.res(c.request(),200,"application/octet-stream",new byte[]{1,2},null);}).build();
        HiwearForeground screen=new HiwearForeground(s,new HiwearAccountClient(transport),new HiwearAttachmentTransfer(transport),dir.getRoot(),io,main);
        screen.save(12,null,"ok.bin",2,(ok,msg,p,file)->{assertTrue(ok);assertEquals(2,file.length());completed[0]++;});
        assertEquals(0,calls[0]);io.run();main.run();assertEquals(1,completed[0]);
        screen.save(13,null,"obsolete.bin",2,(a,b,c,d)->fail("obsolete owner"));screen.detach();io.run();main.run();
        assertEquals(1,calls[0]); assertFalse(new File(dir.getRoot(),"obsolete.bin").exists());
    }
    @Test public void diskNeverSeesHttpOnlyConfirmationEvenOnImmediateProcessReopen() throws Exception {
        File root=dir.newFolder("no_backup");Pump disk=new Pump(),io=new Pump(),main=new Pump();
        HiwearCredentialFile store=new HiwearCredentialFile(root,disk);
        HiwearSessions s=new HiwearSessions(store);
        OkHttpClient fake=confirmed(s);
        HiwearForeground screen=new HiwearForeground(s,new HiwearAccountClient(fake),new HiwearAttachmentTransfer(fake),root,io,main);
        screen.login("test","fixture",true,true,(ok,msg,p,file)->fail("detached"));
        io.run();
        // Old A had already durably persisted (and flushed) this pending reply here.
        assertFalse(new File(root,"hiwear/session-v1").exists());
        assertFalse(new HiwearSessions(new HiwearCredentialFile(root,new Pump())).active().signedIn());
        screen.detach(); // deliberately do not let either disk/UI pump clean up before reopen
        assertFalse(new HiwearSessions(new HiwearCredentialFile(root,new Pump())).active().signedIn());
        main.run();disk.run();
        int[] accepted={0};
        screen.login("test","fixture",true,true,(ok,msg,p,file)->{assertTrue(msg,ok);accepted[0]++;});
        io.run();assertEquals(0,accepted[0]);main.run();assertEquals(0,accepted[0]);
        io.run();main.run();assertEquals(1,accepted[0]);
        assertTrue(new HiwearSessions(new HiwearCredentialFile(root,new Pump())).active().signedIn());
    }

    @Test public void logoutPendingReceiptUsesRetiredSessionAndNeverClaimsAnonymousSuccess() throws Exception {
        File root=dir.newFolder("no_backup");Pump disk=new Pump(),io=new Pump(),main=new Pump();
        HiwearSessions s=new HiwearSessions(new HiwearCredentialFile(root,disk));
        int[] remote={0};OkHttpClient fake=new OkHttpClient.Builder().addInterceptor(c->{
            okio.Buffer body=new okio.Buffer();c.request().body().writeTo(body);
            if(body.readUtf8().contains("\"logout\"")){remote[0]++;return HiwearTransferTest.res(c.request(),200,"application/json","{\"result\":true}".getBytes(java.nio.charset.StandardCharsets.UTF_8),null);}
            s.active().saveFromResponse(HiwearSessions.ORIGIN,HiwearSessionsTest.jar(true));
            return HiwearTransferTest.res(c.request(),200,"application/json","{\"result\":true,\"user\":{\"username\":\"fixture\"}}".getBytes(java.nio.charset.StandardCharsets.UTF_8),null);
        }).build();
        HiwearForeground screen=new HiwearForeground(s,new HiwearAccountClient(fake),new HiwearAttachmentTransfer(fake),root,io,main);
        screen.login("test","fixture",true,true,(ok,msg,p,file)->fail("old owner"));io.run();
        screen.logout((ok,msg,p,file)->{assertFalse(ok);assertTrue(msg.contains("服务端退出未确认"));});
        io.run();main.run();
        // The application interceptor cannot exercise actual wire cookie transmission. It must
        // not report remote logout success just because an anonymous result:true was returned.
        assertEquals(1,remote[0]);assertFalse(s.active().signedIn());
        screen.logout((ok,msg,p,file)->assertFalse(ok));io.run();main.run();assertEquals(1,remote[0]);
    }

    @Test public void diskFailureCannotReportSuccessfulRememberedLogin() throws Exception {
        File unavailable=dir.newFile("file-instead-of-root");
        Pump disk=new Pump(),io=new Pump(),main=new Pump();
        HiwearSessions s=new HiwearSessions(new HiwearCredentialFile(unavailable,disk));
        OkHttpClient fake=confirmed(s);int[] failed={0};
        HiwearForeground screen=new HiwearForeground(s,new HiwearAccountClient(fake),new HiwearAttachmentTransfer(fake),unavailable,io,main);
        screen.login("test","fixture",true,true,(ok,msg,p,file)->{assertFalse(ok);failed[0]++;});
        io.run();main.run();io.run();main.run();assertEquals(1,failed[0]);assertFalse(s.active().signedIn());disk.run();
    }
    /** Exact race shared between independently created screens, deterministic worker/main order
     * and actual private credential file rather than a simulated persistence flag. */
    @Test public void logoutOnAnotherScreenBeforeFinalReceiptCannotReportOldSuccess() throws Exception {
        File root=dir.newFolder("shared-logout");Pump disk=new Pump(),io=new Pump(),mainA=new Pump(),mainB=new Pump();
        HiwearSessions sessions=new HiwearSessions(new HiwearCredentialFile(root,disk));
        OkHttpClient fake=sharedFixture(sessions);
        HiwearForeground a=screen(sessions,fake,root,io,mainA), b=screen(sessions,fake,root,io,mainB);
        int[] successes={0},receipts={0};
        a.login("first","fixture",true,true,(ok,msg,p,file)->{receipts[0]++;if(ok)successes[0]++;});
        io.run();mainA.run();io.run(); // real accepted durable login; final UI receipt queued
        assertEquals(1,mainA.q.size());assertTrue(sessions.active().signedIn());assertEquals(0,receipts[0]);
        File saved=new File(root,"hiwear/session-v1");
        assertTrue(saved.isFile());assertTrue(reopened(root).signedIn());
        b.logout((ok,msg,p,file)->assertFalse(ok));io.run();mainB.run();
        HiwearSessions.Handle afterLogout=sessions.active();
        assertFalse(afterLogout.signedIn());assertFalse(saved.exists());assertFalse(reopened(root).signedIn());
        mainA.run(); // B misleading success formerly occurred here
        assertEquals("retired login must not report success",0,successes[0]);assertEquals(1,receipts[0]);
        assertSame(afterLogout,sessions.active());assertFalse(saved.exists());
        disk.run();assertFalse(reopened(root).signedIn());
    }

    @Test public void replacementOnAnotherScreenBeforeFinalReceiptCannotReportOldSuccess() throws Exception {
        File root=dir.newFolder("shared-replace");Pump disk=new Pump(),io=new Pump(),mainA=new Pump(),mainB=new Pump();
        HiwearSessions sessions=new HiwearSessions(new HiwearCredentialFile(root,disk));
        OkHttpClient fake=sharedFixture(sessions);
        HiwearForeground a=screen(sessions,fake,root,io,mainA),b=screen(sessions,fake,root,io,mainB);
        int[] oldSuccess={0},oldReceipts={0},newSuccess={0};
        a.login("first","fixture",true,true,(ok,msg,p,file)->{oldReceipts[0]++;if(ok)oldSuccess[0]++;});
        io.run();mainA.run();io.run();
        assertEquals(1,mainA.q.size());assertEquals("first",reopened(root).displayName());
        b.login("second","fixture",true,false,(ok,msg,p,file)->{assertTrue(ok);newSuccess[0]++;});
        io.run();mainB.run();io.run();mainB.run();
        assertEquals(1,newSuccess[0]);HiwearSessions.Handle current=sessions.active();
        assertEquals("second",current.displayName());assertEquals("second",reopened(root).displayName());
        mainA.run();
        assertEquals(0,oldSuccess[0]);assertEquals(1,oldReceipts[0]);
        assertSame(current,sessions.active());assertEquals("second",reopened(root).displayName());
        disk.run();assertEquals("second",reopened(root).displayName());
    }

    @Test public void sameScreenReplacementBeforeFinalReceiptCannotDeliverToPreviousObserver() throws Exception {
        File root=dir.newFolder("same-replace");Pump disk=new Pump(),io=new Pump(),main=new Pump();
        HiwearSessions sessions=new HiwearSessions(new HiwearCredentialFile(root,disk));
        OkHttpClient fake=sharedFixture(sessions);
        HiwearForeground a=screen(sessions,fake,root,io,main);
        int[] oldCalls={0},newSuccess={0};
        a.login("first","fixture",true,true,(ok,msg,p,file)->oldCalls[0]++);
        io.run();main.run();io.run();
        assertEquals(1,main.q.size());assertEquals("first",reopened(root).displayName());
        a.login("second","fixture",true,false,(ok,msg,p,file)->{assertTrue(ok);newSuccess[0]++;});
        io.run();main.run();io.run();main.run();
        assertEquals(0,oldCalls[0]);assertEquals(1,newSuccess[0]);
        assertEquals("second",sessions.active().displayName());assertEquals("second",reopened(root).displayName());
        disk.run();assertEquals("second",reopened(root).displayName());
    }

    @Test public void oldLogoutReceiptCannotDescribeNewAccountAsLoggedOut() throws Exception {
        File root=dir.newFolder("logout-then-login");Pump disk=new Pump(),io=new Pump(),mainA=new Pump(),mainB=new Pump();
        HiwearSessions sessions=new HiwearSessions(new HiwearCredentialFile(root,disk));
        OkHttpClient fake=sharedFixture(sessions);
        HiwearForeground a=screen(sessions,fake,root,io,mainA),b=screen(sessions,fake,root,io,mainB);
        int[] newSuccess={0};java.util.List<String> logoutMessages=new java.util.ArrayList<>();
        a.login("first","fixture",true,true,(ok,msg,p,file)->assertTrue(ok));
        io.run();mainA.run();io.run();mainA.run();assertEquals("first",reopened(root).displayName());
        a.logout((ok,msg,p,file)->{assertFalse(ok);logoutMessages.add(msg);});
        io.run();assertEquals(1,mainA.q.size());assertFalse(reopened(root).signedIn());
        b.login("second","fixture",true,false,(ok,msg,p,file)->{assertTrue(ok);newSuccess[0]++;});
        io.run();mainB.run();io.run();mainB.run();
        HiwearSessions.Handle current=sessions.active();assertEquals("second",current.displayName());
        assertEquals(1,newSuccess[0]);assertEquals("second",reopened(root).displayName());
        mainA.run();
        assertEquals(1,logoutMessages.size());
        assertEquals("HiWear 登录状态已变更",logoutMessages.get(0));
        assertSame(current,sessions.active());assertTrue(current.signedIn());assertEquals("second",reopened(root).displayName());
        disk.run();assertEquals("second",reopened(root).displayName());
    }

    private static HiwearForeground screen(HiwearSessions s,OkHttpClient fake,File root,Pump io,Pump main) {
        return new HiwearForeground(s,new HiwearAccountClient(fake),new HiwearAttachmentTransfer(fake),root,io,main);
    }
    private static HiwearSessions.Handle reopened(File root) {
        return new HiwearSessions(new HiwearCredentialFile(root,new Pump())).active();
    }
    private static OkHttpClient sharedFixture(HiwearSessions sessions) {
        return new OkHttpClient.Builder().addInterceptor(c->{
            try {
                okio.Buffer body=new okio.Buffer();c.request().body().writeTo(body);
                org.json.JSONObject req=new org.json.JSONObject(body.readUtf8());
                org.json.JSONObject reply=new org.json.JSONObject().put("result",true);
                if("login".equals(req.getString("method"))) {
                    String alias=req.getJSONObject("params").getString("loginname");
                    sessions.active().saveFromResponse(HiwearSessions.ORIGIN,HiwearSessionsTest.jar(true));
                    reply.put("user",new org.json.JSONObject().put("username",alias));
                }
                return HiwearTransferTest.res(c.request(),200,"application/json",reply.toString().getBytes(java.nio.charset.StandardCharsets.UTF_8),null);
            }catch(org.json.JSONException unexpected){throw new AssertionError(unexpected);}
        }).build();
    }
    private static OkHttpClient confirmed(HiwearSessions s) {
        return new OkHttpClient.Builder().addInterceptor(c->{
            s.active().saveFromResponse(HiwearSessions.ORIGIN,HiwearSessionsTest.jar(true));
            return HiwearTransferTest.res(c.request(),200,"application/json","{\"result\":true,\"user\":{\"username\":\"fixture\"}}".getBytes(java.nio.charset.StandardCharsets.UTF_8),null);
        }).build();
    }
    private static void signIn(HiwearSessions sessions, String name) {
        HiwearSessions.Handle handle = sessions.begin(name, false, false);
        handle.saveFromResponse(HiwearSessions.ORIGIN, HiwearSessionsTest.jar(false));
        assertTrue(handle.stageConfirmation(name));
        assertTrue(handle.acceptConfirmation());
    }

    @Test public void interactionRejectsReusedNameAndCancelledReceipt() {
        HiwearSessions sessions = new HiwearSessions(new HiwearSessionsTest.Mem());
        Pump io = new Pump(), main = new Pump();
        int[] calls = {0}, delivered = {0};
        signIn(sessions, "alpha");
        OkHttpClient transport = new OkHttpClient.Builder().addInterceptor(chain -> {
            calls[0]++;
            okio.Buffer bytes = new okio.Buffer();
            chain.request().body().writeTo(bytes);
            String request = bytes.readUtf8();
            String json = "{\"result\":true,\"username\":\"alpha\"}";
            if (request.contains("getThread")) {
                signIn(sessions, "beta");
                signIn(sessions, "alpha");
                json = "{\"result\":true,\"posts\":[{\"id\":9,\"position\":2,\"authorName\":\"Qcumber100\","
                        + "\"content\":\"【公告】测试\\n公告编号：X\",\"isLiked\":false,\"canLike\":true}]}";
            } else assertTrue(request.contains("getUserInfo"));
            return HiwearTransferTest.res(chain.request(), 200, "application/json",
                    json.getBytes(java.nio.charset.StandardCharsets.UTF_8), null);
        }).build();
        HiwearForeground screen = new HiwearForeground(sessions, new HiwearAccountClient(transport),
                new HiwearAttachmentTransfer(transport), dir.getRoot(), io, main);
        HiwearAttachmentCatalog.Notice notice = new HiwearAttachmentCatalog.Notice(6087,9,2,"Qcumber100","X");
        HiwearForeground.Result rejected = (ok,msg,providers,file) -> {
            assertFalse(ok);
            assertFalse(msg.contains("alpha"));
            delivered[0]++;
        };
        screen.interact(notice, HiwearAccountClient.Action.LIKE, rejected);
        io.run(); main.run();
        assertEquals("no mutation after A-B-A", 1, calls[0]);
        screen.interact(null, HiwearAccountClient.Action.PROFILE, rejected);
        io.run();
        signIn(sessions, "beta");
        signIn(sessions, "alpha");
        main.run();
        assertEquals(2, delivered[0]);
        screen.interact(null, HiwearAccountClient.Action.PROFILE, (ok,msg,p,f) -> fail("detached"));
        io.run(); screen.detach(); main.run();
        assertEquals(3, calls[0]);
    }

    @Test public void confirmedReactionUpdatesDetailAndOnlyCurrentAccountList() throws Exception {
        HiwearSessions sessions = new HiwearSessions(new HiwearSessionsTest.Mem());
        signIn(sessions, "alpha");
        Pump io = new Pump(), main = new Pump();
        OkHttpClient transport = new OkHttpClient.Builder().addInterceptor(chain -> {
            okio.Buffer bytes = new okio.Buffer();
            chain.request().body().writeTo(bytes);
            String request = bytes.readUtf8();
            String json = request.contains("getThread")
                    ? "{\"result\":true,\"posts\":[{\"id\":9,\"position\":2,\"authorName\":\"Qcumber100\","
                    + "\"content\":\"【公告】测试\\n正文\\n公告编号：X\",\"isLiked\":false,\"canLike\":true}]}"
                    : "{\"result\":true,\"isLiked\":true,\"likeCount\":7}";
            return HiwearTransferTest.res(chain.request(),200,"application/json",
                    json.getBytes(java.nio.charset.StandardCharsets.UTF_8),null);
        }).build();
        HiwearForeground screen = new HiwearForeground(sessions, new HiwearAccountClient(transport),
                new HiwearAttachmentTransfer(transport), dir.getRoot(), io, main);
        com.RobinNotBad.BiliClient.model.HiwearAnnouncement item =
                com.RobinNotBad.BiliClient.util.HiwearAnnouncementParser.parse(6087, "",
                        "【公告】测试\n正文\n公告编号：X", 1);
        item.postId = 9;
        item.floor = 2;
        item.authorName = "Qcumber100";
        java.lang.reflect.Field shared = HiwearPrivateStore.class.getDeclaredField("shared");
        shared.setAccessible(true);
        Object previous = shared.get(null);
        try {
            shared.set(null, sessions);
            screen.react(item,true,(ok,msg,p,f) -> assertTrue(ok));
            io.run();
            assertNull(HiwearPrivateStore.reaction(9));
            main.run();
            assertEquals(7,item.likes);
            assertEquals(Boolean.TRUE, HiwearPrivateStore.reaction(9));
            assertEquals(7,HiwearPrivateStore.count(9,0));
            signIn(sessions,"beta");
            signIn(sessions,"alpha");
            assertNull(HiwearPrivateStore.reaction(9));
            assertEquals(0,HiwearPrivateStore.count(9,0));
        } finally { shared.set(null,previous); }
    }
}
