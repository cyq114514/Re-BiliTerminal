package com.RobinNotBad.BiliClient.ui;

import android.app.Activity;
import android.app.Instrumentation;
import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;
import android.graphics.Rect;
import android.os.Build;
import android.os.SystemClock;
import android.view.View;
import android.widget.FrameLayout;
import android.widget.TextView;

import androidx.recyclerview.widget.RecyclerView;

import com.RobinNotBad.BiliClient.R;
import com.RobinNotBad.BiliClient.activity.dynamic.DynamicActivity;
import com.RobinNotBad.BiliClient.activity.dynamic.TopicDynamicActivity;
import com.RobinNotBad.BiliClient.activity.reply.ReplyFragment;
import com.RobinNotBad.BiliClient.activity.settings.SettingRepliesActivity;
import com.RobinNotBad.BiliClient.helper.TutorialProgress;
import com.RobinNotBad.BiliClient.util.NetWorkUtil;
import com.RobinNotBad.BiliClient.util.SharedPreferencesUtil;

import java.lang.reflect.Field;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;
import okhttp3.MediaType;
import okhttp3.OkHttpClient;
import okhttp3.Protocol;
import okhttp3.Request;
import okhttp3.Response;
import okhttp3.ResponseBody;

import static org.junit.Assert.*;

/** Real page, adapter and RecyclerView. Only the HTTP transport is synthetic. */
final class EndHintDeviceContract {
    private static final long OID = 7000321;
    private final Instrumentation runner;
    private final boolean dynamic;
    private final AtomicInteger pages = new AtomicInteger();
    private final CountDownLatch releaseAppend = new CountDownLatch(1);
    private boolean append;
    private boolean emptyTopic;
    private Activity screen;
    private RecyclerView list;
    private ReplyFragment replies;
    private TextView tip;

    EndHintDeviceContract(Instrumentation runner, boolean dynamic) {
        this.runner = runner;
        this.dynamic = dynamic;
    }

    private String page(int number) {
        StringBuilder rows = new StringBuilder();
        for (int i = 1; i <= 18; i++) {
            if (i > 1) rows.append(',');
            int id = (number - 1) * 18 + i;
            String text = "fixture " + i + "\\nsecond line\\nthird line";
            if (dynamic) {
                rows.append("{\"id_str\":\"").append(id).append("\",\"type\":\"DYNAMIC_TYPE_WORD\",")
                        .append("\"modules\":{\"module_author\":{\"name\":\"fixture\"},")
                        .append("\"module_dynamic\":{\"desc\":{\"rich_text_nodes\":[")
                        .append("{\"type\":\"RICH_TEXT_NODE_TYPE_TEXT\",\"text\":\"")
                        .append(text).append("\"}]}}}}");
            } else {
                rows.append("{\"rpid\":").append(id).append(",\"content\":{\"message\":\"")
                        .append(text).append("\"}}");
            }
        }
        if (append && number == 1) {
            return "{\"code\":0,\"data\":{" + (dynamic
                    ? "\"has_more\":true,\"offset\":\"18\",\"update_baseline\":0,\"items\":["
                    : "\"cursor\":{\"is_begin\":true,\"is_end\":false,\"all_count\":36,"
                    + "\"pagination_reply\":{\"next_offset\":\"18\"}},\"replies\":[") + rows + "]}}";
        }
        return "{\"code\":0,\"data\":{" + (dynamic ? "\"has_more\":false,\"update_baseline\":-1,\"items\":["
                : "\"cursor\":{\"is_begin\":" + !append + ",\"is_end\":true,\"all_count\":" + (18 * number) + "},\"replies\":[") + rows + "]}}";
    }

    private String respond(Request r) {
        String path = r.url().encodedPath();
        if (!"GET".equals(r.method()) || !"api.bilibili.com".equals(r.url().host()) || !r.url().isHttps())
            return "{\"code\":-404}";
        if (path.equals("/x/web-interface/nav")) {
            String img = "https://fixture.invalid/00000000000000000000000000000000.png";
            return "{\"code\":0,\"data\":{\"wbi_img\":{\"img_url\":\"" + img + "\",\"sub_url\":\"" + img + "\"}}}";
        }
        if (path.equals("/x/polymer/web-dynamic/v1/portal")) return "{\"code\":0,\"data\":{\"up_list\":[]}}";
        if (emptyTopic && path.equals("/x/polymer/web-dynamic/v1/feed/topic")
                && "42".equals(r.url().queryParameter("topic_id"))) {
            pages.incrementAndGet();
            return "{\"code\":0,\"data\":{\"has_more\":false,\"topic_card_list\":[]}}";
        }
        if (dynamic ? path.equals("/x/polymer/web-dynamic/v1/feed/all")
                : (path.equals("/x/v2/reply/wbi/main") || path.equals("/x/v2/reply/main"))
                && Long.toString(OID).equals(r.url().queryParameter("oid"))) {
            int number = pages.incrementAndGet();
            if (append && number == 2) {
                try {
                    if (!releaseAppend.await(10, TimeUnit.SECONDS)) throw new AssertionError("append not released");
                } catch (InterruptedException interrupted) {
                    Thread.currentThread().interrupt();
                    throw new AssertionError(interrupted);
                }
            }
            return page(number);
        }
        return "{\"code\":-404}";
    }

