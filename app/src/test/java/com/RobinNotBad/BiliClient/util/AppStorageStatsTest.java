package com.RobinNotBad.BiliClient.util;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertTrue;

import android.app.Application;
import android.content.Context;
import android.content.SharedPreferences;

import androidx.test.core.app.ApplicationProvider;

import com.RobinNotBad.BiliClient.BiliTerminal;

import org.junit.After;
import org.junit.Before;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.annotation.Config;

import java.io.File;
import java.io.FileOutputStream;

/** 存储统计细分：图片缓存、音频缓存、嵌套在 update/ 下的安装包应正确归类（此前被混在应用缓存里）。 */
@RunWith(RobolectricTestRunner.class)
@Config(sdk = 33, application = Application.class)
public class AppStorageStatsTest {

    private Context context;
    private SharedPreferences prefs;
    private SharedPreferences previousPrefs;
    private Context previousContext;

    @Before
    public void setUp() {
        previousContext = BiliTerminal.context;
        previousPrefs = SharedPreferencesUtil.sharedPreferences;
        context = ApplicationProvider.getApplicationContext();
        BiliTerminal.context = context;
        prefs = context.getSharedPreferences("test_storage_stats", Context.MODE_PRIVATE);
        prefs.edit().clear().commit();
        SharedPreferencesUtil.sharedPreferences = prefs;
        File none = new File(context.getCacheDir(), "no-such-user-dir");
        prefs.edit().putString("save_path_video", new File(none, "video").getAbsolutePath())
                .putString("save_path_pictures", new File(none, "pictures").getAbsolutePath())
                .commit();
    }

    @After
    public void tearDown() {
        SharedPreferencesUtil.sharedPreferences = previousPrefs;
        BiliTerminal.context = previousContext;
        deleteTree(new File(context.getCacheDir(), "image_manager_disk_cache"));
        deleteTree(new File(context.getCacheDir(), "audio_cache_v2"));
        deleteTree(new File(context.getCacheDir(), "update"));
        deleteTree(new File(context.getCacheDir(), "lyrics"));
    }

    @Test
    public void collectSplitsImageAudioAndNestedUpdateApk() throws Exception {
        AppStorageStats before = AppStorageStats.collect(context);

        File image = write(new File(context.getCacheDir(), "image_manager_disk_cache/a.jpg"), 1024);
        File audio = write(new File(context.getCacheDir(), "audio_cache_v2/1.m4s"), 2048);
        File apk = write(new File(context.getCacheDir(),
                "update/Re-BiliTerminal-update9.9.9.apk"), 4096);
        File lyric = write(new File(context.getCacheDir(), "lyrics/a.json"), 512);
        assertTrue(image.exists() && audio.exists() && apk.exists() && lyric.exists());

        AppStorageStats after = AppStorageStats.collect(context);

        assertEquals("图片缓存应单独统计", before.imageBytes + 1024, after.imageBytes);
        assertEquals("音频缓存应单独统计", before.audioBytes + 2048, after.audioBytes);
        assertEquals("update/ 子目录里的安装包应计入安装包",
                before.apkBytes + 4096, after.apkBytes);
        assertEquals("应用缓存合计应扣除安装包并包含图片/音频/其他",
                before.cacheBytes + 1024 + 2048 + 512, after.cacheBytes);
    }

    private static File write(File file, int bytes) throws Exception {
        File parent = file.getParentFile();
        if (parent != null && !parent.isDirectory()) parent.mkdirs();
        FileOutputStream out = new FileOutputStream(file);
        try {
            out.write(new byte[bytes]);
        } finally {
            out.close();
        }
        return file;
    }

    private static void deleteTree(File file) {
        if (file == null || !file.exists()) return;
        try {
            if (file.isDirectory()) {
                File[] children = file.listFiles();
                if (children != null) for (File child : children) deleteTree(child);
            }
            file.delete();
        } catch (Throwable ignored) {
        }
    }
}
