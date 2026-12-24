package com.RobinNotBad.BiliClient.ui;

import static org.junit.Assert.*;

import android.app.Instrumentation;
import android.app.UiAutomation;
import android.accessibilityservice.AccessibilityServiceInfo;
import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;
import android.graphics.Rect;
import android.view.View;
import android.view.ViewConfiguration;
import android.view.InputDevice;
import android.view.MotionEvent;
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
    private static final String PAGED_LABEL = "共104条评论\n已加载：2 条主评论、4 条子回复预览 · 说明";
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
                    returnToHeader(inst,device,pkg,fragment.get(),firstReads,secondReads,writes);
                    assertScrolledCount(inst, fragment.get(), PAGED_LABEL);
                    assertEquals("returning to header must not trigger a refresh",2,firstReads.get());
                    assertEquals("must not load another page",1,secondReads.get());
                    System.out.println("REPLY_PAGING_WITNESS gesture=touch newRow=21 header=2+4 page1=2 page2=1");
                } catch (AssertionError failure) {
                    recordFailure(ctx,device,pkg,screen,fragment.get(),firstReads.get(),secondReads.get(),writes.get());
                    throw failure;
                }
                try {
                    tapReachableSort(inst,device,ctx,pkg,fragment.get(),firstReads,secondReads,writes);
                    awaitRefreshedCount(inst,device,ctx,pkg,fragment.get(),"共104条评论",3,firstReads,secondReads,writes);
                    assertEquals("no scan on sort change",1,secondReads.get());
                    screen.onActivity(activity -> fragment.get().refresh(OID + 1));
                    awaitRefreshedCount(inst,device,ctx,pkg,fragment.get(),"平台未提供总数",4,firstReads,secondReads,writes);
                    screen.onActivity(activity -> fragment.get().refresh(OID + 2));
                    awaitRefreshedCount(inst,device,ctx,pkg,fragment.get(),"共0条评论",5,firstReads,secondReads,writes);
                    assertEquals("no extra first pages",5,firstReads.get());
                    assertEquals("no extra second pages",1,secondReads.get());
                    assertEquals("no unexpected paging cursor",0,unexpectedCursor.get());
                    assertEquals("no account write",0,writes.get());
                } catch (AssertionError | RuntimeException failure) {
                    // Capture while the test's own window is still active, including post-sort failures.
                    recordFailure(ctx,device,pkg,screen,fragment.get(),firstReads.get(),secondReads.get(),writes.get());
                    throw failure;
                }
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

    // The sort button is *above* the count, so a full rectangular count at a negative top
    // is not necessarily visible on a circular screen, and performClick could hide that.
    // Require an actual focused count plus an externally visible, physically safe sort point.
    private static void returnToHeader(Instrumentation inst,UiDevice device,String pkg,ReplyFragment fragment,
                                       AtomicInteger first,AtomicInteger second,AtomicInteger writes) {
        UiAutomation automation = inst.getUiAutomation();
        AccessibilityServiceInfo info = automation.getServiceInfo();
        assertNotNull("test accessibility service must be connected",info);
        int savedFlags=info.flags;
        info.flags |= AccessibilityServiceInfo.FLAG_INCLUDE_NOT_IMPORTANT_VIEWS
                | AccessibilityServiceInfo.FLAG_REPORT_VIEW_IDS;
        try {
            automation.setServiceInfo(info);
            returnToHeaderWithSort(inst,device,pkg,fragment,first,second,writes,automation);
        } finally {
            info.flags=savedFlags;
            automation.setServiceInfo(info);
        }
    }

    private static void returnToHeaderWithSort(Instrumentation inst,UiDevice device,String pkg,ReplyFragment fragment,
                                               AtomicInteger first,AtomicInteger second,AtomicInteger writes,
                                               UiAutomation automation) {
        // A half-screen reverse fling may overshoot the top: that is an intentional refresh and
        // correctly starts a NEW count. Return gently by real touch and stop on actual visibility.
        int settlePolls = 0;
        for (int n=0; n<=80; n++) {
            assertNormalReads(first.get(),second.get());
            assertEquals("no account write while returning to header",0,writes.get());
            Rect list = new Rect();
            boolean[] reached = {false}, waitForLayout = {false};
            int[] travel = {0}, touchSlop = {0};
            CountObservation[] headerObservation = {null};
            inst.runOnMainSync(() -> {
                RecyclerView rv = fragment.recyclerView;
                if (rv == null || !rv.hasWindowFocus()) return;
                list.set(visible(rv));
                if (list.isEmpty()) return;
                LinearLayoutManager lm = (LinearLayoutManager)rv.getLayoutManager();
                if (lm == null) return;
                View header = lm.findViewByPosition(0);
                if (header != null) {
                    CountObservation observation = inspectAttachedCount(fragment,PAGED_LABEL);
                    headerObservation[0]=observation;
                    reached[0]=observation.ready() && !observation.settling;
                    if (observation.settling) { waitForLayout[0]=true; return; }
                }
                // Never inject another downward pull once the boundary is reached.
                if (!rv.canScrollVertically(-1)) { waitForLayout[0]=true; return; }
                touchSlop[0] = ViewConfiguration.get(rv.getContext()).getScaledTouchSlop();
                travel[0]=boundedReturnDistance(rv,lm,header,list,touchSlop[0]);
                if (travel[0] <= touchSlop[0]) waitForLayout[0]=true;
            });
            assertFalse("comment list is not visible or focused",list.isEmpty());
            if (headerObservation[0] != null)
                System.out.println("REPLY_RETURN_HEADER geometry="+headerObservation[0].describe());
            if (reached[0]) {
                ExternalCountObservation outside=observeExternalCount(automation,pkg,PAGED_LABEL,headerObservation[0].bounds);
                int[] sort=reachableSortPoint(device,pkg,fragment);
                if (outside.matched && sort!=null) {
                    SystemClock.sleep(80);
                    CountObservation settled = observeAttachedCount(inst,fragment,PAGED_LABEL);
                    ExternalCountObservation settledOutside=observeExternalCount(automation,pkg,PAGED_LABEL,settled.bounds);
                    int[] settledSort=reachableSortPoint(device,pkg,fragment);
                    assertNormalReads(first.get(),second.get());
                    assertEquals("no account write while settling header",0,writes.get());
                    if (settled.ready() && !settled.settling && settledOutside.matched && settledSort!=null) {
                        System.out.println("REPLY_RETURN_SETTLED "+settled.describe()+" external="+settledOutside.describe()
                                +" sort="+settledSort[0]+","+settledSort[1]+" page1="+first.get()+" page2="+second.get());
                        return;
                    }
                    System.out.println("REPLY_RETURN_SETTLE_PENDING "+settled.describe()+" external="+settledOutside.describe());
                    waitForLayout[0]=true;
                } else {
                    System.out.println("REPLY_RETURN_EXTERNAL_PENDING "+outside.describe()+" sortReachable="+(sort!=null));
                }
            }
            if (waitForLayout[0]) {
                assertTrue("complete externally visible header and reachable sort did not settle: "
                        +(headerObservation[0]==null?"not attached":headerObservation[0].describe()),
                        ++settlePolls<=8);
                SystemClock.sleep(80);
                n--;
                continue;
            }
            settlePolls=0;
            assertTrue("visible count and sort were not reachable by bounded return gestures",n<80 && travel[0]>0);
            performBoundedHeaderDrag(inst,list,travel[0],touchSlop[0]);
            if (headerObservation[0] != null) SystemClock.sleep(100);
        }
    }

    // Main thread only. The total journey is small, far below the existing 64dp refresh
    // threshold, and includes only the measured remaining travel plus the interception slop.
    // A boundary with no remaining scroll never receives another pull.
    private static int boundedReturnDistance(RecyclerView rv,LinearLayoutManager lm,View header,Rect list,int touchSlop) {
        int distance=Math.min(Math.round(32*rv.getResources().getDisplayMetrics().density),list.height()/3);
        if (header!=null) {
            int remaining=rv.getPaddingTop()-lm.getDecoratedTop(header);
            if (remaining<=0) return 0;
            distance=Math.min(distance,remaining+touchSlop);
        }
        return distance;
    }

    private static void performBoundedHeaderDrag(Instrumentation inst,Rect list,int travel,int touchSlop) {
        int x=list.centerX(), y=list.centerY()-travel/2;
        assertTrue("bounded return must cross touch slop before scrolling",travel>touchSlop);
        assertTrue("return drag must remain in the visible list",
                list.contains(x,y) && list.contains(x,y+travel));
        shortReturnDrag(inst,x,y,travel,touchSlop);
    }

    // UiAutomator supplies the actually exposed control. Select an interior point closest
    // to the display centre, excluding the invisible corners of a physical round display.
    // No View.performClick and no tap on a stale or off-screen sort view.
    private static int[] reachableSortPoint(UiDevice device,String pkg,ReplyFragment fragment) {
        if (!pkg.equals(device.getCurrentPackageName())) return null;
        try {
            UiObject2 sort=device.findObject(By.res(pkg,"sort").clickable(true).enabled(true));
            if (sort==null) return null;
            Rect b=sort.getVisibleBounds();
            int w=device.getDisplayWidth(), h=device.getDisplayHeight();
            if (!b.intersect(0,0,w,h)) return null;
            int margin=Math.max(2,Math.round(4*fragment.getResources().getDisplayMetrics().density));
            b.inset(margin,margin);
            if (b.isEmpty()) return null;
            int x=Math.max(b.left,Math.min(b.right-1,w/2)), y=Math.max(b.top,Math.min(b.bottom-1,h/2));
            boolean round=android.os.Build.VERSION.SDK_INT>=23
                    && fragment.getResources().getConfiguration().isScreenRound();
            if (round && Math.hypot(x-w/2.0,y-h/2.0)>Math.min(w,h)/2.0-margin) return null;
            return new int[]{x,y};
        } catch (androidx.test.uiautomator.StaleObjectException changed) { return null; }
    }

    private static void tapReachableSort(Instrumentation inst,UiDevice device,Context ctx,String pkg,ReplyFragment fragment,
                                         AtomicInteger first,AtomicInteger second,AtomicInteger writes) {
        UiAutomation automation=inst.getUiAutomation();
        AccessibilityServiceInfo info=automation.getServiceInfo();
        assertNotNull(info);
        int savedFlags=info.flags;
        info.flags|=AccessibilityServiceInfo.FLAG_INCLUDE_NOT_IMPORTANT_VIEWS|AccessibilityServiceInfo.FLAG_REPORT_VIEW_IDS;
        try {
            automation.setServiceInfo(info);
            CountObservation observed=observeAttachedCount(inst,fragment,PAGED_LABEL);
            ExternalCountObservation external=observeExternalCount(automation,pkg,PAGED_LABEL,observed.bounds);
            assertTrue("the whole paging count must remain exposed before sorting: "+observed.describe()+" "+external.describe(),
                    observed.ready() && !observed.settling && external.matched);
            assertNormalReads(first.get(),second.get());
            assertEquals(0,writes.get());
            captureCountFrame(ctx,device,pkg,"honest-reply-paging-before-sort.png");
            int[] point=reachableSortPoint(device,pkg,fragment);
            assertNotNull("the real sort button is not reachable inside the display",point);
            assertNormalReads(first.get(),second.get());
            assertTrue("sort tap not injected",device.click(point[0],point[1]));
            System.out.println("REPLY_SORT_TOUCH x="+point[0]+" y="+point[1]+" page1-before=2 page2=1");
        } finally {
            info.flags=savedFlags;
            automation.setServiceInfo(info);
        }
    }

    private static void captureCountFrame(Context ctx,UiDevice device,String pkg,String name) {
        assertEquals("capture only the synthetic app",pkg,device.getCurrentPackageName());
        File base=ctx.getExternalFilesDir(null);
        assertNotNull(base);
        File dir=new File(base,"ui-shots");
        assertTrue(dir.isDirectory() || dir.mkdirs());
        assertTrue("actual count screenshot "+name,device.takeScreenshot(new File(dir,name)));
    }

    // Direct touchscreen events still pass through the OS input dispatcher and the production
    // RecyclerView/refresh/long-press handlers. Tiny 28-step moves could linger below touch slop
    // long enough on a loaded emulator to legitimately open the comment's CopyTextActivity.
    // Queue DOWN and a MOVE across slop consecutively; then finish the SAME bounded drag without
    // a fling. Do not disable copy, invoke a callback, jump the list or dismiss an unexpected popup.
    private static void shortReturnDrag(Instrumentation inst,int x,int y,int distance,int touchSlop) {
        final int firstMove = touchSlop + 1;
        final long down = SystemClock.uptimeMillis();
        boolean pointerDown = injectTouch(inst, down, MotionEvent.ACTION_DOWN,x,y,false);
        assertTrue("short return DOWN not injected",pointerDown);
        try {
            assertTrue("short return first MOVE across slop not injected",
                    injectTouch(inst,down,MotionEvent.ACTION_MOVE,x,y+firstMove,false));
            long initialQueueMillis = SystemClock.uptimeMillis()-down;
            System.out.println("REPLY_RETURN_DRAG distancePx="+distance+" slopPx="+touchSlop
                    +" firstMovePx="+firstMove+" initialQueueMs="+initialQueueMillis);
            // Keep all remaining coordinates inside the original distance, even near the top.
            int previous = firstMove;
            for (int step=1;step<=3;step++) {
                int next = firstMove+(distance-firstMove)*step/3;
                if (next == previous) continue;
                SystemClock.sleep(20);
                assertTrue("short return continuation MOVE not injected",
                        injectTouch(inst,down,MotionEvent.ACTION_MOVE,x,y+next,true));
                previous=next;
            }
            // Four stationary samples over 160 ms retire the preceding velocity before UP.
            for (int hold=0;hold<4;hold++) {
                SystemClock.sleep(40);
                assertTrue("short return stationary MOVE not injected",
                        injectTouch(inst,down,MotionEvent.ACTION_MOVE,x,y+distance,true));
            }
            assertTrue("short return UP not injected",
                    injectTouch(inst,down,MotionEvent.ACTION_UP,x,y+distance,true));
            pointerDown=false;
        } finally {
            if (pointerDown) {
                // Preserve the original failure and ensure no test-owned pointer stays pressed.
                try { injectTouch(inst,down,MotionEvent.ACTION_CANCEL,x,y+distance,true); }
                catch (RuntimeException ignored) { }
            }
        }
    }

    private static boolean injectTouch(Instrumentation inst,long down,int action,int x,int y,boolean sync) {
        android.view.MotionEvent event = MotionEvent.obtain(down,SystemClock.uptimeMillis(),action,x,y,0);
        event.setSource(InputDevice.SOURCE_TOUCHSCREEN);
        try { return inst.getUiAutomation().injectInputEvent(event,sync); }
        finally { event.recycle(); }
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
    /**
     * After a sort/new target the RecyclerView can recycle its header twice while refreshing.
     * Wear's compressed UiAutomator snapshot has previously omitted an attached header. Poll the
     * actual attached TextView, its fresh accessibility node, AND the external active-window
     * accessibility tree. A model count or only an internal view match is never success.
     */
    private static void awaitRefreshedCount(Instrumentation inst,UiDevice device,Context ctx,String pkg,ReplyFragment fragment,
                                            String total,int expectedFirst,AtomicInteger first,
                                            AtomicInteger second,AtomicInteger writes) {
        String expected = total + "\n已加载：1 条主评论、0 条子回复预览 · 说明";
        UiAutomation automation = inst.getUiAutomation();
        AccessibilityServiceInfo info = automation.getServiceInfo();
        assertNotNull("test accessibility service must be connected",info);
        int savedFlags = info.flags;
        // Temporarily include otherwise compressed tree branches. The matched label itself must
        // still be important for accessibility, visible to the user, clickable and exactly correct.
        info.flags |= AccessibilityServiceInfo.FLAG_INCLUDE_NOT_IMPORTANT_VIEWS
                | AccessibilityServiceInfo.FLAG_REPORT_VIEW_IDS;
        String attached = "not observed", external = "not observed";
        try {
            automation.setServiceInfo(info);
            long deadline = SystemClock.uptimeMillis()+8000;
            int drags=0;
            do {
                assertTrue("no extra first page while waiting for refreshed header",first.get() <= expectedFirst);
                assertEquals("no next page while waiting for refreshed header",1,second.get());
                assertEquals("no account write while waiting for refreshed header",0,writes.get());
                CountObservation observed = observeAttachedCount(inst,fragment,expected);
                attached = observed.describe();
                ExternalCountObservation outside = observeExternalCount(automation,pkg,expected,observed.bounds);
                external = outside.describe();
                if (observed.ready() && !observed.settling && outside.matched && first.get() == expectedFirst) {
                    captureCountFrame(ctx,device,pkg,"honest-reply-paging-refresh-"+expectedFirst+".png");
                    System.out.println("REPLY_REFRESHED_HEADER first="+first.get()+" second="+second.get()
                            +" writes="+writes.get()+" attached="+attached+" external="+external+" returnDrags="+drags);
                    return;
                }
                // notifyDataSetChanged can retain a real negative offset after sort. The new
                // text must already be bound to the expected response before touching anything.
                // If it is clipped, use a user's small downward drag to expose it. Never pull
                // when at the top and never request another refresh merely to repair a test.
                if (first.get()==expectedFirst && observed.focus && observed.attached
                        && observed.exact && observed.nodeExact && !observed.settling && observed.canScrollUp) {
                    Rect list=new Rect();
                    int[] travel={0},slop={0};
                    inst.runOnMainSync(() -> {
                        CountObservation fresh=inspectAttachedCount(fragment,expected);
                        RecyclerView rv=fragment.recyclerView;
                        if (rv==null || !fresh.focus || !fresh.attached || !fresh.exact || !fresh.nodeExact
                                || fresh.settling || !fresh.canScrollUp) return;
                        LinearLayoutManager lm=(LinearLayoutManager)rv.getLayoutManager();
                        if (lm==null) return;
                        View header=lm.findViewByPosition(0);
                        if (header==null) return;
                        list.set(visible(rv));
                        if (list.isEmpty()) return;
                        slop[0]=ViewConfiguration.get(rv.getContext()).getScaledTouchSlop();
                        travel[0]=boundedReturnDistance(rv,lm,header,list,slop[0]);
                    });
                    if (travel[0]>slop[0]) {
                        assertTrue("refreshed count not reachable by bounded real gestures",++drags<=8);
                        assertEquals(expectedFirst,first.get());
                        assertEquals(1,second.get());
                        assertEquals(0,writes.get());
                        performBoundedHeaderDrag(inst,list,travel[0],slop[0]);
                        assertEquals("header return must not start another refresh",expectedFirst,first.get());
                        assertEquals(1,second.get());
                        assertEquals(0,writes.get());
                        System.out.println("REPLY_REFRESH_RETURN gesture="+drags+" page1="+first.get()
                                +" page2="+second.get()+" writes="+writes.get());
                    }
                }
                SystemClock.sleep(80);
            } while (SystemClock.uptimeMillis() < deadline);
            fail("Expected count_label <"+expected+"> in focused visible header AND external accessibility tree; "
                    +"attached: "+attached+"; external: "+external);
        } finally {
            info.flags = savedFlags;
            automation.setServiceInfo(info);
        }
    }

    private static final class CountObservation {
        final Rect bounds = new Rect();
        boolean focus, attached, shown, fullHeight, exact, clickable;
        boolean nodeVisible, nodeClickable, nodeImportant, nodeExact;
        boolean canScrollUp, settling;
        int first=-1,last=-1,labelHeight=-1,headerTop=-1,paddingTop=-1,scrollState=-1;
        float labelAlpha=-1f,headerAlpha=-1f;
        boolean ready() {
            return focus && attached && shown && fullHeight && exact && clickable
                    && nodeVisible && nodeClickable && nodeImportant && nodeExact;
        }
        String describe() {
            return "focus="+focus+" attached="+attached+" shown="+shown+" fullHeight="+fullHeight
                    +" exact="+exact+" clickable="+clickable+" visibleNode="+nodeVisible
                    +" clickableNode="+nodeClickable+" importantNode="+nodeImportant
                    +" exactNode="+nodeExact+" first="+first+" last="+last+" bounds="+bounds.toShortString()
                    +" labelHeight="+labelHeight+" headerTop="+headerTop+" paddingTop="+paddingTop
                    +" canScrollUp="+canScrollUp+" scrollState="+scrollState+" settling="+settling
                    +" labelAlpha="+labelAlpha+" headerAlpha="+headerAlpha;
        }
    }

    private static CountObservation observeAttachedCount(Instrumentation inst,ReplyFragment fragment,String expected) {
        CountObservation[] observation = new CountObservation[1];
        inst.runOnMainSync(() -> observation[0]=inspectAttachedCount(fragment,expected));
        return observation[0];
    }

    // Main thread only; reads actual rendered children and creates a fresh node from the View.
    private static CountObservation inspectAttachedCount(ReplyFragment fragment,String expected) {
        CountObservation o = new CountObservation();
        RecyclerView rv = fragment.recyclerView;
        if (rv == null) return o;
        o.focus = rv.hasWindowFocus() && fragment.isResumed();
        o.canScrollUp=rv.canScrollVertically(-1);
        o.scrollState=rv.getScrollState();
        o.settling=o.scrollState!=RecyclerView.SCROLL_STATE_IDLE || rv.isComputingLayout()
                || rv.hasPendingAdapterUpdates() || rv.isLayoutRequested();
        o.paddingTop=rv.getPaddingTop();
        LinearLayoutManager lm = (LinearLayoutManager)rv.getLayoutManager();
        if (lm == null) return o;
        o.first=lm.findFirstVisibleItemPosition();
        o.last=lm.findLastVisibleItemPosition();
        // This is an attached and rendered view, never an adapter model or unattached holder.
        View header = lm.findViewByPosition(0);
        if (header == null || header.getParent() != rv || rv.getChildAdapterPosition(header) != 0) return o;
        o.headerTop=lm.getDecoratedTop(header);
        TextView label = header.findViewById(R.id.count_label);
        if (label == null) return o;
        o.attached = label.isAttachedToWindow();
        o.labelAlpha=label.getAlpha();
        o.headerAlpha=header.getAlpha();
        o.labelHeight=label.getHeight();
        o.shown = label.isShown() && o.labelAlpha>0.01f && o.headerAlpha>0.01f;
        Rect bounds = visible(label);
        o.fullHeight = bounds.intersect(visible(rv)) && bounds.height()==o.labelHeight
                && bounds.width()>0;
        o.bounds.set(bounds);
        o.exact = label.getText()!=null && expected.contentEquals(label.getText());
        o.clickable = label.isClickable();
        AccessibilityNodeInfo node = label.createAccessibilityNodeInfo();
        try {
            o.nodeVisible=node.isVisibleToUser();
            o.nodeClickable=node.isClickable();
            o.nodeImportant=node.isImportantForAccessibility();
            o.nodeExact=node.getText()!=null && expected.contentEquals(node.getText());
        } finally { node.recycle(); }
        return o;
    }

    private static final class ExternalCountObservation {
        boolean matched, root;
        int candidates, visible, clickable, important, exact, overlap;
        String describe() {
            return "root="+root+" candidates="+candidates+" visible="+visible+" clickable="+clickable
                    +" important="+important+" exact="+exact+" overlap="+overlap+" matched="+matched;
        }
    }

    private static ExternalCountObservation observeExternalCount(UiAutomation automation,String pkg,
                                                                  String expected,Rect renderedBounds) {
        ExternalCountObservation o = new ExternalCountObservation();
        AccessibilityNodeInfo root = automation.getRootInActiveWindow();
        if (root == null) return o;
        o.root=true;
        try {
            java.util.List<AccessibilityNodeInfo> nodes = root.findAccessibilityNodeInfosByViewId(pkg+":id/count_label");
            try {
                for (AccessibilityNodeInfo node : nodes) {
                    ++o.candidates;
                    boolean shown = node.isVisibleToUser(), clickable = node.isClickable();
                    boolean important = node.isImportantForAccessibility(), exact =
                            node.getText()!=null && expected.contentEquals(node.getText());
                    Rect bounds = new Rect();
                    node.getBoundsInScreen(bounds);
                    boolean overlap = !bounds.isEmpty() && Rect.intersects(bounds,renderedBounds);
                    if (shown) ++o.visible;
                    if (clickable) ++o.clickable;
                    if (important) ++o.important;
                    if (exact) ++o.exact;
                    if (overlap) ++o.overlap;
                    if (node.getPackageName()!=null && pkg.contentEquals(node.getPackageName())
                            && shown && clickable && important && exact && overlap) o.matched=true;
                }
            } finally { for (AccessibilityNodeInfo node : nodes) node.recycle(); }
        } finally { root.recycle(); }
        return o;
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
