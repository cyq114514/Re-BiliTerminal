package com.RobinNotBad.BiliClient.ui;

import android.app.Instrumentation;
import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;
import android.os.Build;
import android.os.SystemClock;
import android.view.View;
import android.view.ViewGroup;
import android.widget.TextView;
import androidx.viewpager.widget.ViewPager;
import androidx.recyclerview.widget.RecyclerView;
import androidx.test.core.app.ActivityScenario;
import androidx.test.ext.junit.runners.AndroidJUnit4;
import androidx.test.platform.app.InstrumentationRegistry;

import com.RobinNotBad.BiliClient.R;
import com.RobinNotBad.BiliClient.activity.base.BaseActivity;
import com.RobinNotBad.BiliClient.activity.search.SearchActivity;
import com.RobinNotBad.BiliClient.activity.search.SearchMovieFragment;
import com.RobinNotBad.BiliClient.adapter.viewpager.ViewPagerFragmentAdapter;
import com.RobinNotBad.BiliClient.activity.video.JumpToPlayerActivity;
import com.RobinNotBad.BiliClient.activity.video.NoteActivity;
import com.RobinNotBad.BiliClient.activity.video.PublicVideoNotesActivity;
import com.RobinNotBad.BiliClient.activity.video.local.DownloadListActivity;
import com.RobinNotBad.BiliClient.api.NoteApi;
import com.RobinNotBad.BiliClient.api.PublicVideoNotesApi;
import com.RobinNotBad.BiliClient.model.Note;
import com.RobinNotBad.BiliClient.model.PlayerData;
import com.RobinNotBad.BiliClient.model.VideoInfo;
import com.RobinNotBad.BiliClient.ui.widget.recycler.ScreenCenterScroll;
import com.RobinNotBad.BiliClient.util.ForegroundTicker;
import com.RobinNotBad.BiliClient.util.SearchHistoryStore;
import com.RobinNotBad.BiliClient.util.SharedPreferencesUtil;

import org.json.JSONArray;
import org.json.JSONObject;
import org.junit.Before;
import org.junit.Test;
import org.junit.runner.RunWith;
import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.util.Arrays;
import java.util.List;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicReference;
import okhttp3.OkHttpClient;
import okhttp3.Protocol;
import okhttp3.Response;
import okhttp3.ResponseBody;

import static org.junit.Assert.*;
import static org.junit.Assume.assumeTrue;

/** 真正页面测试，只在独立离线的 AVD 使用虚构历史。 */
@RunWith(AndroidJUnit4.class)
public class P2LifecycleDeviceTest {
    @Before public void setup() {
        assumeTrue("1".equals(InstrumentationRegistry.getArguments().getString("p2_fixture")));
        SharedPreferencesUtil.getSharedPreferences().edit().putBoolean("setup", true)
                .putBoolean("crash_report_notice_v2", true).putBoolean("crash_report_notice_121", true)
                .putBoolean("crash_report_enabled_v2", false).putBoolean("usage_stats_enabled_v2", false)
                .putBoolean("search_hot_enable", false).putBoolean("search_suggestions_enable", false)
                .putBoolean("search_default_content_enable", false).putInt("tutorial_ver_search", 999).commit();
    }

