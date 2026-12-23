package com.RobinNotBad.BiliClient.ui;

import static org.junit.Assert.*;

import android.app.Instrumentation;
import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;
import android.graphics.Rect;
import android.graphics.Point;
import android.view.View;
import android.view.ViewConfiguration;
import android.view.accessibility.AccessibilityNodeInfo;
import android.widget.FrameLayout;
import android.widget.TextView;
import androidx.recyclerview.widget.LinearLayoutManager;
import androidx.recyclerview.widget.RecyclerView;
import androidx.test.core.app.ActivityScenario;
import androidx.test.platform.app.InstrumentationRegistry;
import androidx.test.uiautomator.By;
import androidx.test.uiautomator.UiDevice;
import androidx.test.uiautomator.UiObject2;
import androidx.test.uiautomator.Until;

import com.RobinNotBad.BiliClient.R;
import com.RobinNotBad.BiliClient.activity.reply.ReplyFragment;
import com.RobinNotBad.BiliClient.activity.settings.SettingRepliesActivity;
import com.RobinNotBad.BiliClient.util.NetWorkUtil;
import com.RobinNotBad.BiliClient.util.SharedPreferencesUtil;

import java.lang.reflect.Field;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;
import org.json.JSONException;
import org.json.JSONObject;
import okhttp3.MediaType;
import okhttp3.OkHttpClient;
import okhttp3.Protocol;
import okhttp3.Request;
import okhttp3.Response;
import okhttp3.ResponseBody;

