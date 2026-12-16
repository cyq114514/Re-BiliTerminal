package com.RobinNotBad.BiliClient.ui;

import android.content.SharedPreferences;
import android.os.SystemClock;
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
import com.RobinNotBad.BiliClient.activity.video.local.DownloadListActivity;
import com.RobinNotBad.BiliClient.util.ForegroundTicker;
import com.RobinNotBad.BiliClient.util.SearchHistoryStore;
import com.RobinNotBad.BiliClient.util.SharedPreferencesUtil;

import org.json.JSONArray;
import org.junit.Before;
import org.junit.Test;
import org.junit.runner.RunWith;
import java.lang.reflect.Field;
import java.util.concurrent.atomic.AtomicBoolean;
import static org.junit.Assert.*;
import static org.junit.Assume.assumeTrue;

/** 真正页面测试，只在独立离线的 AVD 使用虚构历史。 */
@RunWith(AndroidJUnit4.class)
public class P2LifecycleDeviceTest {
    @Before public void setup() {
        assumeTrue("1".equals(InstrumentationRegistry.getArguments().getString("p2_fixture")));
        SharedPreferencesUtil.getSharedPreferences().edit().putBoolean("setup", true)
                .putBoolean("crash_report_asked", true).putBoolean("crash_report_notice_121", true)
                .putBoolean("crash_report_enable", false).putBoolean("usage_stats_enable", false)
                .putBoolean("search_hot_enable", false).putBoolean("search_suggestions_enable", false)
                .putBoolean("search_default_content_enable", false).putInt("tutorial_ver_search", 999).commit();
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
