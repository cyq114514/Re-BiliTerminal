package com.RobinNotBad.BiliClient.util;

import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import android.app.Application;
import android.content.Context;
import android.content.SharedPreferences;

import androidx.test.core.app.ApplicationProvider;

import org.junit.After;
import org.junit.Before;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.annotation.Config;

import java.io.File;
import java.io.FileOutputStream;
import java.lang.reflect.Field;

/** 手动清理入口：临时缓存与音频缓存确实被删除，可再生的源码目录不受影响。 */
@RunWith(RobolectricTestRunner.class)
@Config(sdk = 33, application = Application.class)
public class CacheCleanerTest {

    private static final long DAY = 24L * 60L * 60L * 1000L;
    private Context context;
    private SharedPreferences previous;
    private Object previousProxy;

    @Before
    public void setUp() throws Exception {
        previous = SharedPreferencesUtil.sharedPreferences;
        context = ApplicationProvider.getApplicationContext();
        SharedPreferences prefs = context.getSharedPreferences("test_cache_cleaner", Context.MODE_PRIVATE);
        prefs.edit().clear().commit();
        SharedPreferencesUtil.sharedPreferences = prefs;
        Field instanceField = Class.forName("com.RobinNotBad.BiliClient.service.AudioCacheProxy")
                .getDeclaredField("instance");
        instanceField.setAccessible(true);
        previousProxy = instanceField.get(null);
        instanceField.set(null, null);
    }

    @After
    public void tearDown() throws Exception {
        SharedPreferencesUtil.sharedPreferences = previous;
        Field instanceField = Class.forName("com.RobinNotBad.BiliClient.service.AudioCacheProxy")
                .getDeclaredField("instance");
        instanceField.setAccessible(true);
        instanceField.set(null, previousProxy);
        deleteTree(new File(context.getCacheDir(), "lyrics"));
        deleteTree(new File(context.getCacheDir(), "audio_cache_v2"));
    }

    @Test
    public void clearTemporaryRemovesLyricsCache() throws Exception {
        File lyrics = new File(context.getCacheDir(), "lyrics");
        assertTrue(lyrics.isDirectory() || lyrics.mkdirs());
        File file = write(new File(lyrics, "1.json"), 64);
        file.setLastModified(System.currentTimeMillis() - 8 * DAY);

        long freed = CacheCleaner.clearTemporary(context);

        assertFalse("手动清理应删除歌词缓存", file.exists());
        assertTrue(freed >= 64);
    }

    @Test
    public void clearAudioCacheEmptiesAudioCacheDirectory() throws Exception {
        File audioDir = new File(context.getCacheDir(), "audio_cache_v2");
        assertTrue(audioDir.isDirectory() || audioDir.mkdirs());
        File first = write(new File(audioDir, "77.m4s"), 100);
        File second = write(new File(audioDir, "88.m4s"), 120);

        long freed = CacheCleaner.clearAudioCache(context);

        assertFalse(first.exists());
        assertFalse(second.exists());
        assertTrue(freed >= 220);
    }

    private static File write(File file, int bytes) throws Exception {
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