    @Test
    public void pageEchoTipsRestoresMessageLayoutWhenTurnedOff() {
        Instrumentation instrumentation = InstrumentationRegistry.getInstrumentation();
        SharedPreferences prefs = SharedPreferencesUtil.getSharedPreferences();
        String tips = SharedPreferencesUtil.PAGE_ECHO_TIPS;
        String inset = SharedPreferencesUtil.SCREEN_CENTER_SCROLL_ENABLE;
        boolean hadTips = prefs.contains(tips);
        boolean oldTips = SharedPreferencesUtil.pageEchoTipsEnabled();
        boolean hadInset = prefs.contains(inset);
        boolean oldInset = SharedPreferencesUtil.getBoolean(inset, false);
        try {
            instrumentation.runOnMainSync(() -> {
                RecyclerView list = new RecyclerView(instrumentation.getTargetContext());
                list.setPadding(2, 3, 4, 5);
                list.setClipToPadding(true);
                assertTrue(prefs.edit().remove(tips).putBoolean(inset, true).commit());
                ScreenCenterScroll.applyMessageTips(list);
                assertEquals(3, list.getPaddingTop());
                assertEquals(0, list.getItemDecorationCount());

                assertTrue(prefs.edit().putBoolean(tips, true).commit());
                ScreenCenterScroll.applyMessageTips(list);
                ScreenCenterScroll.applyMessageTips(list);
                assertEquals(3 + ScreenCenterScroll.gapPixels(list.getResources()), list.getPaddingTop());
                assertEquals(5, list.getPaddingBottom());
                assertEquals(1, list.getItemDecorationCount());

                assertTrue(prefs.edit().putBoolean(tips, false).commit());
                ScreenCenterScroll.applyMessageTips(list);
                assertEquals(2, list.getPaddingLeft());
                assertEquals(3, list.getPaddingTop());
                assertEquals(4, list.getPaddingRight());
                assertEquals(5, list.getPaddingBottom());
                assertEquals(0, list.getItemDecorationCount());
                assertTrue(list.getClipToPadding());
            });
        } finally {
            SharedPreferences.Editor restore = prefs.edit();
            if (hadTips) restore.putBoolean(tips, oldTips); else restore.remove(tips);
            if (hadInset) restore.putBoolean(inset, oldInset); else restore.remove(inset);
            restore.commit();
        }
    }

    @Test(timeout = 35000)
    public void audioCapsuleTickerFollowsActualPageLifecycle() throws Exception {
        Field tickerField = BaseActivity.class.getDeclaredField("audioCapsuleTicker");
        tickerField.setAccessible(true);
        Field runningField = ForegroundTicker.class.getDeclaredField("running");
        runningField.setAccessible(true);
        try (ActivityScenario<DownloadListActivity> page = ActivityScenario.launch(DownloadListActivity.class)) {
            page.onActivity(a -> assertTrue(tickerRunning(a, tickerField, runningField)));
            WearHomeRoundTrip.run(page, a -> assertFalse(tickerRunning(a, tickerField, runningField)));
            page.onActivity(a -> assertTrue(tickerRunning(a, tickerField, runningField)));
        }
    }

    @Test(timeout = 30000)
    public void movieSearchTabFollowsBangumiAndOpensMovieResults() {
        SharedPreferences prefs = SharedPreferencesUtil.getSharedPreferences();
        String key = SharedPreferencesUtil.SEARCH_CATEGORY_SORT;
        String previous = prefs.getString(key, null);
        prefs.edit().putString(key, "video;user;bangumi;article;live").commit();
        try (ActivityScenario<SearchActivity> scenario = ActivityScenario.launch(SearchActivity.class)) {
            AtomicBoolean checked = new AtomicBoolean();
            long deadline = SystemClock.elapsedRealtime() + 10000L;
            do {
                scenario.onActivity(activity -> {
                    ViewGroup tabs = activity.findViewById(R.id.search_tabs);
                    if (tabs == null || tabs.getChildCount() == 0) return;
                    assertEquals(6, tabs.getChildCount());
                    assertEquals("用户", ((TextView) tabs.getChildAt(1)).getText().toString());
                    assertEquals("番剧", ((TextView) tabs.getChildAt(2)).getText().toString());
                    TextView movie = (TextView) tabs.getChildAt(3);
                    assertEquals("电影", movie.getText().toString());
                    ViewPager pager = activity.findViewById(R.id.viewPager);
                    ViewPagerFragmentAdapter adapter = (ViewPagerFragmentAdapter) pager.getAdapter();
                    if (adapter == null || adapter.getFragment(3) == null) return;
                    assertTrue(movie.performClick());
                    assertEquals(3, pager.getCurrentItem());
                    assertTrue(adapter.getFragment(3) instanceof SearchMovieFragment);
                    checked.set(true);
                });
                if (!checked.get()) SystemClock.sleep(50L);
            } while (!checked.get() && SystemClock.elapsedRealtime() < deadline);
            assertTrue("Movie search tab was not ready", checked.get());
        } finally {
            if (previous == null) prefs.edit().remove(key).commit();
            else prefs.edit().putString(key, previous).commit();
        }
    }

