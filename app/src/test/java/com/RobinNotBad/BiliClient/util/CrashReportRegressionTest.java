package com.RobinNotBad.BiliClient.util;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotSame;
import static org.junit.Assert.assertTrue;

import android.app.Application;
import android.content.Context;
import android.content.SharedPreferences;

import androidx.test.core.app.ApplicationProvider;

import com.RobinNotBad.BiliClient.activity.settings.SettingTerminalPlayerActivity;
import com.RobinNotBad.BiliClient.model.SettingSection;

import master.flame.danmaku.danmaku.model.Danmaku;
import master.flame.danmaku.danmaku.model.IDanmakuIterator;
import master.flame.danmaku.danmaku.model.IDanmakus;
import master.flame.danmaku.danmaku.model.android.Danmakus;

import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.annotation.Config;

import java.lang.reflect.Proxy;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicReference;

@RunWith(RobolectricTestRunner.class)
@Config(application = Application.class)
public class CrashReportRegressionTest {
    @Test
    public void muteModeMatchesBothSavedRadioOptionsAndOldNumericValues() {
        Context context = ApplicationProvider.getApplicationContext();
        SharedPreferences previous = SharedPreferencesUtil.sharedPreferences;
        SharedPreferences prefs = context.getSharedPreferences("mute-mode-test", Context.MODE_PRIVATE);
        SharedPreferencesUtil.sharedPreferences = prefs;
        String key = SharedPreferencesUtil.PLAYER_MUTE_MODE;
        try {
            SettingSection setting = SettingTerminalPlayerActivity.buildSections(context).stream()
                    .filter(row -> key.equals(row.id)).findFirst().orElseThrow(AssertionError::new);
            assertTrue(Boolean.parseBoolean(setting.defaultValue));
            assertTrue(SharedPreferencesUtil.getBoolean(key, true));
            prefs.edit().putBoolean(key, false).apply();
            assertFalse(SharedPreferencesUtil.getBoolean(key, true));
            prefs.edit().putBoolean(key, true).apply();
            assertTrue(SharedPreferencesUtil.getBoolean(key, true));
            prefs.edit().putInt(key, 1).apply();
            assertFalse(SharedPreferencesUtil.getBoolean(key, true));
            prefs.edit().putInt(key, 0).apply();
            assertTrue(SharedPreferencesUtil.getBoolean(key, true));
        } finally {
            SharedPreferencesUtil.sharedPreferences = previous;
        }
    }

    @Test
    public void unusedWindowIteratorIsNotReusedAfterAddingDanmaku() {
        Danmakus source = new Danmakus();
        Danmaku first = new Danmaku("first");
        first.time = 10;
        source.addItem(first);
        IDanmakus window = source.sub(0, 100);
        IDanmakuIterator unused = window.iterator();

        Danmaku second = new Danmaku("second");
        second.time = 20;
        source.addItem(second);

        IDanmakuIterator fresh = window.iterator();
        assertNotSame(unused, fresh);
        assertEquals(first, fresh.next());
        assertEquals(second, fresh.next());
        assertFalse(fresh.hasNext());
    }

    @Test
    public void sentinelWritesInOrderOffTheCallingThread() throws Exception {
        Context context = ApplicationProvider.getApplicationContext();
        SharedPreferences previous = SharedPreferencesUtil.sharedPreferences;
        SharedPreferences prefs = context.getSharedPreferences("player-sentinel-test", Context.MODE_PRIVATE);
        Thread caller = Thread.currentThread();
        CountDownLatch writes = new CountDownLatch(4);
        AtomicReference<Thread> diskThread = new AtomicReference<>();
        AtomicReference<Boolean> backgroundBeforeFinish = new AtomicReference<>();
        SharedPreferences tracked = (SharedPreferences) Proxy.newProxyInstance(
                SharedPreferences.class.getClassLoader(), new Class<?>[]{SharedPreferences.class},
                (proxy, method, args) -> {
                    if (!method.getName().equals("edit")) return method.invoke(prefs, args);
                    SharedPreferences.Editor editor = prefs.edit();
                    return Proxy.newProxyInstance(SharedPreferences.Editor.class.getClassLoader(),
                            new Class<?>[]{SharedPreferences.Editor.class}, (edit, operation, values) -> {
                                Object result = operation.invoke(editor, values);
                                if (operation.getName().equals("commit")) {
                                    diskThread.set(Thread.currentThread());
                                    if (writes.getCount() == 2) {
                                        backgroundBeforeFinish.set(prefs.getBoolean("play_sentinel_backgrounded", false));
                                    }
                                    writes.countDown();
                                }
                                return result == editor ? edit : result;
                            });
                });
        SharedPreferencesUtil.sharedPreferences = tracked;
        try {
            PlayerSentinel.begin("进入播放页");
            PlayerSentinel.stage("首帧就绪");
            PlayerSentinel.markBackgrounded(true);
            PlayerSentinel.finish();
            assertTrue("后台队列应完成四次有序写入", writes.await(5, TimeUnit.SECONDS));
            assertNotSame(caller, diskThread.get());
            assertEquals(Boolean.TRUE, backgroundBeforeFinish.get());
            assertFalse(prefs.contains("play_sentinel_active"));
            assertFalse(prefs.contains("play_sentinel_backgrounded"));
        } finally {
            SharedPreferencesUtil.sharedPreferences = previous;
        }
    }

    @Test
    public void anrTraceKeepsMainThreadAfterLongRuntimeStatistics() {
        String trace = "Subject: Input dispatching timed out\n" + "ART statistics\n".repeat(2000)
                + "\"main\" prio=5 tid=1 Blocked\n  at android.app.ActivityThread.main(ActivityThread.java:1)\n";
        String excerpt = ExitReasonCollector.limitAnrTrace(trace);
        assertTrue(excerpt.startsWith("Subject: Input dispatching timed out"));
        assertTrue(excerpt.contains("at android.app.ActivityThread.main"));
        assertTrue(excerpt.length() < 12050);
    }
}
