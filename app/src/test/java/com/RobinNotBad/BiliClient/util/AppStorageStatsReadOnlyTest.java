package com.RobinNotBad.BiliClient.util;

import android.app.Application;
import android.content.Context;
import android.content.SharedPreferences;
import android.os.Environment;

import androidx.test.core.app.ApplicationProvider;
import com.RobinNotBad.BiliClient.BiliTerminal;

import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.annotation.Config;
import org.robolectric.shadows.ShadowEnvironment;

import java.io.File;
import java.io.FileOutputStream;

import static org.junit.Assert.*;

@RunWith(RobolectricTestRunner.class)
@Config(sdk = 33, application = Application.class)
public class AppStorageStatsReadOnlyTest {
    @Test public void storageStatisticsNeverMaintainNomedia() throws Exception {
        Context context = ApplicationProvider.getApplicationContext();
        ShadowEnvironment.setExternalStorageState(Environment.MEDIA_MOUNTED);
        SharedPreferences previous = SharedPreferencesUtil.sharedPreferences;
        Context previousContext = BiliTerminal.context;
        BiliTerminal.context = context;
        SharedPreferences prefs = context.getSharedPreferences("storage-read-only-test", Context.MODE_PRIVATE);
        SharedPreferencesUtil.sharedPreferences = prefs;
        try {
            File shared = Environment.getExternalStorageDirectory().getCanonicalFile();
            File video = new File(shared, "synthetic-stat-video");
            File picture = new File(shared, "synthetic-stat-picture");
            assertTrue(video.isDirectory() || video.mkdirs());
            File nomedia = new File(video, ".nomedia");
            assertFalse(nomedia.exists());
            File media = new File(video, "test.mp4");
            try (FileOutputStream out = new FileOutputStream(media)) { out.write(new byte[12]); }
            prefs.edit().putString("save_path_video", video.getPath())
                    .putString("save_path_pictures", picture.getPath())
                    .putBoolean("save_ban_gallery", true).commit();
            assertEquals(12, AppStorageStats.collect(context).videoBytes);
            assertFalse("打开只读统计不能创建 .nomedia", nomedia.exists());
            assertFalse("不存在的下载目录不能被创建", picture.exists());
            assertEquals(video, FileUtil.getVideoDownloadPath());
            assertTrue("常规下载路径调用仍按原开关创建 marker", nomedia.exists());
            prefs.edit().putBoolean("save_ban_gallery", false).commit();
            assertEquals(12, AppStorageStats.collect(context).videoBytes);
            assertTrue("关闭图库屏蔽也不能借统计页删除 .nomedia", nomedia.exists());
            assertEquals(12, media.length());
            assertEquals(video, FileUtil.getVideoDownloadPath());
            assertFalse("常规下载路径调用仍按原开关移除 marker", nomedia.exists());
        } finally {
            SharedPreferencesUtil.sharedPreferences = previous;
            BiliTerminal.context = previousContext;
        }
    }
}
