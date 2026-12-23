package com.RobinNotBad.BiliClient.ui;

import static org.junit.Assert.*;

import android.app.Instrumentation;
import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;
import android.graphics.Rect;
import android.text.Layout;
import android.text.Spanned;
import android.text.style.ClickableSpan;
import android.widget.FrameLayout;
import android.widget.TextView;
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

import java.lang.reflect.Field;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;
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
        return "{\"rpid\":" + id + ",\"content\":{\"message\":\"fixture " + id + "\"},"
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
        Field field = NetWorkUtil.class.getDeclaredField("INSTANCE");
        field.setAccessible(true);
        @SuppressWarnings("unchecked")
        AtomicReference<OkHttpClient> clients = (AtomicReference<OkHttpClient>) field.get(null);
        OkHttpClient fixture = new OkHttpClient.Builder().addInterceptor(chain -> {
            Request r = chain.request();
            String path = r.url().encodedPath(), body = "{\"code\":-404}";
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
                    boolean second = cursor != null && cursor.contains("next224");
                    (second ? secondReads : firstReads).incrementAndGet();
                    String id = r.url().queryParameter("oid");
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
                    (pn >= 2 ? secondReads : firstReads).incrementAndGet();
                    body = legacyPage(pn, newSort, id);
                    code = 200;
                } else if ("/x/v2/reply/count".equals(path)) {
                    body = "{\"code\":0,\"data\":null}"; code = 200;
                }
            }
            return new Response.Builder().request(r).protocol(Protocol.HTTP_1_1).code(code)
                    .message("local fixture").body(ResponseBody.create(MediaType.parse("application/json"), body)).build();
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
                } finally { inst.runOnMainSync(dialog::finish); }
                device.waitForIdle(1000);
                // Call the same listener used by the real scrolling list with the stored next-page cursor.
                screen.onActivity(activity -> fragment.get().listener.onLoad(2));
                count(device,pkg,"共104条评论","2 条主评论、4 条子回复预览");
                assertEquals(1,secondReads.get());
                screen.onActivity(activity -> fragment.get().requireView().findViewById(R.id.sort).performClick());
                count(device,pkg,"共104条评论","1 条主评论、0 条子回复预览");
                assertEquals("no scan on sort change",1,secondReads.get());
                screen.onActivity(activity -> fragment.get().refresh(OID + 1));
                count(device,pkg,"平台未提供总数","1 条主评论、0 条子回复预览");
                screen.onActivity(activity -> fragment.get().refresh(OID + 2));
                count(device,pkg,"共0条评论","1 条主评论、0 条子回复预览");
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
