package com.RobinNotBad.BiliClient.ui;

import static org.junit.Assert.*;

import android.app.Instrumentation;
import android.app.UiAutomation;
import android.accessibilityservice.AccessibilityServiceInfo;
import android.view.accessibility.AccessibilityNodeInfo;
import android.view.accessibility.AccessibilityWindowInfo;
import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;
import android.graphics.Rect;
import android.view.InputDevice;
import android.view.MotionEvent;
import android.view.ViewConfiguration;
import android.os.SystemClock;

import androidx.test.core.app.ActivityScenario;
import androidx.test.platform.app.InstrumentationRegistry;
import androidx.test.uiautomator.By;
import androidx.test.uiautomator.UiDevice;
import androidx.test.uiautomator.UiObject2;
import androidx.test.uiautomator.UiScrollable;
import androidx.test.uiautomator.UiSelector;
import androidx.test.uiautomator.Until;

import com.RobinNotBad.BiliClient.activity.reply.ReplyInfoActivity;
import com.RobinNotBad.BiliClient.activity.reply.WriteReplyActivity;
import com.RobinNotBad.BiliClient.api.ReplyApi;
import com.RobinNotBad.BiliClient.util.NetWorkUtil;
import com.RobinNotBad.BiliClient.util.SharedPreferencesUtil;

import java.lang.reflect.Field;
import java.util.concurrent.BlockingQueue;
import java.util.concurrent.LinkedBlockingQueue;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;

import okhttp3.MediaType;
import okhttp3.OkHttpClient;
import okhttp3.Protocol;
import okhttp3.Request;
import okhttp3.Response;
import okhttp3.ResponseBody;

/** API26+ standard UI lane: real detail page & touch gestures. Stop at the composer Intent; never send. */
final class ReplyComposerTouchContract {
    private static final String KEY = SharedPreferencesUtil.REPLY_LONG_CLICK_MENU;
    private static final long OID = 7010555L;
    private static final int TYPE = ReplyApi.REPLY_TYPE_VIDEO;
    private static final String BODY = "Local test";