/** Synthetic guest data and actual comment fragment/header. No request may leave this process. */
final class ReplyLoadedCountContract {
    private static final long OID = 7000224;
    private static String row(int id, String children) {
        // One long but ordinary root makes a finger scroll meaningful even on the taller phone.
        // These are lines of the same message, never synthetic extra replies in the tally.
        StringBuilder message = new StringBuilder("fixture ").append(id);
        if (id == 11) for (int line = 1; line <= 26; line++) message.append("\\nfixture line ").append(line);
        return "{\"rpid\":" + id + ",\"content\":{\"message\":\"" + message + "\"},"
                + "\"rcount\":99,\"replies\":[" + children + "]}";
    }
    private static String page(boolean second, boolean newSort, String total) {
        String first = row(11, row(12,"") + "," + row(13,""));
        return "{\"code\":0,\"data\":{\"cursor\":{" + total + "\"is_begin\":" + !second
                + ",\"is_end\":" + (second || newSort)
                + ",\"pagination_reply\":{\"next_offset\":\"" + (second || newSort ? "" : "next224")
                + "\"}},\"top_replies\":[" + (!second && !newSort ? first : "") + "],\"replies\":["
                + (newSort ? row(31,"") : second ? row(11,row(14,"")) + "," + row(21,row(22,"")) : first)
                + "]}}";
    }
    static void run() throws Exception {
        Instrumentation inst = InstrumentationRegistry.getInstrumentation();
        Context ctx = inst.getTargetContext();
        UiDevice device = UiDevice.getInstance(inst);
        String pkg = ctx.getPackageName();
        SharedPreferences prefs = SharedPreferencesUtil.getSharedPreferences();
        assertEquals("isolated guest only", 0L, prefs.getLong("mid", 0));
        AtomicInteger firstReads = new AtomicInteger(), secondReads = new AtomicInteger(), writes = new AtomicInteger();
        AtomicInteger unexpectedCursor = new AtomicInteger();
        CountDownLatch secondServed = new CountDownLatch(1);
        Field field = NetWorkUtil.class.getDeclaredField("INSTANCE");
        field.setAccessible(true);
        @SuppressWarnings("unchecked")
        AtomicReference<OkHttpClient> clients = (AtomicReference<OkHttpClient>) field.get(null);
        OkHttpClient fixture = new OkHttpClient.Builder().addInterceptor(chain -> {
            Request r = chain.request();
            String path = r.url().encodedPath(), body = "{\"code\":-404}";
            boolean servingSecond = false;
            int code = 404;
            if (!"GET".equals(r.method())) writes.incrementAndGet();
            else if ("api.bilibili.com".equals(r.url().host())) {
                if ("/x/web-interface/nav".equals(path)) {
                    String image = "https://fixture.invalid/00000000000000000000000000000000.png";
                    body = "{\"code\":0,\"data\":{\"wbi_img\":{\"img_url\":\"" + image + "\",\"sub_url\":\"" + image + "\"}}}";
                    code = 200;
                } else if (("/x/v2/reply/main".equals(path) || "/x/v2/reply/wbi/main".equals(path))
                        && (Long.toString(OID).equals(r.url().queryParameter("oid"))
                        || Long.toString(OID + 1).equals(r.url().queryParameter("oid"))
                        || Long.toString(OID + 2).equals(r.url().queryParameter("oid")))) {
                    String cursor = r.url().queryParameter("pagination_str");
                    String offset = null;
                    try { if (cursor != null) offset = new JSONObject(cursor).getString("offset"); }
                    catch (JSONException ignored) { /* never accept a malformed fixture request */ }
                    String id = r.url().queryParameter("oid");
                    boolean second = "next224".equals(offset) && Long.toString(OID).equals(id)
                            && "3".equals(r.url().queryParameter("mode")) && "1".equals(r.url().queryParameter("type"));
                    if (!second && !"".equals(offset)) {
                        unexpectedCursor.incrementAndGet();
                        throw new java.io.IOException("unexpected synthetic reply cursor");
                    }
                    (second ? secondReads : firstReads).incrementAndGet();
                    servingSecond = second;
                    String total = Long.toString(OID + 1).equals(id) ? ""
                            : Long.toString(OID + 2).equals(id) ? "\"all_count\":0," : "\"all_count\":104,";
                    body = page(second, "2".equals(r.url().queryParameter("mode")), total);
                    code = 200;
                } else if ("/x/v2/reply/count".equals(path)) {
                    body = "{\"code\":0,\"data\":null}"; code = 200;
                }
            }
            Response response = new Response.Builder().request(r).protocol(Protocol.HTTP_1_1).code(code)
                    .message("local fixture").body(ResponseBody.create(MediaType.parse("application/json"), body)).build();
            if (servingSecond) secondServed.countDown();
            return response;
        }).build();
        OkHttpClient original = clients.getAndSet(fixture);
        AtomicReference<ReplyFragment> fragment = new AtomicReference<>();
        try {
            try (ActivityScenario<SettingRepliesActivity> screen = ActivityScenario.launch(new Intent(ctx, SettingRepliesActivity.class))) {
                screen.onActivity(activity -> {
                    FrameLayout host = new FrameLayout(activity);
                    host.setId(android.view.View.generateViewId());
                    activity.setContentView(host);
                    ReplyFragment f = ReplyFragment.newInstance(OID, 1, 104, -1, -1);
                    fragment.set(f);
                    activity.getSupportFragmentManager().beginTransaction().add(host.getId(), f).commitNow();
                });
                count(device,pkg,"共104条评论");
                assertEquals(1,firstReads.get()); assertEquals(0,secondReads.get());
                // Only an actual touch scroll may drive the production load-more listener.
                for (int n = 0; n < 6 && secondReads.get() == 0; n++) {
                    swipeForward(inst,device,fragment.get());
                    if (secondServed.await(300,TimeUnit.MILLISECONDS)) break;
                }
                assertTrue("user scroll did not serve the expected cursor",secondServed.await(3,TimeUnit.SECONDS));
                assertEquals("exactly one next-page read",1,secondReads.get());
                assertEquals("no refresh or scan",1,firstReads.get());
                // Prove a new rendered row, not just a successful HTTP response / changed counter.
                for (int n=0; ; n++) {
                    assertNormalReads(firstReads.get(),secondReads.get());
                    device.waitForIdle(1000);
                    if (newReplyVisible(inst, fragment.get())) break;
                    assertTrue("new reply was not reachable by touch",n<16);
                    swipeForward(inst,device,fragment.get());
                }
                // The count is a RecyclerView row at position zero, not a fixed toolbar.
                returnToHeader(inst,device,fragment.get(),firstReads,secondReads);
                assertScrolledCount(inst, fragment.get(), "共104条评论");
                assertEquals("returning to header must not trigger a refresh",1,firstReads.get());
                assertEquals("must not load another page",1,secondReads.get());
                System.out.println("REPLY_PAGING_WITNESS gesture=touch newRow=21 header=normal page1=1 page2=1");
                screen.onActivity(activity -> fragment.get().requireView().findViewById(R.id.sort).performClick());
                count(device,pkg,"共104条评论");
                assertEquals("no scan on sort change",1,secondReads.get());
                screen.onActivity(activity -> fragment.get().refresh(OID + 1));
                count(device,pkg,"共0条评论");
                screen.onActivity(activity -> fragment.get().refresh(OID + 2));
                count(device,pkg,"共0条评论");
                assertEquals("no extra first pages",4,firstReads.get());
                assertEquals("no extra second pages",1,secondReads.get());
                assertEquals("no unexpected paging cursor",0,unexpectedCursor.get());
                assertEquals("no account write",0,writes.get());
            }
        } finally {
            clients.set(original);
        }
    }
    // Read geometry only; never drive the RecyclerView or its load callback directly. Wear can
    // omit this container ID from its accessibility tree even while its children are visible.
    private static Rect visible(View view) {
        Rect r = new Rect();
        if (view == null || !view.isShown() || !view.getLocalVisibleRect(r)) return new Rect();
        int[] xy = new int[2]; view.getLocationOnScreen(xy); r.offset(xy[0],xy[1]); return r;
    }
    // Wear can omit a visible TextView from the accessibility tree. Inspect only
    // attached list children, never the backing data or an off-screen view holder.
    private static boolean newReplyVisible(Instrumentation inst, ReplyFragment fragment) {
        boolean[] found = {false};
        inst.runOnMainSync(() -> {
            RecyclerView rv = fragment.recyclerView;
            if (rv == null || !rv.hasWindowFocus()) return;
            Rect viewport = visible(rv);
            for (int i = 0; i < rv.getChildCount(); i++) {
                TextView message = rv.getChildAt(i).findViewById(R.id.replyText);
                if (message == null || !"fixture 21".contentEquals(message.getText())) continue;
                Rect text = visible(message);
                if (text.intersect(viewport) && text.height() >= message.getLineHeight()
                        && text.width() >= message.getPaint().measureText("fixture 21")) {
                    found[0] = true;
                    return;
                }
            }
        });
        return found[0];
    }