    @Test(timeout = 30000)
    public void publicNoteDetailOnDeviceRoutesOnlyKnownP2Time() throws Exception {
        assumeTrue(Build.VERSION.SDK_INT >= 26); // ActivityMonitor intent-capture hook.
        Instrumentation instrumentation = InstrumentationRegistry.getInstrumentation();
        Context context = instrumentation.getTargetContext();
        VideoInfo video = new VideoInfo();
        video.aid = 42;
        video.title = "Offline notes";
        video.cids.add(10L);
        video.cids.add(11L);
        video.pagenames.add("P1");
        video.pagenames.add("P2");
        Method detail = NoteActivity.class.getDeclaredMethod("publicDetail",
                Context.class, long.class, long.class, VideoInfo.class);
        detail.setAccessible(true);
        // An invalid public ID suppresses live requests; only the fetched content is replaced by a fixture.
        Intent intent = (Intent) detail.invoke(null, context, 42L, 0L, video);
        String content = "[{\"insert\":{\"tag\":{\"cid\":99,\"seconds\":4,\"title\":\"Unknown\"}}},"
                + "{\"insert\":{\"tag\":{\"cid\":11,\"seconds\":12,\"title\":\"P2\"}}}]";
        Note note = NoteApi.parseNoteDetail(new JSONObject().put("title", "Offline note")
                .put("content", content).put("arc", new JSONObject().put("oid", 42)));
        Method render = NoteActivity.class.getDeclaredMethod("renderNote", Note.class);
        render.setAccessible(true);
        AtomicReference<Intent> started = new AtomicReference<>();
        Instrumentation.ActivityMonitor monitor = new Instrumentation.ActivityMonitor() {
            @Override public Instrumentation.ActivityResult onStartActivity(Intent candidate) {
                if (candidate.getComponent() == null || !JumpToPlayerActivity.class.getName()
                        .equals(candidate.getComponent().getClassName())) return null;
                started.set(candidate);
                return new Instrumentation.ActivityResult(0, null);
            }
        };
        instrumentation.addMonitor(monitor);
        try (ActivityScenario<NoteActivity> page = ActivityScenario.launch(intent)) {
            AtomicBoolean checked = new AtomicBoolean();
            long deadline = SystemClock.elapsedRealtime() + 10000;
            do {
                page.onActivity(activity -> {
                    ViewGroup container = activity.findViewById(R.id.noteContainer);
                    if (container == null) return;
                    try { render.invoke(activity, note); }
                    catch (ReflectiveOperationException unavailable) { throw new AssertionError(unavailable); }
                    assertEquals(2, container.getChildCount());
                    View foreign = container.getChildAt(0);
                    View valid = container.getChildAt(1);
                    assertFalse(foreign.performClick());
                    assertNull(started.get());
                    assertTrue(valid.performClick());
                    Intent launch = started.get();
                    assertNotNull(launch);
                    PlayerData data = launch.getParcelableExtra("data");
                    assertNotNull(data);
                    assertEquals(42, data.aid);
                    assertEquals(11, data.cid);
                    assertEquals(1, data.currentPageIndex);
                    assertEquals(12000, data.forceProgressMs);
                    checked.set(true);
                });
                if (!checked.get()) SystemClock.sleep(50);
            } while (!checked.get() && SystemClock.elapsedRealtime() < deadline);
            assertTrue("Public note detail did not finish inflating", checked.get());
        } finally {
            instrumentation.removeMonitor(monitor);
        }
    }