    static void run() throws Exception {
        Instrumentation inst = InstrumentationRegistry.getInstrumentation();
        Context ctx = inst.getTargetContext();
        UiDevice device = UiDevice.getInstance(inst);
        SharedPreferences prefs = SharedPreferencesUtil.getSharedPreferences();
        assertEquals("Only run with the isolated signed-out test profile", 0L, prefs.getLong("mid", 0));
        boolean hadKey = prefs.contains(KEY), before = prefs.getBoolean(KEY, false);
        // Avoid reading another invocation's cached root when a lane repeats in the same process.
        long root = 8900000000L + SystemClock.elapsedRealtime();
        AtomicInteger rootReads = new AtomicInteger(), childPageReads = new AtomicInteger(), writes = new AtomicInteger();
        Field clientField = NetWorkUtil.class.getDeclaredField("INSTANCE");
        clientField.setAccessible(true);
        @SuppressWarnings("unchecked")
        AtomicReference<OkHttpClient> clients = (AtomicReference<OkHttpClient>) clientField.get(null);
        OkHttpClient fixture = new OkHttpClient.Builder().addInterceptor(chain -> {
            Request request = chain.request();
            String payload = "{\"code\":-404,\"data\":null}";
            int status = 404;
            if (!"GET".equals(request.method())) writes.incrementAndGet();
            else if ("api.bilibili.com".equals(request.url().host())
                    && "/x/v2/reply/reply".equals(request.url().encodedPath())
                    && Long.toString(root).equals(request.url().queryParameter("root"))
                    && Long.toString(OID).equals(request.url().queryParameter("oid"))
                    && Integer.toString(TYPE).equals(request.url().queryParameter("type"))) {
                status = 200;
                if (request.url().queryParameter("pn") == null) {
                    rootReads.incrementAndGet();
                    payload = "{\"code\":0,\"data\":{\"root\":{\"rpid\":" + root + ",\"oid\":" + OID
                            + ",\"ctime\":1600000000,\"member\":{\"mid\":42,\"uname\":\"Fixture\"},"
                            + "\"content\":{\"message\":\"" + BODY + "\"}}}}";
                } else {
                    childPageReads.incrementAndGet();
                    payload = "{\"code\":0,\"data\":{\"page\":{\"num\":1,\"size\":20},\"replies\":[]}}";
                }
            }
            // No proceed(), even on an unexpected route/method. No cookies, network, or writes.
            return new Response.Builder().request(request).protocol(Protocol.HTTP_1_1)
                    .code(status).message("offline fixture")
                    .body(ResponseBody.create(MediaType.parse("application/json"), payload)).build();
        }).build();

        BlockingQueue<Intent> writers = new LinkedBlockingQueue<>();
        Instrumentation.ActivityMonitor monitor = new Instrumentation.ActivityMonitor() {
            @Override public Instrumentation.ActivityResult onStartActivity(Intent intent) {
                if (intent.getComponent() == null || !WriteReplyActivity.class.getName()
                        .equals(intent.getComponent().getClassName())) return null;
                writers.add(new Intent(intent));
                return new Instrumentation.ActivityResult(0, null);
            }
        };
        UiAutomation automation=inst.getUiAutomation();
        AccessibilityServiceInfo service=automation.getServiceInfo();
        assertNotNull(service);
        int savedFlags=service.flags, fixtureFlags=savedFlags
                | AccessibilityServiceInfo.FLAG_RETRIEVE_INTERACTIVE_WINDOWS | AccessibilityServiceInfo.FLAG_REPORT_VIEW_IDS;
        OkHttpClient prior = clients.getAndSet(fixture);
        try {
            service.flags=fixtureFlags;
            automation.setServiceInfo(service);
            inst.addMonitor(monitor);
            assertTrue(prefs.edit().putBoolean(KEY, false).commit());
            Intent detail = new Intent(ctx, ReplyInfoActivity.class).putExtra("oid", OID)
                    .putExtra("rpid", root).putExtra("type", TYPE);
            try (ActivityScenario<ReplyInfoActivity> page = ActivityScenario.launch(detail)) {
                String pkg = ctx.getPackageName();
                UiObject2 button = device.wait(Until.findObject(By.res(pkg, "replyBtn").text("回复")), 12000);
                assertNotNull("Visible reply action on real, non-owner comment", button);
                assertTrue(rootReads.get() > 0 && childPageReads.get() > 0);
                tap(device, button);
                assertWriter(writers, root);

                // Re-enter under the changed preference as a user would; the JVM test separately reuses one holder.
                assertTrue(prefs.edit().putBoolean(KEY, true).commit());
                page.recreate();
                UiObject2 text = device.wait(Until.findObject(By.res(pkg, "replyText").text(BODY)), 8000);
                assertNotNull("Plain fixture comment must be rendered after reopening", text);
                assertTrue(device.wait(Until.gone(By.res(pkg, "replyBtn")), 5000));
                device.waitForIdle(1000);
                hold(inst, text);
                assertTrue("Holding the comment body must open the comment actions dialog",
                        device.wait(Until.hasObject(By.text("评论操作")), 5000));
                int menuWindowId=ownedMenuWindow(automation,pkg);
                // Plain-action rows are accessibility-grouped on some images: do not require an
                // implementation-specific child ID. The underlying explicit button is already GONE.
                UiObject2 action = device.findObject(By.text("回复"));
                if (action == null) {
                    new UiScrollable(new UiSelector().resourceId(pkg + ":id/dialog_list"))
                            .setMaxSearchSwipes(4).scrollTextIntoView("回复");
                    action = device.findObject(By.text("回复"));
                }
                assertNotNull("Reply must be reachable in the displayed comment actions dialog", action);
                tap(device, action);
                assertWriter(writers, root);
                assertTrue("Exactly one navigation per gesture", writers.isEmpty());
                assertEquals("Never post a reply or perform another account write", 0, writes.get());

                // The monitor deliberately intercepts navigation to the real composer.
                // If its exact known menu remains open, cancel only that same active
                // application window's real button, not another same-package dialog.
                Rect cancel=ownedMenuCancel(automation,pkg,menuWindowId);
                if (cancel!=null) {
                    assertTrue("actual cancel target is on-screen",
                            cancel.intersect(0,0,device.getDisplayWidth(),device.getDisplayHeight()));
                    if (android.os.Build.VERSION.SDK_INT>=23 && ctx.getResources().getConfiguration().isScreenRound()) {
                        assertTrue("real cancel touch is inside the circular display",
                                Math.hypot(cancel.centerX()-device.getDisplayWidth()/2.0,
                                        cancel.centerY()-device.getDisplayHeight()/2.0)
                                        < Math.min(device.getDisplayWidth(),device.getDisplayHeight())/2.0-1);
                    }
                    assertTrue("known comment menu cancel touch injected",device.click(cancel.centerX(),cancel.centerY()));
                }
                long deadline=SystemClock.uptimeMillis()+5000;
                boolean[] hostFocused={false};
                int settled=0;
                do {
                    page.onActivity(a -> hostFocused[0]=a.hasWindowFocus());
                    boolean absent=!device.hasObject(By.res(pkg,"dialog_title").text("评论操作"));
                    if (hostFocused[0] && absent && oldMenuGone(automation,pkg,menuWindowId)) {
                        if (++settled==2) break;
                    } else settled=0;
                    SystemClock.sleep(50);
                } while (SystemClock.uptimeMillis()<deadline);
                assertEquals("the exact intercepted menu window must disappear and the detail host regain focus",2,settled);
                assertTrue("fixture cleanup must not navigate again",writers.isEmpty());
                assertEquals("fixture cleanup must not write",0,writes.get());
            }
        } finally {
            try {
                inst.removeMonitor(monitor);
                clients.set(prior);
                SharedPreferences.Editor edit = prefs.edit();
                if (hadKey) edit.putBoolean(KEY, before); else edit.remove(KEY);
                edit.commit();
            } finally {
                service.flags=savedFlags;
                automation.setServiceInfo(service);
            }
        }
    }

