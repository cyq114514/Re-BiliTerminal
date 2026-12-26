package com.RobinNotBad.BiliClient.activity.music;

import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

import android.app.Application;
import android.content.Context;
import android.content.SharedPreferences;
import android.os.Looper;
import android.widget.EditText;

import androidx.test.core.app.ApplicationProvider;

import com.RobinNotBad.BiliClient.BiliTerminal;
import com.RobinNotBad.BiliClient.BuildConfig;
import com.RobinNotBad.BiliClient.R;
import com.RobinNotBad.BiliClient.util.CenterThreadPool;
import com.RobinNotBad.BiliClient.util.ScreenProfile;
import com.RobinNotBad.BiliClient.util.SharedPreferencesUtil;

import org.junit.After;
import org.junit.Before;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.Robolectric;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.Shadows;
import org.robolectric.annotation.Config;
import org.robolectric.annotation.Implementation;
import org.robolectric.annotation.Implements;

import java.util.concurrent.TimeUnit;

/**
 * 音乐搜索页回归：输入停顿不再自动跳转搜索结果页（避免打字中途被自动搜索打断），
 * 仅保留搜索建议刷新与手动触发。
 */
@RunWith(RobolectricTestRunner.class)
@Config(application = Application.class, qualifiers = "w192dp-h192dp-round-xhdpi",
        shadows = MusicSearchNoAutoSearchTest.Offline.class)
public class MusicSearchNoAutoSearchTest {

    @Implements(value = CenterThreadPool.class, isInAndroidSdk = false)
    public static class Offline {
        @Implementation
        protected static void run(Runnable ignored) {
            // 不发真实网络请求（热搜/建议）
        }
    }

    private Context previous;
    private SharedPreferences previousPrefs;
    private SharedPreferences prefs;

    @Before
    public void setup() {
        previous = BiliTerminal.context;
        previousPrefs = SharedPreferencesUtil.sharedPreferences;
        Context app = ApplicationProvider.getApplicationContext();
        BiliTerminal.context = app;
        prefs = app.getSharedPreferences("music_search_auto_test", Context.MODE_PRIVATE);
        SharedPreferencesUtil.sharedPreferences = prefs;
        prefs.edit().clear().putBoolean("setup", true).putBoolean("crash_report_enabled_v2", false)
                .putString("last_version", BuildConfig.VERSION_NAME)
                .putBoolean(SharedPreferencesUtil.ASYNC_INFLATE_ENABLE, false)
                .putBoolean(ScreenProfile.KEY_ROUND_ENABLED, true).commit();
    }

    @After
    public void tearDown() {
        prefs.edit().clear().commit();
        SharedPreferencesUtil.sharedPreferences = previousPrefs;
        BiliTerminal.context = previous;
        com.RobinNotBad.BiliClient.util.MusicSearchHistory.clear(
                ApplicationProvider.getApplicationContext());
    }

    @Test
    public void typingThenPausingDoesNotAutoOpenSearchResults() {
        try (var controller = Robolectric.buildActivity(MusicSearchActivity.class).setup()) {
            MusicSearchActivity activity = controller.get();
            EditText input = activity.findViewById(R.id.keywordInput);
            input.setText("晴天");
            // 远超过原 0.9 秒自动搜索延时，仍应停留在搜索页
            Shadows.shadowOf(Looper.getMainLooper()).idleFor(2500, TimeUnit.MILLISECONDS);
            assertNull("输入后不应自动跳转搜索结果页", Shadows.shadowOf(activity).getNextStartedActivity());
            assertTrue(!activity.isFinishing());
            assertTrue(input.getText().toString().equals("晴天"));
        }
    }
}
