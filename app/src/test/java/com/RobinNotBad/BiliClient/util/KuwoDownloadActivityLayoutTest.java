package com.RobinNotBad.BiliClient.util;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertTrue;

import android.app.Activity;
import android.app.Application;
import android.content.Context;
import android.content.SharedPreferences;
import android.os.Looper;
import android.view.View;
import android.view.ViewGroup;

import androidx.test.core.app.ApplicationProvider;

import com.RobinNotBad.BiliClient.BiliTerminal;
import com.RobinNotBad.BiliClient.BuildConfig;
import com.RobinNotBad.BiliClient.R;
import com.RobinNotBad.BiliClient.ui.widget.RotaryNestedScrollView;
import com.RobinNotBad.BiliClient.ui.widget.RotaryRecyclerView;
import com.RobinNotBad.BiliClient.activity.music.KuwoDownloadActivity;

import org.json.JSONArray;
import org.json.JSONObject;
import org.junit.After;
import org.junit.Before;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.Robolectric;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.Shadows;
import org.robolectric.annotation.Config;
import org.robolectric.annotation.GraphicsMode;
import org.robolectric.annotation.Implementation;
import org.robolectric.annotation.Implements;

import java.io.File;
import java.io.FileOutputStream;
import java.nio.charset.StandardCharsets;

/**
 * 下载页布局回归：矮屏圆屏手表上整页可滚动（任务卡片 + 已下载列表一起滚），
 * 失败/中断任务显示在任务卡片里可点击重试，而不是被挤出屏幕或丢失。
 */
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@RunWith(RobolectricTestRunner.class)
@Config(application = Application.class, qualifiers = "w192dp-h192dp-round-xhdpi",
        shadows = KuwoDownloadActivityLayoutTest.InlineThreads.class)
public class KuwoDownloadActivityLayoutTest {

    @Implements(value = CenterThreadPool.class, isInAndroidSdk = false)
    public static class InlineThreads {
        @Implementation
        protected static void run(Runnable job) {
            job.run();
        }
    }

    private Context previous;
    private SharedPreferences previousPrefs;
    private SharedPreferences prefs;
    private File journal;

    @Before
    public void setup() throws Exception {
        previous = BiliTerminal.context;
        previousPrefs = SharedPreferencesUtil.sharedPreferences;
        Context app = ApplicationProvider.getApplicationContext();
        BiliTerminal.context = app;
        prefs = app.getSharedPreferences("kuwo_download_page_test", Context.MODE_PRIVATE);
        SharedPreferencesUtil.sharedPreferences = prefs;
        prefs.edit().clear().putBoolean("setup", true).putBoolean("crash_report_enabled_v2", false)
                .putString("last_version", BuildConfig.VERSION_NAME)
                .putBoolean(SharedPreferencesUtil.ASYNC_INFLATE_ENABLE, false)
                .putBoolean(ScreenProfile.KEY_ROUND_ENABLED, true).commit();
        KuwoDownloadManager.resetStateForTests();
        File dir = KuwoDownloadManager.baseDir(app);
        if (!dir.exists()) assertTrue(dir.mkdirs());
        journal = new File(dir, "pending_downloads.json");
        JSONArray array = new JSONArray();
        for (int i = 0; i < 4; i++) {
            long id = 2000L + i;
            JSONObject song = new JSONObject();
            song.put("id", id);
            song.put("name", "失败歌曲" + i);
            song.put("artist", "测试歌手");
            song.put("album", "");
            song.put("albumId", "");
            song.put("duration", 180);
            song.put("cover", "");
            song.put("qualities", new JSONArray());
            JSONObject entry = new JSONObject();
            entry.put("id", id);
            entry.put("song", song);
            entry.put("cache", false);
            entry.put("qualityKey", "320.mp3");
            entry.put("label", "320K MP3");
            entry.put("active", false);
            entry.put("error", "网络错误");
            array.put(entry);
        }
        try (FileOutputStream out = new FileOutputStream(journal)) {
            out.write(array.toString().getBytes(StandardCharsets.UTF_8));
        }
    }

    @After
    public void tearDown() {
        KuwoDownloadManager.resetStateForTests();
        if (journal != null && journal.exists()) journal.delete();
        prefs.edit().clear().commit();
        SharedPreferencesUtil.sharedPreferences = previousPrefs;
        BiliTerminal.context = previous;
    }

    @Test
    public void wholePageScrollsAndFailedTasksStayVisibleOnRoundWatch() {
        try (var controller = Robolectric.buildActivity(KuwoDownloadActivity.class).setup()) {
            Activity activity = controller.get();
            Shadows.shadowOf(Looper.getMainLooper()).idle();

            View scroll = activity.findViewById(R.id.pageScroll);
            assertTrue(scroll instanceof RotaryNestedScrollView);
            RotaryRecyclerView list = activity.findViewById(R.id.recyclerView);
            assertNotNull(list);
            assertFalse("内嵌列表不单独滚动，交给外层整页滚动", list.isNestedScrollingEnabled());

            View card = activity.findViewById(R.id.activeCard);
            assertEquals(View.VISIBLE, card.getVisibility());
            ViewGroup container = activity.findViewById(R.id.activeContainer);
            assertEquals(4, container.getChildCount());
            assertEquals("下载失败（4）",
                    ((android.widget.TextView) activity.findViewById(R.id.activeTitle)).getText().toString());

            View content = ((ViewGroup) scroll).getChildAt(0);
            assertTrue("内容高度应超过可视高度才能滚动：content=" + content.getHeight()
                    + " scroll=" + scroll.getHeight(), content.getHeight() > scroll.getHeight());
            assertTrue("矮屏圆屏应能下滑看到全部失败任务", scroll.canScrollVertically(1));
        }
    }
}
