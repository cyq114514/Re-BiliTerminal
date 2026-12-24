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
import android.os.SystemClock;
import android.text.Layout;
import android.text.Spanned;
import android.text.style.ClickableSpan;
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
import com.RobinNotBad.BiliClient.activity.DialogActivity;
import com.RobinNotBad.BiliClient.activity.reply.ReplyFragment;
import com.RobinNotBad.BiliClient.activity.settings.SettingRepliesActivity;
import com.RobinNotBad.BiliClient.util.NetWorkUtil;
import com.RobinNotBad.BiliClient.util.SharedPreferencesUtil;

import java.io.File;
import java.io.PrintWriter;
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

/** Synthetic guest data, actual comment fragment/header/dialog. No request may leave this process. */
final class ReplyLoadedCountContract {
    private static final long OID = 7000224;
    private static final String KEY = SharedPreferencesUtil.FOLDED_REPLY_HINT;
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
    /** Legacy /x/v2/reply?pn= fixture: complete list with top_replies + folded comments, page.count total. */
    private static String legacyPage(int pn, boolean newSort, String id) {
        String first = row(11, row(12,"") + "," + row(13,""));
        boolean second = pn >= 2;
        String replies, top;
        if (newSort) { replies = row(31,""); top = ""; }
        else if (second) { replies = row(11,row(14,"")) + "," + row(21,row(22,"")); top = ""; }
        else { replies = first; top = first; }
        String count = Long.toString(OID + 1).equals(id) ? null
                : Long.toString(OID + 2).equals(id) ? "0" : "104";
        // 第二页用 num*size>=count 表示末页（旧接口没有 is_end，按 page 计算是否到底）
        int num = pn, size = second && "104".equals(count) ? 52 : 20;
        return "{\"code\":0,\"data\":{\"page\":{\"num\":" + num + ",\"size\":" + size
                + (count == null ? "" : ",\"count\":" + count) + "},"
                + "\"top_replies\":[" + top + "],\"replies\":[" + replies + "]}}";
    }
    static void run() throws Exception {
        Instrumentation inst = InstrumentationRegistry.getInstrumentation();
        Context ctx = inst.getTargetContext();
        UiDevice device = UiDevice.getInstance(inst);
        String pkg = ctx.getPackageName();
        SharedPreferences prefs = SharedPreferencesUtil.getSharedPreferences();
        assertEquals("isolated guest only", 0L, prefs.getLong("mid", 0));
        boolean had = prefs.contains(KEY), before = prefs.getBoolean(KEY, false);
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
                } else if ("/x/v2/reply".equals(path) && r.url().queryParameter("root") == null
                        && (Long.toString(OID).equals(r.url().queryParameter("oid"))
                        || Long.toString(OID + 1).equals(r.url().queryParameter("oid"))
                        || Long.toString(OID + 2).equals(r.url().queryParameter("oid")))) {
                    String id = r.url().queryParameter("oid");
                    int pn;
                    try { pn = Integer.parseInt(r.url().queryParameter("pn")); } catch (Exception e) { pn = 1; }
                    // 主评论区走旧版分页接口：sort=2(时间) 对应旧 sort=0，sort=3(热度) 对应旧 sort=1
                    boolean newSort = "0".equals(r.url().queryParameter("sort"));
                    boolean second = pn >= 2;
                    (second ? secondReads : firstReads).incrementAndGet();
                    servingSecond = second;
                    body = legacyPage(pn, newSort, id);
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
        Instrumentation.ActivityMonitor dialogMonitor = inst.addMonitor(DialogActivity.class.getName(), null, false);
        try {
            assertTrue(prefs.edit().remove(KEY).commit());
            try (ActivityScenario<SettingRepliesActivity> screen = ActivityScenario.launch(new Intent(ctx, SettingRepliesActivity.class))) {
                screen.onActivity(activity -> {
                    FrameLayout host = new FrameLayout(activity);
                    host.setId(android.view.View.generateViewId());
                    activity.setContentView(host);
                    ReplyFragment f = ReplyFragment.newInstance(OID, 1, 104, -1, -1);
                    fragment.set(f);
                    activity.getSupportFragmentManager().beginTransaction().add(host.getId(), f).commitNow();
                });
                UiObject2 label = device.wait(Until.findObject(By.res(pkg,"count_label").text("共104条评论")), 12000);
                assertNotNull("default OFF must leave the normal header", label);
                assertFalse(label.isClickable());
                assertEquals(1,firstReads.get()); assertEquals(0,secondReads.get());
                assertTrue(prefs.edit().putBoolean(KEY, true).commit());
                screen.onActivity(activity -> fragment.get().refresh(OID));
                label = count(device,pkg,"共104条评论","1 条主评论、2 条子回复预览");
                assertEquals(2,firstReads.get()); assertEquals("never scan the next page for statistics",0,secondReads.get());
                assertNull("enabling should not pop up a dialog", dialogMonitor.getLastActivity());
                Rect visible = label.getVisibleBounds(); assertFalse(visible.isEmpty());
                assertTrue(device.click(visible.centerX(),visible.centerY()));
                DialogActivity dialog = (DialogActivity) inst.waitForMonitorWithTimeout(dialogMonitor,5000);
                assertNotNull("tap the displayed counter",dialog);
                try {
                    String originalBody = "共104条评论\n已加载：1 条主评论、2 条子回复预览\n\n"
                            + ctx.getString(R.string.folded_reply_hint_why);
                    exactText(device,pkg,"content",originalBody,5000);
                    tapLink(inst,device,dialog);
                    String why = ctx.getString(R.string.folded_reply_hint_reason);
                    assertTrue("explanation must not infer hidden comments",why.contains("差额不能说明"));
                    exactText(device,pkg,"content",why + "\n\n" + ctx.getString(R.string.folded_reply_hint_back),5000);
                    tapLink(inst,device,dialog);
                    exactText(device,pkg,"content",originalBody,5000);
                    UiObject2 close = device.wait(Until.findObject(By.res(pkg,"close_btn").enabled(true)),5000);
                    assertNotNull("the explanation must have a reachable close action",close);
                    Rect button = close.getVisibleBounds();
                    assertFalse(button.isEmpty());
                    assertTrue(device.click(button.centerX(),button.centerY()));
                } catch (AssertionError failure) {
                    recordFailure(ctx,device,pkg,screen,fragment.get(),firstReads.get(),secondReads.get(),writes.get());
                    inst.runOnMainSync(dialog::finish);
                    throw failure;
                }
                try {
                    // A transition can be idle while the old dialog still owns focus.
                    boolean[] focused = {false};
                    long limit = SystemClock.uptimeMillis() + 5000;
                    do {
                        screen.onActivity(a -> focused[0] = dialog.isDestroyed()
                                && a.hasWindowFocus() && fragment.get().isResumed());
                        if (!focused[0]) SystemClock.sleep(50);
                    } while (!focused[0] && SystemClock.uptimeMillis() < limit);
                    assertTrue("reply host must regain focus after real close",focused[0]);
                    // On API 26 the host may regain focus before the departing dialog's
                    // input window is removed. Let window events settle before ACTION_DOWN.
                    device.waitForIdle(2000);
                    assertEquals("no next-page fetch on dialog return",0,secondReads.get());
                    // Only an actual touch scroll may drive the production load-more listener.
                    for (int n = 0; n < 6 && secondReads.get() == 0; n++) {
                        swipeForward(inst,device,fragment.get());
                        if (secondServed.await(300,TimeUnit.MILLISECONDS)) break;
                    }
                    assertTrue("user scroll did not serve the expected cursor",secondServed.await(3,TimeUnit.SECONDS));
                    assertEquals("exactly one next-page read",1,secondReads.get());
                    assertEquals("no refresh or scan",2,firstReads.get());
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
                    assertScrolledCount(inst, fragment.get(), "共104条评论\n已加载：2 条主评论、4 条子回复预览 · 说明");
                    assertEquals("returning to header must not trigger a refresh",2,firstReads.get());
                    assertEquals("must not load another page",1,secondReads.get());
                    System.out.println("REPLY_PAGING_WITNESS gesture=touch newRow=21 header=2+4 page1=2 page2=1");
                } catch (AssertionError failure) {
                    recordFailure(ctx,device,pkg,screen,fragment.get(),firstReads.get(),secondReads.get(),writes.get());
                    throw failure;
                }
                screen.onActivity(activity -> fragment.get().requireView().findViewById(R.id.sort).performClick());
                count(device,pkg,"共104条评论","1 条主评论、0 条子回复预览");
                assertEquals("no scan on sort change",1,secondReads.get());
                screen.onActivity(activity -> fragment.get().refresh(OID + 1));
                count(device,pkg,"平台未提供总数","1 条主评论、0 条子回复预览");
                screen.onActivity(activity -> fragment.get().refresh(OID + 2));
                count(device,pkg,"共0条评论","1 条主评论、0 条子回复预览");
                assertEquals("no extra first pages",5,firstReads.get());
                assertEquals("no extra second pages",1,secondReads.get());
                assertEquals("no unexpected paging cursor",0,unexpectedCursor.get());
                assertEquals("no account write",0,writes.get());
            }
        } finally {
            inst.removeMonitor(dialogMonitor);
            clients.set(original);
            SharedPreferences.Editor restore = prefs.edit();
            if (had) restore.putBoolean(KEY,before); else restore.remove(KEY);
            restore.commit();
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
        assertEquals("scrolling comments must never pull-to-refresh the fixture",2,first);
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
            assertTrue(label.isClickable());
            AccessibilityNodeInfo node = label.createAccessibilityNodeInfo();
            try {
                assertTrue("accessible count", node.isVisibleToUser() && node.isClickable());
                assertEquals(expected, node.getText().toString());
            } finally {
                node.recycle();
            }
        });
    }

    private static void returnToHeader(Instrumentation inst,UiDevice device,ReplyFragment fragment,
                                       AtomicInteger first,AtomicInteger second) {
        // A half-screen reverse fling may overshoot the top: that is an intentional refresh and
        // correctly starts a NEW count. Return gently by real touch, retiring each gesture before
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
    private static void recordFailure(Context ctx,UiDevice device,String pkg,
                                      ActivityScenario<SettingRepliesActivity> screen,ReplyFragment fragment,
                                      int first,int second,int writes) {
        System.out.println("REPLY_FIXTURE_REQUESTS page1=" + first + " page2=" + second + " writes=" + writes);
        try {
            screen.onActivity(a -> {
                LinearLayoutManager lm = (LinearLayoutManager)fragment.recyclerView.getLayoutManager();
                if (lm != null) System.out.println("REPLY_FIXTURE_VIEW focus=" + a.hasWindowFocus()
                        + " resumed=" + fragment.isResumed() + " first=" + lm.findFirstVisibleItemPosition()
                        + " last=" + lm.findLastVisibleItemPosition() + " items=" + lm.getItemCount());
            });
        } catch (RuntimeException ignored) { /* the window itself may no longer be attached */ }
        try {
            // No device-wide capture if the isolated fixture is not the foreground application.
            File base = ctx.getExternalFilesDir(null);
            if (base == null || !pkg.equals(device.getCurrentPackageName())) return;
            File dir = new File(base,"ui-shots");
            if (!dir.isDirectory() && !dir.mkdirs()) return;
            device.takeScreenshot(new File(dir,"honest-reply-paging-FAILED.png"));
            // Never dump the device window tree or text: only numeric geometry for our own
            // fixed controls. The other window may be a system dialog even on an isolated AVD.
            try (PrintWriter out = new PrintWriter(new File(dir,"honest-reply-paging-FAILED.xml"),"UTF-8")) {
                out.println("<fixture-views>");
                for (String id : new String[]{"recyclerView","count_label","replyText","close_btn"}) {
                    UiObject2 view = device.findObject(By.res(pkg,id));
                    Rect r = view == null ? new Rect() : view.getVisibleBounds();
                    out.println("  <view id=\"" + id + "\" present=\"" + (view != null)
                            + "\" left=\"" + r.left + "\" top=\"" + r.top + "\" right=\"" + r.right
                            + "\" bottom=\"" + r.bottom + "\"/>");
                }
                out.println("</fixture-views>");
            }
        } catch (Exception ignored) { /* diagnostic only; never change the original result */ }
    }
    private static UiObject2 count(UiDevice device,String pkg,String total,String count) {
        UiObject2 label = exactText(device,pkg,"count_label",total + "\n已加载：" + count + " · 说明",8000);
        assertTrue(label.isClickable()); return label;
    }

    // By.textContains in UIAutomator 2.2 uses ^.*….*$ without DOTALL. A correctly displayed
    // multiline label will not match the old selector. Compare the full accessibility value instead.
    private static UiObject2 exactText(UiDevice device,String pkg,String id,String expected,long timeout) {
        UiObject2 match = device.wait(Until.findObject(By.res(pkg,id).text(expected)),timeout);
        if (match == null) {
            UiObject2 current = device.findObject(By.res(pkg,id));
            fail("Expected " + id + " <" + expected + ">; observed <"
                    + (current == null ? "not visible" : current.getText()) + ">");
        }
        return match;
    }
    private static void tapLink(Instrumentation inst, UiDevice device, DialogActivity dialog) {
        // Locate a real glyph in the explanation link. Scroll it into view, then tap the point
        // nearest the screen centre among visible glyphs (round watches may clip the corners).
        inst.runOnMainSync(() -> {
            TextView text = dialog.findViewById(R.id.content);
            Spanned value = (Spanned) text.getText();
            ClickableSpan[] link = value.getSpans(0,value.length(),ClickableSpan.class);
            assertEquals(1,link.length);
            Layout layout = text.getLayout();
            int line = layout.getLineForOffset(value.getSpanStart(link[0]));
            int y = text.getTotalPaddingTop() + layout.getLineTop(line) - text.getScrollY();
            text.requestRectangleOnScreen(new Rect(0,y,text.getWidth(),y + layout.getLineBottom(line)
                    - layout.getLineTop(line)),true);
        });
        inst.waitForIdleSync();
        int[] point = {-1,-1}; int width = device.getDisplayWidth(), height = device.getDisplayHeight();
        inst.runOnMainSync(() -> {
            TextView text = dialog.findViewById(R.id.content);
            Spanned value = (Spanned) text.getText();
            ClickableSpan[] link = value.getSpans(0,value.length(),ClickableSpan.class);
            assertEquals(1,link.length);
            Layout layout = text.getLayout();
            Rect visible = new Rect(); assertTrue(text.getLocalVisibleRect(visible));
            int[] screen = new int[2]; text.getLocationOnScreen(screen);
            visible.offset(screen[0],screen[1]);
            double best = Double.MAX_VALUE;
            for (int i=value.getSpanStart(link[0]); i<value.getSpanEnd(link[0]); i++) {
                int line = layout.getLineForOffset(i);
                if (layout.getLineForOffset(i+1) != line) continue;
                float x = (layout.getPrimaryHorizontal(i)+layout.getPrimaryHorizontal(i+1))/2f;
                int tx = screen[0]+text.getTotalPaddingLeft()-text.getScrollX()+Math.round(x);
                int ty = screen[1]+text.getTotalPaddingTop()-text.getScrollY()
                        +(layout.getLineTop(line)+layout.getLineBottom(line))/2;
                double dist = Math.hypot(tx-width/2.0,ty-height/2.0);
                if (visible.contains(tx,ty) && dist < best) { best=dist;point[0]=tx;point[1]=ty; }
            }
        });
        assertTrue("explanation link must be visible and tappable",point[0]>=0 && device.click(point[0],point[1]));
    }
}