    @Test(timeout = 35000)
    public void publicNoteListRetriesSamePageAndSkipsDuplicateOnlyPageOnDevice() throws Exception {
        List<Integer> requests = new CopyOnWriteArrayList<>();
        OkHttpClient fixture = new OkHttpClient.Builder().addInterceptor(chain -> {
            int page = Integer.parseInt(chain.request().url().queryParameter("pn"));
            requests.add(page);
            boolean fail = requests.equals(Arrays.asList(1, 2));
            String row = page == 3 ? "{\"cvid\":10,\"title\":\"New public note\"}"
                    : "{\"cvid\":9,\"title\":\"Original public note\"}";
            String json = "{\"code\":0,\"data\":{\"list\":[" + row
                    + "],\"page\":{\"num\":" + page + ",\"size\":20,\"total\":60}}}";
            return new Response.Builder().request(chain.request()).code(fail ? 503 : 200)
                    .message(fail ? "Fixture unavailable" : "OK").protocol(Protocol.HTTP_1_1)
                    .body(ResponseBody.create(null, fail ? "{}" : json)).build();
        }).build();
        Field client = PublicVideoNotesApi.class.getDeclaredField("anonymousClient");
        client.setAccessible(true);
        Object previous = client.get(null);
        client.set(null, fixture);
        Context context = InstrumentationRegistry.getInstrumentation().getTargetContext();
        VideoInfo info = new VideoInfo();
        info.aid = 42;
        try (ActivityScenario<PublicVideoNotesActivity> activity =
                     ActivityScenario.launch(PublicVideoNotesActivity.open(context, info))) {
            checkPublicNoteRow(activity, 1, context.getString(R.string.public_notes_more), true);
            checkPublicNoteRow(activity, 0, "Original public note", false);
            checkPublicNoteRow(activity, 1, context.getString(R.string.public_notes_retry), true);
            checkPublicNoteRow(activity, 1, "New public note", false);
            checkPublicNoteRow(activity, 0, "Original public note", false);
            assertEquals(Arrays.asList(1, 2, 2, 3), requests);
        } finally {
            client.set(null, previous);
        }
    }

    private static void checkPublicNoteRow(ActivityScenario<PublicVideoNotesActivity> scenario,
                                           int position, String expected, boolean click) {
        AtomicBoolean checked = new AtomicBoolean();
        long deadline = SystemClock.elapsedRealtime() + 5000;
        do {
            scenario.onActivity(activity -> {
                RecyclerView list = activity.findViewById(R.id.recyclerView);
                RecyclerView.ViewHolder holder = list.findViewHolderForAdapterPosition(position);
                if (holder == null) return;
                TextView title = holder.itemView.findViewById(R.id.public_note_title);
                if (!expected.contentEquals(title.getText())) return;
                if (click) assertTrue(holder.itemView.performClick());
                checked.set(true);
            });
            if (!checked.get()) SystemClock.sleep(50);
        } while (!checked.get() && SystemClock.elapsedRealtime() < deadline);
        assertTrue("Public notes row not rendered: " + expected, checked.get());
    }

    @Test(timeout = 35000)
    public void searchPageInflatesWithBoundedRestoredHistory() throws Exception {
        SharedPreferences prefs = SharedPreferencesUtil.getSharedPreferences();
        JSONArray seed = new JSONArray();
        for (int i = 0; i < 160; i++) seed.put("离线测试 " + i);
        prefs.edit().putString(SharedPreferencesUtil.search_history, seed.toString()).commit();
        try (ActivityScenario<SearchActivity> page = ActivityScenario.launch(SearchActivity.class)) {
            AtomicBoolean ready = new AtomicBoolean(false);
            long until = SystemClock.uptimeMillis() + 20000;
            do {
                page.onActivity(a -> {
                    RecyclerView list = a.findViewById(R.id.history_recyclerview);
                    if (list != null && list.getAdapter() != null) {
                        assertEquals(SearchHistoryStore.LIMIT, list.getAdapter().getItemCount());
                        ready.set(true);
                    }
                });
                if (!ready.get()) SystemClock.sleep(100);
            } while (!ready.get() && SystemClock.uptimeMillis() < until);
            assertTrue("搜索历史适配器应加载完成", ready.get());
        } finally {
            prefs.edit().remove(SharedPreferencesUtil.search_history).commit();
        }
    }

    private boolean tickerRunning(BaseActivity a, Field tickerField, Field runningField) {
        try {
            Object ticker = tickerField.get(a);
            assertNotNull("真实页面应挂载音频胶囊", ticker);
            return runningField.getBoolean(ticker);
        } catch (IllegalAccessException e) {
            throw new AssertionError(e);
        }
    }
}
