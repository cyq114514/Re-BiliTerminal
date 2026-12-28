package com.RobinNotBad.BiliClient.activity.settings;

import android.app.Application;
import android.content.Context;
import android.content.SharedPreferences;
import android.view.View;
import android.view.ViewGroup;
import android.widget.TextView;

import androidx.test.core.app.ApplicationProvider;

import com.RobinNotBad.BiliClient.BiliTerminal;
import com.RobinNotBad.BiliClient.R;
import com.RobinNotBad.BiliClient.util.AppStorageStats;
import com.RobinNotBad.BiliClient.util.CenterThreadPool;
import com.RobinNotBad.BiliClient.util.SharedPreferencesUtil;

import org.junit.After;
import org.junit.Before;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.Robolectric;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.annotation.Config;
import org.robolectric.annotation.Implementation;
import org.robolectric.annotation.Implements;
import org.robolectric.android.controller.ActivityController;
import org.robolectric.util.ReflectionHelpers;

import java.util.concurrent.atomic.AtomicBoolean;

import static org.junit.Assert.*;

/** The actual page renders partial/unreadable estimates and cancels its scan on exit. */
@RunWith(RobolectricTestRunner.class)
@Config(sdk = 33, application = Application.class, qualifiers = "w320dp-h320dp-xhdpi",
        shadows = StorageUsageActivityTest.Offline.class)
public class StorageUsageActivityTest {
    @Implements(value = CenterThreadPool.class, isInAndroidSdk = false)
    public static class Offline {
        @Implementation protected static void run(Runnable job) {}
    }

    private Context previousContext;
    private SharedPreferences previousPrefs;

    @Before public void setUp() {
        previousContext = BiliTerminal.context;
        previousPrefs = SharedPreferencesUtil.sharedPreferences;
        Context app = ApplicationProvider.getApplicationContext();
        BiliTerminal.context = app;
        SharedPreferences prefs = app.getSharedPreferences("storage-usage-ui-test", Context.MODE_PRIVATE);
        prefs.edit().clear().putBoolean("crash_report_enabled_v2", false).commit();
        SharedPreferencesUtil.sharedPreferences = prefs;
    }

    @After public void tearDown() {
        SharedPreferencesUtil.sharedPreferences = previousPrefs;
        BiliTerminal.context = previousContext;
    }

    @Test public void rowsSeparateCacheClassesAndNeverPresentUnavailableSpaceAsZero() {
        try (ActivityController<StorageUsageActivity> controller =
                     Robolectric.buildActivity(StorageUsageActivity.class).setup()) {
            StorageUsageActivity page = controller.get();
            AppStorageStats stats = AppStorageStats.collect(null);
            stats.imageCoverage = AppStorageStats.Coverage.PARTIAL;
            stats.audioCoverage = AppStorageStats.Coverage.COMPLETE;
            stats.otherCoverage = AppStorageStats.Coverage.PARTIAL;
            stats.cacheCoverage = AppStorageStats.Coverage.PARTIAL;
            stats.apkCoverage = AppStorageStats.Coverage.COMPLETE;
            stats.videoCoverage = AppStorageStats.Coverage.COMPLETE; // verified empty is 0B
            stats.imageBytes = 16L * 1024 * 1024;
            stats.audioBytes = 24L * 1024 * 1024;
            stats.otherBytes = 11L * 1024 * 1024;
            stats.cacheBytes = stats.imageBytes + stats.audioBytes + stats.otherBytes;
            stats.apkBytes = 7L * 1024 * 1024;
            page.renderStats(stats);
            String rows = allText(page.findViewById(R.id.storage_rows));
            assertTrue(rows.contains("统计状态\n部分结果"));
            assertTrue(rows.contains("其中：图片缓存\n已计 16.0MB"));
            assertTrue(rows.contains("其中：音频缓存\n24.0MB"));
            assertTrue(rows.contains("其中：其他缓存\n已计 11.0MB"));
            assertTrue(rows.contains("安装包\n7.0MB"));
            assertTrue(rows.contains("应用缓存\n已计 51.0MB"));
            assertTrue(rows.contains("视频缓存\n0B"));
            assertTrue(rows.contains("图片下载\n未取得"));
            assertTrue(rows.contains("可用空间\n未取得"));
            assertTrue(rows.contains("设备总空间\n未取得"));
            assertFalse(rows.contains("清理应用缓存"));
        }
    }

    @Test public void leavingPageCancelsPreviousScanAndReturningUsesNewOne() {
        try (ActivityController<StorageUsageActivity> controller =
                     Robolectric.buildActivity(StorageUsageActivity.class).setup()) {
            StorageUsageActivity page = controller.get();
            AtomicBoolean first = ReflectionHelpers.getField(page, "activeScan");
            assertNotNull(first);
            assertFalse(first.get());
            controller.pause().stop();
            assertTrue(first.get());
            assertNull(ReflectionHelpers.getField(page, "activeScan"));
            controller.restart().start().resume();
            AtomicBoolean next = ReflectionHelpers.getField(page, "activeScan");
            assertNotNull(next);
            assertNotSame(first, next);
            assertFalse(next.get());
            AppStorageStats stale = AppStorageStats.collect(null);
            stale.videoBytes = 999;
            stale.videoCoverage = AppStorageStats.Coverage.COMPLETE;
            page.acceptScan(first, stale);
            assertTrue(allText(page.findViewById(R.id.storage_rows)).contains("正在统计"));
            assertFalse(allText(page.findViewById(R.id.storage_rows)).contains("999B"));
            AppStorageStats fresh = AppStorageStats.collect(null);
            fresh.videoBytes = 321;
            fresh.videoCoverage = AppStorageStats.Coverage.COMPLETE;
            page.acceptScan(next, fresh);
            assertTrue(allText(page.findViewById(R.id.storage_rows)).contains("321B"));
        }
    }

    private static String allText(View root) {
        StringBuilder result = new StringBuilder();
        collectText(root, result);
        return result.toString();
    }

    private static void collectText(View view, StringBuilder out) {
        if (view instanceof TextView) out.append(((TextView) view).getText()).append('\n');
        else if (view instanceof ViewGroup) {
            ViewGroup group = (ViewGroup) view;
            for (int i = 0; i < group.getChildCount(); i++) collectText(group.getChildAt(i), out);
        }
    }
}