    private static void requireWindowFlags(UiAutomation automation) {
        AccessibilityServiceInfo info=automation.getServiceInfo();
        assertNotNull(info);
        int required=AccessibilityServiceInfo.FLAG_RETRIEVE_INTERACTIVE_WINDOWS
                | AccessibilityServiceInfo.FLAG_REPORT_VIEW_IDS;
        assertEquals("same real interactive window observer",required,info.flags & required);
    }

    private static boolean ownedNode(AccessibilityNodeInfo node,String pkg,int windowId) {
        return node.refresh() && node.getWindowId()==windowId && node.getPackageName()!=null
                && pkg.contentEquals(node.getPackageName()) && node.isVisibleToUser();
    }

    private static boolean ownedMenuTitle(AccessibilityNodeInfo root,String pkg,int windowId) {
        String id=pkg+":id/dialog_title";
        java.util.List<AccessibilityNodeInfo> titles=root.findAccessibilityNodeInfosByViewId(id);
        try {
            int matches=0;
            for (AccessibilityNodeInfo title:titles) {
                if (ownedNode(title,pkg,windowId) && id.equals(title.getViewIdResourceName())
                        && title.getText()!=null && "评论操作".contentEquals(title.getText())) ++matches;
            }
            return matches==1;
        } finally {for (AccessibilityNodeInfo title:titles) title.recycle();}
    }

    private static boolean isActiveAppWindow(UiAutomation automation,int windowId) {
        java.util.List<AccessibilityWindowInfo> windows=automation.getWindows();
        try {
            for (AccessibilityWindowInfo w:windows) {
                if (w.getId()==windowId && w.isActive() && w.isFocused()
                        && w.getType()==AccessibilityWindowInfo.TYPE_APPLICATION) return true;
            }
            return false;
        } finally {for (AccessibilityWindowInfo w:windows) w.recycle();}
    }

    private static int ownedMenuWindow(UiAutomation automation,String pkg) {
        requireWindowFlags(automation);
        AccessibilityNodeInfo root=automation.getRootInActiveWindow();
        assertNotNull("actual comment actions window",root);
        try {
            assertTrue("fresh active menu root belongs to the fixture app",root.refresh() && root.getPackageName()!=null
                    && pkg.contentEquals(root.getPackageName()));
            int id=root.getWindowId();
            assertTrue("the actual comment actions title belongs to the active application window",
                    id>=0 && isActiveAppWindow(automation,id) && ownedMenuTitle(root,pkg,id));
            return id;
        } finally {root.recycle();}
    }

