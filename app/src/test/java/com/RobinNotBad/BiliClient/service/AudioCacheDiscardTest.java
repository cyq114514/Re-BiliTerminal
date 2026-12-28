package com.RobinNotBad.BiliClient.service;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import android.app.Application;
import android.content.Context;

import androidx.test.core.app.ApplicationProvider;

import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.annotation.Config;

import java.io.File;
import java.io.FileOutputStream;
import java.lang.reflect.Field;

/** 音频缓存手动清理：没有活跃代理时清空目录；正在播放的曲目文件名保护判定。 */
@RunWith(RobolectricTestRunner.class)
@Config(sdk = 33, application = Application.class)
public class AudioCacheDiscardTest {

    @Test
    public void isPlayingFileProtectsOnlyThePlayingTrack() {
        assertTrue(AudioCacheProxy.isPlayingFile(77, "77.m4s"));
        assertFalse("别的曲目不保护", AudioCacheProxy.isPlayingFile(77, "88.m4s"));
        assertFalse("没有正在播放的曲目时不保护任何文件", AudioCacheProxy.isPlayingFile(0, "0.m4s"));
        assertFalse(AudioCacheProxy.isPlayingFile(77, null));
    }

    @Test
    public void discardCacheRemovesFilesWhenNoProxyInstanceExists() throws Exception {
        Field instanceField = AudioCacheProxy.class.getDeclaredField("instance");
        instanceField.setAccessible(true);
        Object previous = instanceField.get(null);
        instanceField.set(null, null);
        try {
            Context context = ApplicationProvider.getApplicationContext();
            File dir = new File(context.getCacheDir(), "audio_cache_v2");
            assertTrue(dir.isDirectory() || dir.mkdirs());
            File first = write(new File(dir, "77.m4s"), 100);
            File second = write(new File(dir, "88.m4s"), 200);

            long freed = AudioCacheProxy.discardCache(context);

            assertFalse(first.exists());
            assertFalse(second.exists());
            assertTrue("释放体积至少为两个文件大小之和", freed >= 300);
        } finally {
            instanceField.set(null, previous);
        }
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
}