    private static void swipeForward(Instrumentation inst,UiDevice device,ReplyFragment fragment) {
        Rect r = new Rect();
        inst.runOnMainSync(() -> {
            RecyclerView rv = fragment.recyclerView;
            if (rv != null && rv.hasWindowFocus()) r.set(visible(rv));
        });
        assertFalse("comment list is not visible or focused",r.isEmpty());
        assertTrue("forward swipe not injected",device.swipe(r.centerX(),r.bottom-r.height()/4,
                r.centerX(),r.top+r.height()/4,26));
    }
    private static void assertNormalReads(int first,int second) {
        assertEquals("scrolling comments must never pull-to-refresh the fixture",1,first);
        assertEquals("only one next-page request",1,second);
    }
    // Wear's UiAutomator tree can omit a recycled row even at the top. Read a
    // fresh accessibility node from the attached header, not the adapter model.
    private static void assertScrolledCount(Instrumentation inst, ReplyFragment fragment, String expected) {
        inst.waitForIdleSync();
        inst.runOnMainSync(() -> {
            RecyclerView list = fragment.recyclerView;
            assertTrue("focused comment list", list != null && list.hasWindowFocus());
            View header = list.getLayoutManager().findViewByPosition(0);
            assertNotNull("attached header", header);
            TextView label = header.findViewById(R.id.count_label);
            assertNotNull("count label", label);
            Rect bounds = visible(label);
            assertTrue("count within list", bounds.intersect(visible(list)));
            assertEquals("full label height", label.getHeight(), bounds.height());
            assertEquals(expected, label.getText().toString());
            assertFalse(label.isClickable());
            AccessibilityNodeInfo node = label.createAccessibilityNodeInfo();
            try {
                assertTrue("accessible count", node.isVisibleToUser() && !node.isClickable());
                assertEquals(expected, node.getText().toString());
            } finally {
                node.recycle();
            }
        });
    }

