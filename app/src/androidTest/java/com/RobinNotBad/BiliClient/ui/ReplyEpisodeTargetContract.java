package com.RobinNotBad.BiliClient.ui;

import static org.junit.Assert.*;

import android.app.Instrumentation;
import android.content.Context;
import android.content.Intent;
import android.graphics.Rect;
import android.os.SystemClock;
import android.view.View;
import android.widget.FrameLayout;
import androidx.recyclerview.widget.RecyclerView;
import androidx.test.core.app.ActivityScenario;
import androidx.test.platform.app.InstrumentationRegistry;
import androidx.test.runner.intent.IntentCallback;
import androidx.test.runner.intent.IntentMonitor;
import androidx.test.runner.intent.IntentMonitorRegistry;
import androidx.test.uiautomator.By;
import androidx.test.uiautomator.UiDevice;
import androidx.test.uiautomator.UiObject2;
import androidx.test.uiautomator.Until;

import com.RobinNotBad.BiliClient.R;
import com.RobinNotBad.BiliClient.activity.reply.ReplyFragment;
import com.RobinNotBad.BiliClient.activity.reply.WriteReplyActivity;
import com.RobinNotBad.BiliClient.activity.settings.SettingRepliesActivity;
import com.RobinNotBad.BiliClient.api.ReplyApi;
import com.RobinNotBad.BiliClient.util.NetWorkUtil;
import com.RobinNotBad.BiliClient.util.SharedPreferencesUtil;

import java.io.IOException;
import java.lang.reflect.Field;
import java.util.concurrent.BlockingQueue;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.LinkedBlockingQueue;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;
import okhttp3.MediaType;
import okhttp3.OkHttpClient;
import okhttp3.Protocol;
import okhttp3.Request;
import okhttp3.Response;
import okhttp3.ResponseBody;

/** Exercise the same fragment transition as VideoInfoActivity.setCurrentAid. Never launch a writer or send a reply. */
final class ReplyEpisodeTargetContract {
    private static final long FIRST = 70009101, SECOND = 70009102;

