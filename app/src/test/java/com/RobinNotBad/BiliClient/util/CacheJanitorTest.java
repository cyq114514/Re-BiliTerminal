package com.RobinNotBad.BiliClient.util;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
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
import java.io.IOException;
import java.lang.reflect.Field;

/**
 * 缓存管家：过期临时缓存按 TTL 清理；已安装版本的更新包立即回收；下载中跳过 update；
 * 手动清理清空临时目录但保留最近一小时的暂存文件；关掉开关后完全不删；Glide/音频缓存目录不动。
 */
@RunWith(RobolectricTestRunner.class)
@Config(sdk = 33, application = Application.class)
public class CacheJanitorTest {

    private static final long MINUTE = 60L * 1000L;
    private static final long HOUR = 60L * MINUTE;
    private static final long DAY = 24L * HOUR;

    private Context context;
    private SharedPreferences prefs;
    private SharedPreferences previous;
    private long now;

    @Before
    public void setUp() {
        previous = SharedPreferencesUtil.sharedPreferences;
        context = ApplicationProvider.getApplicationContext();
        prefs = context.getSharedPreferences("test_cache_janitor", Context.MODE_PRIVATE);
        prefs.edit().clear().commit();
        SharedPreferencesUtil.sharedPreferences = prefs;
        now = 1_700_000_000_000L;
    }

    @After
    public void tearDown() {
        SharedPreferencesUtil.sharedPreferences = previous;
        deleteTree(new File(context.getCacheDir(), "lyrics"));
        deleteTree(new File(context.getCacheDir(), "third_danmaku"));
        deleteTree(new File(context.getCacheDir(), "incoming_video"));
        deleteTree(new File(context.getCacheDir(), "audio_cache"));
        deleteTree(new File(context.getCacheDir(), "terminal"));
        deleteTree(new File(context.getCacheDir(), "update"));
        deleteTree(new File(context.getCacheDir(), "image_manager_disk_cache"));
        deleteTree(new File(context.getCacheDir(), "audio_cache_v2"));
        new File(context.getCacheDir(), "danmaku_pb_test").delete();
        new File(context.getCacheDir(), "lyrics_test.json").delete();
        try {
            File external = context.getExternalCacheDir();
            if (external != null) deleteTree(new File(external, "update"));
        } catch (Throwable ignored) {
        }
    }

    private File dir(String name) {
        File dir = new File(context.getCacheDir(), name);
        dir.mkdirs();
        return dir;
    }

    private File file(File dir, String name, long ageMs, int bytes) throws IOException {
        File target = new File(dir, name);
        FileOutputStream out = new FileOutputStream(target);
        try {
            out.write(new byte[bytes]);
        } finally {
            out.close();
        }
        assertTrue("设置修改时间失败: " + target, target.setLastModified(now - ageMs));
        return target;
    }

    @Test
    public void purgeExpiredRespectsTtlAndLeavesLruCachesAlone() throws Exception {
        File lyrics = dir("lyrics");
        File oldLyrics = file(lyrics, "old.json", 8 * DAY, 100);
        File freshLyrics = file(lyrics, "fresh.json", 2 * DAY, 50);
        File oldTopLyrics = file(context.getCacheDir(), "lyrics_old.json", 8 * DAY, 10);
        File freshTopLyrics = file(context.getCacheDir(), "lyrics_fresh.json", 2 * DAY, 10);

        File thirdDanmaku = dir("third_danmaku");
        File oldThird = file(thirdDanmaku, "old.xml", 8 * DAY, 200);
        File freshThird = file(thirdDanmaku, "fresh.xml", 6 * DAY, 100);

        File oldDanmaku = file(context.getCacheDir(), "danmaku_pb_1", 40 * MINUTE, 300);
        File freshDanmaku = file(context.getCacheDir(), "danmaku_pb_2", 10 * MINUTE, 100);

        File incoming = dir("incoming_video");
        File oldIncoming = file(incoming, "incoming-old.mp4", 2 * DAY, 500);
        File freshIncoming = file(incoming, "incoming-fresh.mp4", 30 * MINUTE, 100);

        File legacyAudio = dir("audio_cache");
        File oldLegacy = file(legacyAudio, "old.m4s", 8 * DAY, 400);
        File freshLegacy = file(legacyAudio, "fresh.part", 30 * MINUTE, 100);

        File terminal = dir("terminal");
        File oldTerminal = file(terminal, "old.txt", 2 * DAY, 60);
        File freshTerminal = file(terminal, "fresh.txt", 12 * HOUR, 20);

        File update = dir("update");
        File installed = UpdateManager.installedVersionApkFile(context);
        assertNotNull("测试环境应能读出当前安装版本用于更新包回收", installed);
        assertTrue(installed.getParentFile().mkdirs() || installed.getParentFile().isDirectory());
        File installedApk = file(installed.getParentFile(), installed.getName(), 0, 700);
        File oldApk = file(update, "old-version.apk", 2 * DAY, 800);
        File freshApk = file(update, "fresh-version.apk", 30 * MINUTE, 100);

        File imageCache = dir("image_manager_disk_cache");
        File imageSentinel = file(imageCache, "cover.jpg", 30 * DAY, 111);
        File audioCache = dir("audio_cache_v2");
        File audioSentinel = file(audioCache, "77.m4s", 30 * DAY, 222);

        long freed = CacheJanitor.purgeExpired(context, now);

        assertFalse("过期歌词应删除", oldLyrics.exists());
        assertTrue("7 天内的歌词保留", freshLyrics.exists());
        assertFalse("历史顶层歌词缓存应删除", oldTopLyrics.exists());
        assertTrue(freshTopLyrics.exists());
        assertFalse("超过 7 天的第三方弹幕应删除", oldThird.exists());
        assertTrue(freshThird.exists());
        assertFalse("超过 30 分钟的播放页弹幕应删除", oldDanmaku.exists());
        assertTrue(freshDanmaku.exists());
        assertFalse("超过 24 小时的导入视频临时文件应删除", oldIncoming.exists());
        assertTrue("最近一小时的导入临时文件保留", freshIncoming.exists());
        assertFalse("超过 7 天的旧音频缓冲应删除", oldLegacy.exists());
        assertTrue("最近一小时的旧音频缓冲保留", freshLegacy.exists());
        assertFalse("超过 24 小时的日志导出临时文件应删除", oldTerminal.exists());
        assertTrue(freshTerminal.exists());
        assertFalse("已安装版本对应的更新包应立即回收", installedApk.exists());
        assertFalse("超过 24 小时的更新包应删除", oldApk.exists());
        assertTrue("刚下载 30 分钟的更新包保留", freshApk.exists());
        assertTrue("Glide 图片缓存目录不归缓存管家清理", imageSentinel.exists());
        assertTrue("音频缓存目录由 LRU 管理，不归缓存管家清理", audioSentinel.exists());

        long expected = 100 + 10 + 200 + 300 + 500 + 400 + 60 + 700 + 800;
        assertEquals("释放体积应等于被删文件大小之和", expected, freed);
    }

