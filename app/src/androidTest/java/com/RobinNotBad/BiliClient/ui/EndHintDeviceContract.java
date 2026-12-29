package com.RobinNotBad.BiliClient.ui;

import android.app.Activity;
import android.app.Instrumentation;
import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;
import android.os.Build;
import android.os.SystemClock;
import android.view.View;
import android.widget.FrameLayout;
import android.widget.TextView;

import androidx.recyclerview.widget.RecyclerView;

import com.RobinNotBad.BiliClient.R;
import com.RobinNotBad.BiliClient.activity.dynamic.DynamicActivity;
import com.RobinNotBad.BiliClient.activity.reply.ReplyFragment;
import com.RobinNotBad.BiliClient.activity.settings.SettingRepliesActivity;
import com.RobinNotBad.BiliClient.helper.TutorialProgress;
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

import static org.junit.Assert.*;

/** Real page, adapter and RecyclerView. Only the HTTP transport is synthetic. */
final class EndHintDeviceContract {
    private static final long OID = 7000321;
    private final Instrumentation runner;
    private final boolean dynamic;
    private final AtomicInteger pages = new AtomicInteger();
    private Activity screen;
    private RecyclerView list;
    private ReplyFragment replies;
    private TextView tip;

    EndHintDeviceContract(Instrumentation runner, boolean dynamic) {
        this.runner = runner;
        this.dynamic = dynamic;
    }

    private String terminalPage() {
        StringBuilder rows = new StringBuilder();
        for (int i = 1; i <= 18; i++) {
            if (i > 1) rows.append(',');
            String text = "fixture " + i + "\\nsecond line\\nthird line";
            if (dynamic) {
                rows.append("{\"id_str\":\"").append(i).append("\",\"type\":\"DYNAMIC_TYPE_WORD\",")
                        .append("\"modules\":{\"module_author\":{\"name\":\"fixture\"},")
                        .append("\"module_dynamic\":{\"desc\":{\"text\":\"").append(text).append("\"}}}}");
            } else {
                rows.append("{\"rpid\":").append(i).append(",\"content\":{\"message\":\"")
                        .append(text).append("\"}}");
            }
        }
        return "{\"code\":0,\"data\":{" + (dynamic ? "\"has_more\":false,\"update_baseline\":-1,\"items\":["
                : "\"cursor\":{\"is_begin\":true,\"is_end\":true,\"all_count\":18},\"replies\":[") + rows + "]}}";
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
        if (dynamic ? path.equals("/x/polymer/web-dynamic/v1/feed/all")
                : (path.equals("/x/v2/reply/wbi/main") || path.equals("/x/v2/reply/main"))
                && Long.toString(OID).equals(r.url().queryParameter("oid"))) {
            pages.incrementAndGet();
            return terminalPage();
        }
        return "{\"code\":-404}";
    }

    @SuppressWarnings("unchecked")
    void run() throws Exception {
        Context context = runner.getTargetContext();
        assertTrue("emulator", "goldfish".equals(Build.HARDWARE) || "ranchu".equals(Build.HARDWARE));
        assertEquals("com.RobinNotBad.BiliClient.re.test", context.getPackageName());
        SharedPreferences prefs = SharedPreferencesUtil.getSharedPreferences();
        assertEquals(0L, prefs.getLong(SharedPreferencesUtil.mid, 0));
        assertTrue(prefs.getString(SharedPreferencesUtil.cookies, "").isEmpty());
        String key = TutorialProgress.guideKey(context.getResources().getStringArray(R.array.tutorial_list)[6]);
        boolean hadGuide = prefs.contains(key);
        int previous = prefs.getInt(key, 0);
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
            screen = runner.startActivitySync(new Intent(context, dynamic ? DynamicActivity.class
                    : SettingRepliesActivity.class).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK));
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
            await("terminal response with scrollable rows", () -> screen.hasWindowFocus()
                    && (dynamic ? ((DynamicActivity) screen).bottom : replies.bottom)
                    && list.getAdapter() != null && list.getAdapter().getItemCount() >= 18
                    && !list.hasPendingAdapterUpdates() && list.canScrollVertically(1));
            main(() -> {
                assertEquals("more rows remain below the viewport", View.GONE, tip.getVisibility());
                assertTrue("fast list fling", list.fling(0, 2400));
            });
            await("fling advanced", () -> list.canScrollVertically(-1));
            main(() -> {
                list.stopScroll();
                list.scrollBy(0, 100000);
            });
            await("real end", this::atEnd);
            main(() -> {
                list.scrollBy(0, -list.getHeight());
                assertTrue(list.canScrollVertically(1));
                assertEquals("leave end before timer", View.GONE, tip.getVisibility());
            });
            await("layout after retreat", () -> !list.isLayoutRequested() && list.canScrollVertically(1));
            main(() -> list.scrollBy(0, 100000));
            await("return to end", this::atEnd);
            await("end timeout", () -> tip.getVisibility() == View.GONE);
            assertEquals("scroll must not request more after terminal response", 1, pages.get());
            System.out.println("END_HINT_VERIFIED " + (dynamic ? "dynamic" : "comments") + " pages=1");
        } finally {
            try {
                if (screen != null) main(screen::finish);
                runner.waitForIdleSync();
            } finally {
                clients.compareAndSet(fixture, original);
                SharedPreferences.Editor edit = prefs.edit();
                if (hadGuide) edit.putInt(key, previous); else edit.remove(key);
                assertTrue(edit.commit());
            }
        }
    }

    private boolean atEnd() {
        return tip.isShown() && screen.hasWindowFocus() && list.getScrollState() == RecyclerView.SCROLL_STATE_IDLE
                && screen.getString(R.string.load_more_no_more).contentEquals(tip.getText());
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