    static void run() throws Exception {
        Instrumentation inst = InstrumentationRegistry.getInstrumentation();
        Context ctx = inst.getTargetContext();
        assertEquals("signed-out synthetic profile only", 0L, SharedPreferencesUtil.getSharedPreferences().getLong("mid",0));
        UiDevice device = UiDevice.getInstance(inst);
        CountDownLatch secondRequest = new CountDownLatch(1), allowSecondPage = new CountDownLatch(1);
        AtomicInteger writes = new AtomicInteger();
        Field field = NetWorkUtil.class.getDeclaredField("INSTANCE");
        field.setAccessible(true);
        @SuppressWarnings("unchecked")
        AtomicReference<OkHttpClient> clients = (AtomicReference<OkHttpClient>)field.get(null);
        OkHttpClient fixture = new OkHttpClient.Builder().addInterceptor(chain -> {
            Request r = chain.request();
            String path = r.url().encodedPath(), oid = r.url().queryParameter("oid");
            int status = 404;
            String body = "{\"code\":-404}";
            if (!"GET".equals(r.method())) writes.incrementAndGet();
            else if ("api.bilibili.com".equals(r.url().host())) {
                if ("/x/web-interface/nav".equals(path)) {
                    String img = "https://fixture.invalid/00000000000000000000000000000000.png";
                    body = "{\"code\":0,\"data\":{\"wbi_img\":{\"img_url\":\"" + img + "\",\"sub_url\":\"" + img + "\"}}}";
                    status = 200;
                } else if (Long.toString(FIRST).equals(oid) || Long.toString(SECOND).equals(oid)) {
                    if ("/x/v2/reply/count".equals(path)) {
                        status = 200; body = "{\"code\":0,\"data\":{\"count\":1}}";
                    } else if ("/x/v2/reply/main".equals(path) || "/x/v2/reply/wbi/main".equals(path)
                            || ("/x/v2/reply".equals(path) && r.url().queryParameter("root") == null)) {
                        if (Long.toString(SECOND).equals(oid)) {
                            secondRequest.countDown();
                            try {
                                if (!allowSecondPage.await(8,TimeUnit.SECONDS)) throw new IOException("held page timed out");
                            } catch (InterruptedException e) { Thread.currentThread().interrupt(); throw new IOException(e); }
                        }
                        status = 200;
                        if ("/x/v2/reply".equals(path)) {
                            //主评论区走旧版分页接口；page.num*size>=count 判为末页
                            body = "{\"code\":0,\"data\":{\"page\":{\"num\":1,\"size\":20,\"count\":1},"
                                    + "\"top_replies\":[],\"replies\":[{\"rpid\":" + oid + ",\"oid\":" + oid
                                    + ",\"content\":{\"message\":\"episode fixture\"}}]}}";
                        } else {
                            body = "{\"code\":0,\"data\":{\"cursor\":{\"is_begin\":true,\"is_end\":true,\"all_count\":1},"
                                    + "\"replies\":[{\"rpid\":" + oid + ",\"oid\":" + oid
                                    + ",\"content\":{\"message\":\"episode fixture\"}}]}}";
                        }
                    }
                }
            }
            return new Response.Builder().request(r).code(status).message("isolated fixture").protocol(Protocol.HTTP_1_1)
                    .body(ResponseBody.create(MediaType.parse("application/json"),body)).build();
        }).build();
        BlockingQueue<Intent> launches = new LinkedBlockingQueue<>();
        IntentMonitor intents = IntentMonitorRegistry.getInstance();
        IntentCallback callback = i -> {
            if (i.getComponent()!=null && WriteReplyActivity.class.getName().equals(i.getComponent().getClassName()))
                launches.add(new Intent(i));
        };
        // Class-name blocking monitor is available since API 1; the AndroidX callback observes
        // the real Intent before the platform blocker stops the writer Activity from opening.
        Instrumentation.ActivityMonitor blocker = inst.addMonitor(WriteReplyActivity.class.getName(),
                new Instrumentation.ActivityResult(0,null), true);
        OkHttpClient original = clients.getAndSet(fixture);
        AtomicReference<ReplyFragment> f = new AtomicReference<>();
        try {
            inst.runOnMainSync(() -> intents.addIntentCallback(callback));
            try (ActivityScenario<SettingRepliesActivity> screen =
                         ActivityScenario.launch(new Intent(ctx,SettingRepliesActivity.class))) {
                screen.onActivity(a -> {
                    FrameLayout host = new FrameLayout(a);
                    host.setId(View.generateViewId()); a.setContentView(host);
                    f.set(ReplyFragment.newInstance(FIRST, ReplyApi.REPLY_TYPE_VIDEO,1,-1,0));
                    a.getSupportFragmentManager().beginTransaction().add(host.getId(),f.get()).commitNow();
                });
                Rect oldButton = tapAndCheckWriter(device,ctx.getPackageName(),launches,FIRST);
                screen.onActivity(a -> f.get().refresh(SECOND));
                assertTrue("new episode request starts",secondRequest.await(8,TimeUnit.SECONDS));
                // Collect both observations before asserting so the old build diagnoses the wrong OID itself.
                AtomicBoolean staleEntry = new AtomicBoolean();
                screen.onActivity(a -> {
                    View old = f.get().requireView().findViewById(R.id.write_reply);
                    staleEntry.set(old != null && old.isShown() && old.isEnabled());
                });
                // A stale view may still receive touches despite reporting an unexpected visibility.
                // Tap the actual old surface while B is deliberately in flight; the monitor prevents writes.
                assertTrue(device.click(oldButton.centerX(),oldButton.centerY()));
                inst.waitForIdleSync();
                Intent duringSwitch = launches.poll(400,TimeUnit.MILLISECONDS);
                allowSecondPage.countDown();
                AtomicBoolean bound = new AtomicBoolean();
                long until = SystemClock.elapsedRealtime()+8000;
                do {
                    screen.onActivity(a -> {
                        ReplyFragment fragment = f.get();
                        RecyclerView list = fragment.requireView().findViewById(R.id.recyclerView);
                        bound.set(!fragment.isRefreshing() && list.getAdapter()!=null && list.getAdapter().getItemCount()>=2);
                    });
                    if (!bound.get()) SystemClock.sleep(30);
                } while (!bound.get() && SystemClock.elapsedRealtime()<until);
                assertTrue("second episode completed with a real root plus the header",bound.get());
                tapAndCheckWriter(device,ctx.getPackageName(),launches,SECOND);
                assertNull("old coordinates may not open the previous writer while B loads",duringSwitch);
                assertFalse("old writer unavailable while next episode is loading",staleEntry.get());
                // The AndroidX callback enqueues the Intent before Instrumentation
                // increments the blocking monitor on the same main-thread launch.
                inst.waitForIdleSync();
                assertTrue(launches.isEmpty());
                assertEquals("both launches blocked before editor",2,blocker.getHits());
                assertEquals("no account writes",0,writes.get());
            }
        } finally {
            allowSecondPage.countDown();
            try { inst.runOnMainSync(() -> intents.removeIntentCallback(callback)); }
            finally { inst.removeMonitor(blocker); clients.set(original); }
        }
    }

    private static Rect tapAndCheckWriter(UiDevice device,String pkg,BlockingQueue<Intent> launches,long oid) throws Exception {
        UiObject2 write = device.wait(Until.findObject(By.res(pkg,"write_reply").text("写评论")),8000);
        assertNotNull("visible write-comment entry",write);
        Rect b = write.getVisibleBounds(); assertFalse(b.isEmpty());
        assertTrue(device.click(b.centerX(),b.centerY()));
        Intent next = launches.poll(5,TimeUnit.SECONDS);
        assertNotNull("tap should reach the real writer Intent",next);
        assertEquals("writer must belong to the selected episode",oid,next.getLongExtra("oid",-1));
        assertEquals(0L,next.getLongExtra("rpid",-1));
        assertEquals(0L,next.getLongExtra("parent",-1));
        assertEquals(ReplyApi.REPLY_TYPE_VIDEO,next.getIntExtra("replyType",-1));
        return b;
    }
}