    @Test
    public void purgeExpiredSkipsUpdateDirectoryWhileDownloadActive() throws Exception {
        File update = dir("update");
        File oldApk = file(update, "old-version.apk", 2 * DAY, 800);
        Field active = UpdateManager.class.getDeclaredField("downloadActive");
        active.setAccessible(true);
        active.setBoolean(null, true);
        try {
            long freed = CacheJanitor.purgeExpired(context, now);
            assertTrue("下载中必须跳过 update 目录，避免删掉正在续传的包", oldApk.exists());
            assertEquals(0L, freed);
        } finally {
            active.setBoolean(null, false);
        }
        long freed = CacheJanitor.purgeExpired(context, now);
        assertFalse("下载结束后过期包应被清理", oldApk.exists());
        assertEquals(800L, freed);
    }

    @Test
    public void purgeTemporaryClearsRegenerableFilesButGuardsRecentScratch() throws Exception {
        File lyrics = dir("lyrics");
        File lyric = file(lyrics, "now.json", 1 * MINUTE, 100);
        File incoming = dir("incoming_video");
        File recentIncoming = file(incoming, "incoming-recent.mp4", 5 * MINUTE, 100);
        File oldIncoming = file(incoming, "incoming-old.mp4", 2 * HOUR, 100);
        File legacyAudio = dir("audio_cache");
        File recentLegacy = file(legacyAudio, "recent.m4s", 5 * MINUTE, 100);
        File oldLegacy = file(legacyAudio, "old.m4s", 2 * HOUR, 100);
        File terminal = dir("terminal");
        File export = file(terminal, "export.txt", 1 * MINUTE, 100);
        File third = dir("third_danmaku");
        File thirdFile = file(third, "ep.xml", 1 * MINUTE, 100);
        File danmaku = file(context.getCacheDir(), "danmaku_pb_test", 1 * MINUTE, 100);
        File update = dir("update");
        File freshApk = file(update, "fresh-version.apk", 30 * MINUTE, 100);
        File oldApk = file(update, "old-version.apk", 2 * HOUR, 100);
        File imageCache = dir("image_manager_disk_cache");
        File imageSentinel = file(imageCache, "cover.jpg", 30 * DAY, 111);
        File audioCache = dir("audio_cache_v2");
        File audioSentinel = file(audioCache, "77.m4s", 30 * DAY, 222);

        long freed = CacheJanitor.purgeTemporary(context, now);

        assertFalse("歌词目录手动清理全清", lyric.exists());
        assertTrue("最近一小时的导入临时文件保留", recentIncoming.exists());
        assertFalse("较早的导入临时文件清理", oldIncoming.exists());
        assertTrue("最近一小时的旧音频缓冲保留", recentLegacy.exists());
        assertFalse(oldLegacy.exists());
        assertFalse("日志导出临时文件清理", export.exists());
        assertFalse("第三方弹幕缓存清理", thirdFile.exists());
        assertFalse("播放页弹幕缓存清理", danmaku.exists());
        assertTrue("最近一小时的更新包保留", freshApk.exists());
        assertFalse("较早的更新包清理", oldApk.exists());
        assertTrue(imageSentinel.exists());
        assertTrue(audioSentinel.exists());
        assertEquals("手动清理释放体积应为被删文件之和", 700L, freed);
    }

    @Test
    public void autoCleanSwitchOffLeavesEverythingAlone() throws Exception {
        File lyrics = dir("lyrics");
        File oldLyric = file(lyrics, "old.json", 8 * DAY, 100);

        prefs.edit().putBoolean(SharedPreferencesUtil.CACHE_AUTO_CLEAN, false).commit();
        assertEquals("开关关闭时不做任何清理", 0L, CacheJanitor.runIfEnabled(context));
        assertTrue(oldLyric.exists());

        prefs.edit().remove(SharedPreferencesUtil.CACHE_AUTO_CLEAN).commit();
        assertTrue("默认开启：移除键后应执行清理",
                CacheJanitor.runIfEnabled(context) > 0);
        // runIfEnabled 使用真实当前时间；上面文件 mtime 基于 now=2023，肯定过期
        assertFalse(oldLyric.exists());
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