    void run() throws Exception {
        exercise();
        // The phone also has space for completely visible dynamic rows (the real prefetch gate).
        if (Build.VERSION.SDK_INT == 29) {
            EndHintDeviceContract delayed = new EndHintDeviceContract(runner, dynamic);
            delayed.append = true;
            delayed.exercise();
        }
        if (dynamic) {
            EndHintDeviceContract topic = new EndHintDeviceContract(runner, true);
            topic.emptyTopic = true;
            topic.exercise();
        }
    }

    @SuppressWarnings("unchecked")
    private void exercise() throws Exception {
        Context context = runner.getTargetContext();
        assertTrue("emulator", "goldfish".equals(Build.HARDWARE) || "ranchu".equals(Build.HARDWARE));
        assertEquals("com.RobinNotBad.BiliClient.re.test", context.getPackageName());
        SharedPreferences prefs = SharedPreferencesUtil.getSharedPreferences();
        assertEquals(0L, prefs.getLong(SharedPreferencesUtil.mid, 0));
        assertTrue(prefs.getString(SharedPreferencesUtil.cookies, "").isEmpty());
        String key = TutorialProgress.guideKey(context.getResources().getStringArray(R.array.tutorial_list)[6]);
        boolean hadGuide = prefs.contains(key);
        int previous = prefs.getInt(key, 0);
        String baseline = "dynamic_update_baseline";
        boolean hadBaseline = prefs.contains(baseline);
        long previousBaseline = prefs.getLong(baseline, 0);
        String updates = SharedPreferencesUtil.DYNAMIC_UPDATE_NUM;
        boolean hadUpdates = prefs.contains(updates);
        int previousUpdates = prefs.getInt(updates, 0);
        Field field = NetWorkUtil.class.getDeclaredField("INSTANCE");
        field.setAccessible(true);
        AtomicReference<OkHttpClient> clients = (AtomicReference<OkHttpClient>) field.get(null);
        OkHttpClient fixture = new OkHttpClient.Builder().addInterceptor(chain -> {
            Request r = chain.request();
            return new Response.Builder().request(r).protocol(Protocol.HTTP_1_1).code(200).message("fixture")
                    .body(ResponseBody.create(MediaType.parse("application/json"), respond(r))).build();
        }).build();
        OkHttpClient original = clients.getAndSet(fixture);
        try {
            assertTrue(prefs.edit().putInt(key, Integer.MAX_VALUE).commit());
            Intent intent = new Intent(context, emptyTopic ? TopicDynamicActivity.class
                    : dynamic ? DynamicActivity.class : SettingRepliesActivity.class);
            if (emptyTopic) intent.putExtra("topicId", 42L).putExtra("name", "fixture");
            screen = runner.startActivitySync(intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK));
            main(() -> {
                if (dynamic) {
                    list = ((DynamicActivity) screen).recyclerView;
                    tip = screen.findViewById(R.id.loadMoreTip);
                } else {
                    FrameLayout host = new FrameLayout(screen);
                    host.setId(View.generateViewId());
                    screen.setContentView(host);
                    replies = ReplyFragment.newInstance(OID, 1, 18, -1, -1);
                    ((SettingRepliesActivity) screen).getSupportFragmentManager().beginTransaction()
                            .add(host.getId(), replies).commitNow();
                    list = replies.recyclerView;
                    tip = replies.requireView().findViewById(R.id.loadMoreTip);
                }
            });
            if (emptyTopic) {
                await("empty topic end", () -> screen.hasWindowFocus() && ((DynamicActivity) screen).bottom
                        && list.getAdapter() != null && list.getAdapter().getItemCount() == 0
                        && !list.hasPendingAdapterUpdates() && !list.canScrollVertically(1)
                        && tip.isShown() && screen.getString(R.string.load_more_no_more).contentEquals(tip.getText()));
                await("empty topic timeout", () -> tip.getVisibility() == View.GONE);
                assertEquals(1, pages.get());
                return;
            }
            if (append) {
                await("first page", () -> screen.hasWindowFocus() && list.getAdapter() != null
                        && list.getAdapter().getItemCount() >= 18 && !list.hasPendingAdapterUpdates()
                        && list.canScrollVertically(1));
                main(() -> list.scrollBy(0, 100000));
                await("second request", () -> pages.get() == 2);
                main(() -> list.scrollBy(0, -list.getHeight()));
                await("reading earlier rows", () -> list.canScrollVertically(-1) && list.canScrollVertically(1));
                releaseAppend.countDown();
            }
            await("terminal response with scrollable rows", () -> screen.hasWindowFocus()
                    && (dynamic ? ((DynamicActivity) screen).bottom : replies.bottom)
                    && list.getAdapter() != null && list.getAdapter().getItemCount() >= (append ? 36 : 18)
                    && !list.hasPendingAdapterUpdates() && list.canScrollVertically(1));
            FlingProbe probe = new FlingProbe();
            main(() -> {
                assertEquals("more rows remain below the viewport", View.GONE, tip.getVisibility());
                list.addOnScrollListener(probe);
                assertTrue("fast list fling", list.fling(0, 2400));
            });
            try {
                await("fast fling advanced with more content below", () -> probe.samples > 0);
                main(() -> {
                    list.stopScroll();
                    assertTrue(list.canScrollVertically(-1));
                    assertFalse("premature hint during fling", probe.premature);
                });
            } finally {
                main(() -> list.removeOnScrollListener(probe));
            }
            reachEnd("real end");
            main(() -> {
                list.scrollBy(0, -list.getHeight());
                assertTrue(list.canScrollVertically(1));
                assertEquals("leave end before timer", View.GONE, tip.getVisibility());
            });
            await("layout after retreat", () -> !list.isLayoutRequested() && list.canScrollVertically(1));
            reachEnd("return to end");
            await("end timeout", () -> tip.getVisibility() == View.GONE);
            assertEquals("scroll must not request more after terminal response", append ? 2 : 1, pages.get());
            System.out.println("END_HINT_VERIFIED " + (dynamic ? "dynamic" : "comments") + " pages=" + pages.get());
        } finally {
            releaseAppend.countDown();
            try {
                if (screen != null) main(screen::finish);
                runner.waitForIdleSync();
            } finally {
                boolean restored = clients.compareAndSet(fixture, original);
                SharedPreferences.Editor edit = prefs.edit();
                if (hadGuide) edit.putInt(key, previous); else edit.remove(key);
                if (dynamic) {
                    if (hadBaseline) edit.putLong(baseline, previousBaseline); else edit.remove(baseline);
                    if (hadUpdates) edit.putInt(updates, previousUpdates); else edit.remove(updates);
                }
                assertTrue(edit.commit());
                assertTrue("fixture still owned the client", restored);
            }
        }
    }

    private final class FlingProbe extends RecyclerView.OnScrollListener {
        int samples;
        boolean premature;
        @Override public void onScrolled(RecyclerView view, int dx, int dy) {
            if (dy > 0 && view.getScrollState() == RecyclerView.SCROLL_STATE_SETTLING
                    && view.canScrollVertically(1)) {
                samples++;
                premature |= tip.getVisibility() != View.GONE;
            }
        }
    }

    private void reachEnd(String name) {
        // Measure the original viewport before showing the sibling label shrinks the list.
        main(() -> {
            list.scrollBy(0, 100000);
            assertFalse("must exhaust actual scroll travel", list.canScrollVertically(1));
            RecyclerView.LayoutManager layout = list.getLayoutManager();
            View last = layout.findViewByPosition(list.getAdapter().getItemCount() - 1);
            assertNotNull(last);
            Rect bounds = new Rect();
            layout.getDecoratedBoundsWithMargins(last, bounds);
            assertTrue("last row reaches safe edge", bounds.bottom <= list.getHeight() - list.getPaddingBottom());
        });
        await(name, () -> tip.isShown() && screen.hasWindowFocus()
                && list.getScrollState() == RecyclerView.SCROLL_STATE_IDLE
                && screen.getString(R.string.load_more_no_more).contentEquals(tip.getText()));
    }

    private interface Check { boolean get(); }
    private void await(String name, Check condition) {
        long until = SystemClock.uptimeMillis() + 8000;
        boolean[] ok = {false};
        do {
            main(() -> ok[0] = condition.get());
            if (ok[0]) return;
            SystemClock.sleep(40);
        } while (SystemClock.uptimeMillis() < until);
        fail(name);
    }

    private void main(Runnable action) {
        Throwable[] failure = {null};
        runner.runOnMainSync(() -> {
            try { action.run(); } catch (Throwable t) { failure[0] = t; }
        });
        if (failure[0] != null) throw new AssertionError(failure[0]);
    }
}