    private static void returnToHeader(Instrumentation inst,UiDevice device,ReplyFragment fragment,
                                       AtomicInteger first,AtomicInteger second) {
        // A half-screen reverse fling may overshoot the top and trigger a refresh. Return gently
        // by real touch, retiring each gesture before
        // the next. Read item 0's geometry; verify the view and its accessibility node separately.
        for (int n=0; n<=80; n++) {
            assertNormalReads(first.get(),second.get());
            Rect list = new Rect();
            boolean[] reached = {false};
            int[] travel = {0};
            inst.runOnMainSync(() -> {
                RecyclerView rv = fragment.recyclerView;
                if (rv == null || !rv.hasWindowFocus()) return;
                list.set(visible(rv));
                if (list.isEmpty()) return;
                LinearLayoutManager lm = (LinearLayoutManager)rv.getLayoutManager();
                if (lm == null) return;
                View header = lm.findViewByPosition(0);
                if (header != null) {
                    View label = header.findViewById(R.id.count_label);
                    Rect text = visible(label);
                    // At the round display's top edge even several lines can be clipped.
                    // Return to the same top position as the initial accessible header.
                    if (!rv.canScrollVertically(-1) && text.intersect(list)
                            && text.height() == label.getHeight() && text.width() > 0) {
                        reached[0]=true; return;
                    }
                }
                if (!rv.canScrollVertically(-1)) return;
                // <64dp AndroidX threshold on these API26+ profiles, even if ALL remaining
                // motion reaches the top. Also cap to visible height / real remaining pixels.
                int distance = Math.min(Math.round(32*rv.getResources().getDisplayMetrics().density),list.height()/3);
                if (header != null) distance = Math.min(distance,Math.max(0,rv.getPaddingTop()-lm.getDecoratedTop(header))
                        + ViewConfiguration.get(rv.getContext()).getScaledTouchSlop()
                        + Math.round(3 * rv.getResources().getDisplayMetrics().density));
                travel[0]=distance;
            });
            assertFalse("comment list is not visible or focused",list.isEmpty());
            if (reached[0]) { assertNormalReads(first.get(),second.get()); return; }
            assertTrue("visible count was not reachable by bounded return gestures",n<80 && travel[0]>0);
            int x=list.centerX(), y=list.centerY()-travel[0]/2;
            Point start=new Point(x,y), end=new Point(x,y+travel[0]);
            // Repeated final coordinate keeps real touch stationary for ~140 ms before UP;
            // releasing continuously moving input can fling into the refresh boundary.
            assertTrue("short return drag not injected",device.swipe(new Point[]{start,end,end},28));
        }
    }
    private static UiObject2 count(UiDevice device,String pkg,String expected) {
        UiObject2 label = exactText(device,pkg,"count_label",expected,8000);
        assertFalse("normal header is not a clickable explanation",label.isClickable());
        return label;
    }

    private static UiObject2 exactText(UiDevice device,String pkg,String id,String expected,long timeout) {
        UiObject2 match = device.wait(Until.findObject(By.res(pkg,id).text(expected)),timeout);
        if (match == null) {
            UiObject2 current = device.findObject(By.res(pkg,id));
            fail("Expected " + id + " <" + expected + ">; observed <"
                    + (current == null ? "not visible" : current.getText()) + ">");
        }
        return match;
    }
}