    private static Rect ownedMenuCancel(UiAutomation automation,String pkg,int menuId) {
        requireWindowFlags(automation);
        AccessibilityNodeInfo root=automation.getRootInActiveWindow();
        if (root==null) return null;
        try {
            if (!root.refresh() || root.getWindowId()!=menuId) return null;
            assertTrue("still-active old menu is the known fixture application window",
                    root.getPackageName()!=null && pkg.contentEquals(root.getPackageName())
                            && isActiveAppWindow(automation,menuId) && ownedMenuTitle(root,pkg,menuId));
            // Exact title and cancel are from the same actual active application window
            // captured BEFORE the writer gesture. Never search a different dialog's text.
            java.util.List<AccessibilityNodeInfo> buttons=root.findAccessibilityNodeInfosByText("取消");
            try {
                Rect hit=null;
                for (AccessibilityNodeInfo button:buttons) {
                    if (!ownedNode(button,pkg,menuId) || button.getText()==null
                            || !"取消".contentEquals(button.getText()) || !button.isEnabled() || !button.isClickable()) continue;
                    Rect bounds=new Rect();
                    button.getBoundsInScreen(bounds);
                    if (bounds.isEmpty()) continue;
                    assertNull("exactly one accessible cancellation button in known menu",hit);
                    hit=bounds;
                }
                assertNotNull("known comment menu has an actual reachable cancel action",hit);
                return hit;
            } finally {for (AccessibilityNodeInfo button:buttons) button.recycle();}
        } finally {root.recycle();}
    }

    private static boolean oldMenuGone(UiAutomation automation,String pkg,int menuId) {
        requireWindowFlags(automation);
        AccessibilityNodeInfo root=automation.getRootInActiveWindow();
        if (root==null) return false;
        final int hostId;
        try {
            if (!root.refresh() || root.getPackageName()==null || !pkg.contentEquals(root.getPackageName())
                    || root.getWindowId()==menuId || !root.isVisibleToUser()) return false;
            hostId=root.getWindowId();
        } finally {root.recycle();}
        java.util.List<AccessibilityWindowInfo> windows=automation.getWindows();
        try {
            boolean host=false;
            for (AccessibilityWindowInfo w:windows) {
                if (w.getId()==menuId) return false;
                if (w.getId()==hostId && w.isActive() && w.isFocused()
                        && w.getType()==AccessibilityWindowInfo.TYPE_APPLICATION) host=true;
            }
            return host;
        } finally {for (AccessibilityWindowInfo w:windows) w.recycle();}
    }

    private static void hold(Instrumentation inst, UiObject2 text) {
        Rect r = text.getVisibleBounds();
        assertFalse("Comment text has no visible pixels", r.isEmpty());
        long start = SystemClock.uptimeMillis();
        pointer(inst, start, MotionEvent.ACTION_DOWN, r.centerX(), r.centerY());
        // A scrollable RecyclerView adds tap timeout before it begins the framework long-press timer.
        SystemClock.sleep(ViewConfiguration.getTapTimeout() + ViewConfiguration.getLongPressTimeout() + 250L);
        pointer(inst, start, MotionEvent.ACTION_UP, r.centerX(), r.centerY());
    }

    private static void pointer(Instrumentation inst, long start, int action, int x, int y) {
        MotionEvent e = MotionEvent.obtain(start, SystemClock.uptimeMillis(), action, x, y, 0);
        try {
            e.setSource(InputDevice.SOURCE_TOUCHSCREEN);
            inst.sendPointerSync(e);
        } finally {
            e.recycle();
        }
    }

    private static void tap(UiDevice device, UiObject2 view) {
        Rect visible = view.getVisibleBounds();
        assertFalse("Tap target has no visible pixels", visible.isEmpty());
        assertTrue(device.click(visible.centerX(), visible.centerY()));
    }

    private static void assertWriter(BlockingQueue<Intent> writers, long root) throws InterruptedException {
        Intent next = writers.poll(5, TimeUnit.SECONDS);
        assertNotNull("Touch must reach the real composer's navigation path", next);
        assertEquals(WriteReplyActivity.class.getName(), next.getComponent().getClassName());
        assertEquals(OID, next.getLongExtra("oid", -1));
        assertEquals(root, next.getLongExtra("rpid", -1));
        assertEquals(root, next.getLongExtra("parent", -1));
        assertEquals(TYPE, next.getIntExtra("replyType", -1));
        assertEquals(0, next.getIntExtra("pos", -1));
        assertEquals("", next.getStringExtra("parentSender"));
    }
}
