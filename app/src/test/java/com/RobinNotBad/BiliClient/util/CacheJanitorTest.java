package com.RobinNotBad.BiliClient.util;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

import android.app.Application;
import android.content.Context;
import android.content.ContextWrapper;
import android.content.SharedPreferences;
import android.view.LayoutInflater;
import android.view.View;
import android.widget.CompoundButton;

import androidx.appcompat.view.ContextThemeWrapper;
import androidx.test.core.app.ApplicationProvider;

import com.RobinNotBad.BiliClient.BiliTerminal;
import com.RobinNotBad.BiliClient.R;
import com.RobinNotBad.BiliClient.activity.settings.DownloadStorageSettingsActivity;
import com.RobinNotBad.BiliClient.adapter.SettingsAdapter;
import com.RobinNotBad.BiliClient.model.SettingSection;

import org.junit.After;
import org.junit.Before;
import org.junit.Rule;
import org.junit.Test;
import org.junit.rules.TemporaryFolder;
import org.junit.runner.RunWith;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.annotation.Config;

import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.RandomAccessFile;
import java.lang.reflect.Method;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.FutureTask;
import java.util.concurrent.TimeUnit;
import java.nio.file.Files;
import java.nio.file.attribute.PosixFilePermission;
import java.util.EnumSet;
import java.util.Set;

/** Strict opt-in, owner-lock and filename tests for private network lyric cleanup. */
@RunWith(RobolectricTestRunner.class)
@Config(sdk = 33, application = Application.class)
public class CacheJanitorTest {

    private static final long MINUTE = 60L * 1000L;
    private static final long HOUR = 60L * MINUTE;
    private static final long DAY = 24L * 60L * MINUTE;
    /** 固定「现在」（2023-11-14）：文件 mtime 都设在它附近，边界可以精确到毫秒。 */
    private static final long NOW = 1_700_000_000_000L;

    @Rule public TemporaryFolder temporary = new TemporaryFolder();

    private Context context;
    private SharedPreferences prefs;
    private SharedPreferences previous;
    private Context previousContext;

    @Before
    public void setUp() {
        previous = SharedPreferencesUtil.sharedPreferences;
        previousContext = BiliTerminal.context;
        Context app = ApplicationProvider.getApplicationContext();
        // macOS may have a system temporary-directory alias; production rejects
        // aliases, and tests that exercise the positive path use a canonical root.
        context = new ContextWrapper(app) {
            @Override public Context getApplicationContext() { return this; }
            @Override public File getCacheDir() {
                try {
                    return super.getCacheDir().getCanonicalFile();
                } catch (IOException e) {
                    throw new AssertionError(e);
                }
            }
        };
        BiliTerminal.context = context;
        prefs = context.getSharedPreferences("test_cache_janitor", Context.MODE_PRIVATE);
        prefs.edit().clear().commit();
        SharedPreferencesUtil.sharedPreferences = prefs;
    }

    @After
    public void tearDown() {
        SharedPreferencesUtil.sharedPreferences = previous;
        BiliTerminal.context = previousContext;
        // runIfEnabled 用的是 Robolectric 真实 cacheDir，逐项清掉本类可能创建的条目
        File cache = context.getCacheDir();
        deleteTree(new File(cache, "lyrics"));
        deleteTree(new File(cache, "third_danmaku"));
        deleteTree(new File(cache, "other"));
        for (String name : new String[]{"lyrics_1.json", "lyrics_5678.json", "danmaku_pb_1_3600", "danmaku.xml"}) {
            new File(cache, name).delete();
        }
    }

    // Retain the three already-required #362 method identities. Their former
    // assertions expected broad deletion; the safety contract now preserves
    // those files and verifies only the producer-owned, expired network lyric.
    @Test
    public void purgeExpiredRespectsTtlAndLeavesLruCachesAlone() throws Exception {
        purgeExpiredOnlyTouchesNetworkLyricsAndNothingForbidden();
    }

    @Test
    public void autoCleanIsOffByDefaultAndRunsWhenExplicitlyEnabled() throws Exception {
        switchDefaultsOffAndOnlyExplicitOptInPurges();
    }

    @Test
    public void purgeExpiredSkipsUpdateDirectoryWhileDownloadActive() throws Exception {
        File cache = cacheRoot();
        File internal = file(new File(cache, "update"), "old-version.apk", NOW - 8 * DAY, 8);
        File externalRoot = cacheRoot();
        File external = file(new File(externalRoot, "update"), "legacy.apk", NOW - 8 * DAY, 9);
        Context fixture = new ContextWrapper(context) {
            @Override public Context getApplicationContext() { return this; }
            @Override public File getCacheDir() { return cache; }
            @Override public File getExternalCacheDir() { return externalRoot; }
        };
        java.lang.reflect.Field active = UpdateManager.class.getDeclaredField("downloadActive");
        active.setAccessible(true);
        boolean previousActive = active.getBoolean(null);
        prefs.edit().putBoolean(SharedPreferencesUtil.CACHE_AUTO_CLEAN, true).commit();
        try {
            for (boolean downloading : new boolean[]{true, false}) {
                active.setBoolean(null, downloading);
                assertEquals(0L, CacheJanitor.runIfEnabled(fixture));
                assertTrue(internal.isFile());
                assertTrue(external.isFile());
                assertEquals(8L, internal.length());
                assertEquals(9L, external.length());
            }
        } finally {
            active.setBoolean(null, previousActive);
        }
    }

    // ---------------------------------------------------------------- 正向：开关与范围

    @Test
    public void switchDefaultsOffAndOnlyExplicitOptInPurges() throws Exception {
        File lyrics = realDir("lyrics");
        File expiredLyric = realFile(lyrics, "1.json", System.currentTimeMillis() - 8 * DAY, 100);

        assertFalse("未设置时必须按默认关闭处理",
                SharedPreferencesUtil.getBoolean(SharedPreferencesUtil.CACHE_AUTO_CLEAN, false));
        assertEquals("SettingSchema 必须把默认值登记为 false", Boolean.FALSE,
                SettingSchema.rule(SharedPreferencesUtil.CACHE_AUTO_CLEAN).initial);
        assertEquals("默认关闭：runIfEnabled 不做任何清理", 0L, CacheJanitor.runIfEnabled(context));
        assertTrue(expiredLyric.isFile());

        prefs.edit().putBoolean(SharedPreferencesUtil.CACHE_AUTO_CLEAN, false).commit();
        assertEquals("显式关闭时不做任何清理", 0L, CacheJanitor.runIfEnabled(context));
        assertTrue(expiredLyric.isFile());

        prefs.edit().putString(SharedPreferencesUtil.CACHE_AUTO_CLEAN, "garbage").commit();
        assertEquals("值类型损坏（非 true/false）时必须按关闭处理", 0L, CacheJanitor.runIfEnabled(context));
        assertTrue(expiredLyric.isFile());

        prefs.edit().putString(SharedPreferencesUtil.CACHE_AUTO_CLEAN, "true").commit();
        assertEquals("字符串 true 不是显式布尔开关", 0L, CacheJanitor.runIfEnabled(context));
        assertTrue(expiredLyric.isFile());

        prefs.edit().putBoolean(SharedPreferencesUtil.CACHE_AUTO_CLEAN, true).commit();
        assertEquals("开启后应回收过期歌词", 100L, CacheJanitor.runIfEnabled(context));
        assertFalse(expiredLyric.exists());
    }

    @Test
    public void settingsPageSwitchIsTheRealGate() throws Exception {
        File lyrics = realDir("lyrics");
        File expiredLyric = realFile(lyrics, "1.json", System.currentTimeMillis() - 8 * DAY, 100);
        SettingSection entry = null;
        for (SettingSection section : DownloadStorageSettingsActivity.buildSections(context)) {
            if (SharedPreferencesUtil.CACHE_AUTO_CLEAN.equals(section.id)) entry = section;
        }
        assertNotNull("「下载与存储」必须有这个开关", entry);
        assertEquals("switch", entry.type);
        assertEquals("默认值必须是 false", "false", entry.defaultValue);

        View row = LayoutInflater.from(new ContextThemeWrapper(context, R.style.Theme_BiliClient))
                .inflate(R.layout.cell_setting_switch, null, false);
        SettingsAdapter.SwitchHolder holder = new SettingsAdapter.SwitchHolder(row);
        holder.bind(entry);
        CompoundButton toggle = row.findViewById(R.id.setting_switch);
        assertFalse("新装用户开关应为关", toggle.isChecked());
        assertEquals(0L, CacheJanitor.runIfEnabled(context));
        assertTrue("关闭时不删", expiredLyric.isFile());

        toggle.performClick();
        assertTrue(SharedPreferencesUtil.getBoolean(SharedPreferencesUtil.CACHE_AUTO_CLEAN, false));
        assertEquals("打开后回收", 100L, CacheJanitor.runIfEnabled(context));
        assertFalse(expiredLyric.exists());

        toggle.performClick();
        assertFalse(SharedPreferencesUtil.getBoolean(SharedPreferencesUtil.CACHE_AUTO_CLEAN, true));
    }

    @Test
    public void purgeExpiredOnlyTouchesNetworkLyricsAndNothingForbidden() throws Exception {
        File cache = cacheRoot();
        File lyrics = new File(cache, "lyrics");
        File oldLyric = file(lyrics, "1.json", NOW - 8 * DAY, 100);
        File freshLyric = file(lyrics, "2.json", NOW - 2 * DAY, 50);
        File oldRootLyric = file(cache, "lyrics_3.json", NOW - 8 * DAY, 10);
        File[] forbidden = {
                file(lyrics, "keep-owner-note.txt", NOW - 400 * DAY, 1),
                file(lyrics, "lyrics.json", NOW - 400 * DAY, 1),
                file(new File(cache, "third_danmaku"), "keep-owner-note.txt", NOW - 400 * DAY, 1),
                file(new File(cache, "third_danmaku"), "abc_12.xml", NOW - 400 * DAY, 1),
                file(new File(cache, "third_danmaku"), "def_34.xml.tmp", NOW - 400 * DAY, 1),
                file(cache, "danmaku_pb_1_3600", NOW - 400 * DAY, 1),
                file(cache, "danmaku_pb_1_3600.tmp", NOW - 400 * DAY, 1),
                file(cache, "danmaku_pb_keep-owner-note.txt", NOW - 400 * DAY, 1),
                file(cache, "lyrics_backup.json", NOW - 400 * DAY, 1),
                file(lyrics, "1.json.tmp", NOW - 400 * DAY, 1),
                file(cache, "lyrics_1.json.part", NOW - 400 * DAY, 1),
                file(new File(cache, "incoming_video"), "incoming-123.mp4", NOW - 400 * DAY, 1),
                file(new File(cache, "audio_cache"), "123.part", NOW - 400 * DAY, 1),
                file(new File(cache, "audio_cache"), "123.m4s", NOW - 400 * DAY, 1),
                file(new File(cache, "audio_cache_v2"), "123.m4s", NOW - 400 * DAY, 1),
                file(cache, "ugc-mp4-7.part", NOW - 400 * DAY, 1),
                file(new File(cache, "terminal"), "rebili-log-20230101-000000.txt", NOW - 400 * DAY, 1),
                file(new File(cache, "update"), "ReBiliTerminal-update-1.0.0.apk", NOW - 400 * DAY, 1),
                file(new File(cache, "image_manager_disk_cache"), "cover.jpg", NOW - 400 * DAY, 1),
                file(new File(cache, "downloads"), "lyrics.json", NOW - 400 * DAY, 1),
                file(cache, "danmaku.xml", NOW - 400 * DAY, 1),
                file(new File(cache, "other"), "lyrics_9.json", NOW - 400 * DAY, 1),
                file(new File(cache, "other"), "danmaku_pb_1_3600", NOW - 400 * DAY, 1),
        };
        assertEquals(110L, CacheJanitor.purgeExpired(cache, NOW));
        assertFalse(oldLyric.exists());
        assertFalse(oldRootLyric.exists());
        assertTrue(freshLyric.isFile());
        for (File sentinel : forbidden) {
            assertTrue("禁删文件被删了：" + sentinel, sentinel.isFile());
        }
    }

    @Test
    public void missingDirectoriesAreNotCreatedAndEmptyCacheIsANoOp() throws Exception {
        File cache = cacheRoot();
        assertEquals(0L, CacheJanitor.purgeExpired(cache, NOW));
        assertEquals(0L, CacheJanitor.purgeExpired(new File(cache, "does-not-exist"), NOW));
        assertEquals(0L, CacheJanitor.purgeExpired(null, NOW));
        for (String name : new String[]{"lyrics", "third_danmaku", "does-not-exist"}) {
            assertFalse("清理不得创建目录：" + name, new File(cache, name).exists());
        }
    }

    // ---------------------------------------------------------------- TTL 边界与时钟

    @Test
    public void exactlyAtTtlIsKeptAndJustBeyondIsDeleted() throws Exception {
        File cache = cacheRoot();
        File lyricAtTtl = file(new File(cache, "lyrics"), "1.json", NOW - 7 * DAY, 1);
        File lyricBeyond = file(new File(cache, "lyrics"), "2.json", NOW - 7 * DAY - 1000, 1);
        File rootAtTtl = file(cache, "lyrics_4.json", NOW - 7 * DAY, 1);
        File rootBeyond = file(cache, "lyrics_5.json", NOW - 7 * DAY - 1000, 1);
        assertEquals(2L, CacheJanitor.purgeExpired(cache, NOW));
        assertTrue(lyricAtTtl.isFile());
        assertTrue(rootAtTtl.isFile());
        assertFalse(lyricBeyond.exists());
        assertFalse(rootBeyond.exists());
    }

    @Test
    public void audioPartIsNeverDeletedEvenWhenOldAndOpen() throws Exception {
        File cache = cacheRoot();
        File audio = new File(cache, "audio_cache");
        File atTtl = file(audio, "1.part", NOW - DAY, 1);
        File beyond = file(audio, "au42.part", NOW - 400 * DAY, 2);
        File m4s = file(audio, "3.m4s", NOW - 400 * DAY, 4);
        File unrelated = file(audio, "4.tmp", NOW - 400 * DAY, 4);
        File rootPart = file(cache, "5.part", NOW - 400 * DAY, 4);
        try (RandomAccessFile owner = new RandomAccessFile(beyond, "rw")) {
            assertEquals(0L, CacheJanitor.purgeExpired(cache, NOW));
            assertTrue(beyond.isFile());
            assertEquals(2L, owner.length());
        }
        assertTrue(atTtl.isFile());
        assertTrue(m4s.isFile());
        assertTrue(unrelated.isFile());
        assertTrue(rootPart.isFile());
    }

    @Test
    public void futureMtimeUnknownMtimeAndBogusClockAreKept() throws Exception {
        File cache = cacheRoot();
        // 时钟回拨：文件是按「更快的时钟」写的，改动时间落在未来
        File futureLyric = file(new File(cache, "lyrics"), "1.json", NOW + DAY, 1);
        File futureDanmaku = file(cache, "danmaku_pb_1_3600", NOW + DAY, 1);
        // 改动时间取不到（0）：无法证明已过期
        File epochThird = file(new File(cache, "third_danmaku"), "a_1.xml", 1_000L, 1);
        assertTrue(epochThird.setLastModified(0L));
        assertEquals("文件系统应允许把 mtime 设为 0", 0L, epochThird.lastModified());
        File epochLyric = file(new File(cache, "lyrics"), "2.json", 1_000L, 1);
        assertTrue(epochLyric.setLastModified(0L));
        // 真正过期的对照
        File expiredLyric = file(new File(cache, "lyrics"), "3.json", NOW - 8 * DAY, 7);

        long freed = CacheJanitor.purgeExpired(cache, NOW);

        assertTrue("改动时间在未来的文件必须保留（歌词）", futureLyric.isFile());
        assertTrue("改动时间在未来的文件必须保留（播放页弹幕）", futureDanmaku.isFile());
        assertTrue("mtime=0 无法证明过期，必须保留（第三方弹幕）", epochThird.isFile());
        assertTrue("mtime=0 无法证明过期，必须保留（歌词）", epochLyric.isFile());
        assertFalse(expiredLyric.exists());
        assertEquals(7L, freed);

        // 时钟本身不可信（now<=0）：什么都不删
        File cache2 = cacheRoot();
        File expired = file(new File(cache2, "lyrics"), "9.json", NOW - 8 * DAY, 1);
        assertEquals(0L, CacheJanitor.purgeExpired(cache2, 0L));
        assertEquals(0L, CacheJanitor.purgeExpired(cache2, -1L));
        assertTrue(expired.isFile());
    }

    // ---------------------------------------------------------------- 正在写入的文件

    @Test
    public void fileBeingWrittenRightNowIsNeverDeleted() throws Exception {
        File cache = cacheRoot();
        File writing = file(new File(cache, "lyrics"), "1.json", NOW - 400 * DAY, 1);
        File oldRoot = file(cache, "lyrics_2.json", NOW - 400 * DAY, 2);
        CountDownLatch locked = new CountDownLatch(1);
        CountDownLatch release = new CountDownLatch(1);
        FutureTask<Void> owner = new FutureTask<>(() -> {
            try (CacheJanitor.IoLease lease = CacheJanitor.beginWrite(writing);
                 RandomAccessFile open = new RandomAccessFile(writing, "rw")) {
                locked.countDown();
                assertTrue(release.await(10, TimeUnit.SECONDS));
                open.write(7);
            }
            return null;
        });
        Thread thread = new Thread(owner, "test-active-lyric-owner");
        thread.start();
        try {
            assertTrue(locked.await(10, TimeUnit.SECONDS));
            // The writer's path is retained; unrelated old cache is eligible.
            assertEquals(2L, CacheJanitor.purgeExpired(cache, NOW));
            assertTrue(writing.isFile());
            assertFalse(oldRoot.exists());
        } finally {
            release.countDown();
            owner.get(10, TimeUnit.SECONDS);
        }
        assertEquals(0L, CacheJanitor.purgeExpired(cache, NOW));
        assertTrue(writing.isFile()); // rewritten while lock was held
        assertFalse(oldRoot.exists());
    }

    @Test
    public void freshlyRewrittenFileIsKeptEvenIfListedAsExpired() throws Exception {
        File cache = cacheRoot();
        File target = file(new File(cache, "lyrics"), "1.json", NOW - 8 * DAY, 1);
        long freed = CacheJanitor.purgeDirectory(cache, target.getParentFile(), NOW,
                name -> {
                    if ("1.json".equals(name)) assertTrue(target.setLastModified(NOW - MINUTE));
                    return true;
                });
        assertEquals(0L, freed);
        assertTrue(target.isFile());
    }

    // ---------------------------------------------------------------- 链接与越界

    @Test
    public void symlinkedDirectoryAndSymlinkedEntriesAreSkipped() throws Exception {
        File cache = cacheRoot();
        File outside = temporary.newFolder("outside").getCanonicalFile();
        File outsideOld = file(outside, "1.json", NOW - 400 * DAY, 1);
        File rootOld = file(cache, "lyrics_7.json", NOW - 400 * DAY, 5);
        File linkedLyrics = new File(cache, "lyrics");
        File rootAlias = new File(cache.getParentFile(), "cache-link");
        try {
            Files.createSymbolicLink(linkedLyrics.toPath(), outside.toPath());
            Files.createSymbolicLink(rootAlias.toPath(), cache.toPath());
            Files.createSymbolicLink(new File(cache, "lyrics_2.json").toPath(), outsideOld.toPath());
            Files.createSymbolicLink(new File(cache, "lyrics_3.json").toPath(), outside.toPath());
            Files.createSymbolicLink(new File(cache, "lyrics_4.json").toPath(), new File(outside, "missing").toPath());
        } catch (UnsupportedOperationException | IOException unsupported) {
            org.junit.Assume.assumeNoException("此主机不支持创建符号链接", unsupported);
        }
        assertEquals(0L, CacheJanitor.purgeExpired(rootAlias, NOW));
        assertTrue(rootOld.isFile());
        assertEquals(5L, CacheJanitor.purgeExpired(cache, NOW));
        assertTrue(outsideOld.isFile());
        assertTrue(Files.isSymbolicLink(linkedLyrics.toPath()));
        assertTrue(Files.isSymbolicLink(new File(cache, "lyrics_2.json").toPath()));
        assertTrue(Files.isSymbolicLink(new File(cache, "lyrics_3.json").toPath()));
        assertTrue(Files.isSymbolicLink(new File(cache, "lyrics_4.json").toPath()));
        assertFalse(rootOld.exists());
    }

    @Test
    public void neverRecursesAndNeverLeavesTheWhitelistedDirectories() throws Exception {
        File cache = cacheRoot();
        File third = new File(cache, "third_danmaku");
        // 子目录里的过期文件：不递归
        File nested = file(new File(third, "nested"), "old.xml", NOW - 400 * DAY, 1);
        File nestedLyrics = file(new File(new File(cache, "lyrics"), "nested"), "old.json", NOW - 400 * DAY, 1);
        // 名字像但不是白名单的顶层条目
        File danmakuXml = file(cache, "danmaku.xml", NOW - 400 * DAY, 1);
        File lyricsJson = file(cache, "lyrics.json", NOW - 400 * DAY, 1);
        File noUnderscore = file(cache, "danmaku_pb", NOW - 400 * DAY, 1);
        File lyricsNoJson = file(cache, "lyrics_1.txt", NOW - 400 * DAY, 1);
        // 名字像白名单的目录
        File dirNamedLikeLyrics = new File(cache, "lyrics_2.json");
        assertTrue(dirNamedLikeLyrics.isDirectory() || dirNamedLikeLyrics.mkdirs());
        // 兄弟目录里的同名过期文件
        File sibling = file(new File(cache, "third_danmaku_old"), "a_1.xml", NOW - 400 * DAY, 1);
        // cacheDir 之外的过期文件
        File parent = file(cache.getParentFile(), "lyrics_3.json", NOW - 400 * DAY, 1);
        File dotDot = file(new File(new File(cache, ".."), "outside"), "lyrics_4.json", NOW - 400 * DAY, 1);
        // 对照：真正该删的
        File real = file(new File(cache, "lyrics"), "1.json", NOW - 8 * DAY, 9);

        long freed = CacheJanitor.purgeExpired(cache, NOW);

        assertTrue("不递归子目录（第三方弹幕）", nested.isFile());
        assertTrue("不递归子目录（歌词）", nestedLyrics.isFile());
        assertTrue(danmakuXml.isFile());
        assertTrue(lyricsJson.isFile());
        assertTrue(noUnderscore.isFile());
        assertTrue(lyricsNoJson.isFile());
        assertTrue("名字像白名单的目录不动", dirNamedLikeLyrics.isDirectory());
        assertTrue("兄弟目录不碰", sibling.isFile());
        assertTrue("cacheDir 之外不碰", parent.isFile());
        assertTrue("../ 路径不碰", dotDot.isFile());
        assertFalse(real.exists());
        assertEquals(9L, freed);
    }

    // ---------------------------------------------------------------- 失败不删

    @Test
    public void unreadableDirectoryDeletesNothingAndFailureDoesNotCascade() throws Exception {
        File cache = cacheRoot();
        File lyrics = new File(cache, "lyrics");
        File hidden = file(lyrics, "1.json", NOW - 400 * DAY, 1);
        File rootOld = file(cache, "lyrics_7.json", NOW - 8 * DAY, 4);
        org.junit.Assume.assumeTrue(Files.getFileStore(lyrics.toPath()).supportsFileAttributeView("posix"));
        Set<PosixFilePermission> old = Files.getPosixFilePermissions(lyrics.toPath());
        long freed = 0;
        try {
            Files.setPosixFilePermissions(lyrics.toPath(), EnumSet.noneOf(PosixFilePermission.class));
            // root 或会覆盖目录权限的主机走不到「列不出目录」这一步：只在没有权限生效的主机上断言
            org.junit.Assume.assumeFalse("主机忽略了目录权限", lyrics.canRead());
            assertNull("前置：目录应当列不出来", lyrics.listFiles());

            freed = CacheJanitor.purgeExpired(cache, NOW);
        } finally {
            Files.setPosixFilePermissions(lyrics.toPath(), old);
        }
        // 恢复权限后才能 stat 目录里的文件；不得在 chmod 000 状态下断言其存在
        assertTrue("列不出目录时目录里的文件一个都不能删", hidden.isFile());
        assertEquals("不可读目录的失败不能拖累其他目录", 4L, freed);
        assertFalse(rootOld.exists());
    }

    @Test
    public void deleteFailureIsContainedAndNotCounted() throws Exception {
        File cache = cacheRoot();
        File lyrics = new File(cache, "lyrics");
        File locked = file(lyrics, "1.json", NOW - 400 * DAY, 3);
        File locked2 = file(lyrics, "2.json", NOW - 400 * DAY, 3);
        File rootOld = file(cache, "lyrics_7.json", NOW - 8 * DAY, 4);
        org.junit.Assume.assumeTrue(Files.getFileStore(lyrics.toPath()).supportsFileAttributeView("posix"));
        Set<PosixFilePermission> old = Files.getPosixFilePermissions(lyrics.toPath());
        File probe = file(lyrics, "probe.json", NOW - 400 * DAY, 1);
        try {
            // 目录只读：目录能列出来，但 delete() 会失败
            Files.setPosixFilePermissions(lyrics.toPath(), EnumSet.of(
                    PosixFilePermission.OWNER_READ, PosixFilePermission.OWNER_EXECUTE));
            org.junit.Assume.assumeFalse("主机忽略了目录写权限", probe.delete());
            assertTrue(probe.isFile());

            long freed = CacheJanitor.purgeExpired(cache, NOW);

            assertTrue("删除失败的文件必须原样保留", locked.isFile());
            assertTrue(locked2.isFile());
            assertTrue(probe.isFile());
            assertEquals("失败不能计入释放量，也不能拖累其他目录", 4L, freed);
            assertFalse(rootOld.exists());
        } finally {
            Files.setPosixFilePermissions(lyrics.toPath(), old);
        }
    }

    @Test
    public void interruptedThreadDeletesNothing() throws Exception {
        File cache = cacheRoot();
        File lyric = file(new File(cache, "lyrics"), "1.json", NOW - 400 * DAY, 1);
        File third = file(new File(cache, "third_danmaku"), "a_1.xml", NOW - 400 * DAY, 1);
        File danmaku = file(cache, "danmaku_pb_1_3600", NOW - 400 * DAY, 1);

        Thread.currentThread().interrupt();
        try {
            assertEquals("已中断的线程不能发起清理", 0L, CacheJanitor.purgeExpired(cache, NOW));
            assertEquals(0L, CacheJanitor.purgeDirectory(cache, new File(cache, "lyrics"), NOW, null));
            assertTrue("中断标志不能被清理过程吞掉", Thread.currentThread().isInterrupted());
        } finally {
            assertTrue(Thread.interrupted());
        }
        assertTrue(lyric.isFile());
        assertTrue(third.isFile());
        assertTrue(danmaku.isFile());

        // 清掉中断后照常清理
        assertEquals(1L, CacheJanitor.purgeExpired(cache, NOW));
        assertFalse(lyric.exists());
    }

    @Test
    public void interruptArrivingMidRunStopsBeforeTheNextDelete() throws Exception {
        File cache = cacheRoot();
        File scratch = new File(cache, "lyrics");
        File first = file(scratch, "1.json", NOW - 400 * DAY, 1);
        File second = file(scratch, "2.json", NOW - 400 * DAY, 1);
        try {
            long freed = CacheJanitor.purgeDirectory(cache, scratch, NOW, name -> {
                // 第一个条目处理到一半时线程被中断
                Thread.currentThread().interrupt();
                return true;
            });
            assertEquals("中断到达后不能再发起删除", 0L, freed);
            assertTrue(first.isFile());
            assertTrue(second.isFile());
            assertTrue("中断标志不能被清理过程吞掉", Thread.currentThread().isInterrupted());
        } finally {
            assertTrue(Thread.interrupted());
        }
    }

    @Test
    public void exactProducerFilenameMatchesPositiveLongOnly() throws Exception {
        File cache = cacheRoot();
        File lyrics = new File(cache, "lyrics");
        String[] rejected = {"0", "-1", "+1", "01", "1.0", "1_2", "１",
                "9223372036854775808", "18446744073709551615", "backup"};
        for (String name : rejected) {
            file(lyrics, name + ".json", NOW - 400 * DAY, 1);
            file(cache, "lyrics_" + name + ".json", NOW - 400 * DAY, 1);
        }
        File max = file(lyrics, "9223372036854775807.json", NOW - 400 * DAY, 1);
        File maxRoot = file(cache, "lyrics_9223372036854775807.json", NOW - 400 * DAY, 1);
        assertEquals(2L, CacheJanitor.purgeExpired(cache, NOW));
        assertFalse(max.exists());
        assertFalse(maxRoot.exists());
        for (String name : rejected) {
            assertTrue(new File(lyrics, name + ".json").isFile());
            assertTrue(new File(cache, "lyrics_" + name + ".json").isFile());
        }
    }

    @Test
    public void swappedDirectoryAfterListingFailsClosed() throws Exception {
        File cache = cacheRoot();
        File old = file(new File(cache, "lyrics"), "1.json", NOW - 8 * DAY, 1);
        File outside = temporary.newFolder("outside-swap").getCanonicalFile();
        File outsideOld = file(outside, "1.json", NOW - 8 * DAY, 1);
        File saved = new File(cache, "saved-lyrics");
        File dir = old.getParentFile();
        long freed = CacheJanitor.purgeDirectory(cache, dir, NOW, name -> {
            if ("1.json".equals(name)) {
                try {
                    Files.move(dir.toPath(), saved.toPath());
                    Files.createSymbolicLink(dir.toPath(), outside.toPath());
                } catch (IOException | UnsupportedOperationException e) {
                    org.junit.Assume.assumeNoException(e);
                }
            }
            return true;
        });
        assertEquals(0L, freed);
        assertTrue(new File(saved, "1.json").isFile());
        assertTrue(outsideOld.isFile());
    }

    @Test
    public void actualProducerWriteWaitsForLockAndReadDoesNotWait() throws Exception {
        File file = realFile(realDir("lyrics"), "1234.json", System.currentTimeMillis() - 8 * DAY, 1);
        LyricProvider.Line line = new LyricProvider.Line();
        line.text = "unit fixture";
        LyricProvider.Lyrics lyrics = new LyricProvider.Lyrics();
        lyrics.lines.add(line);
        Method method = LyricProvider.class.getDeclaredMethod("writeCache", Context.class, long.class, LyricProvider.Lyrics.class);
        method.setAccessible(true);
        method.invoke(null, context, 5678L, lyrics);
        File unrelatedFresh = new File(realDir("lyrics"), "5678.json");
        // Same cid in the other path, or an unrelated fresh cache, cannot
        // block a foreground read of a complete, eligible network lyric.
        File fallback = realFile(context.getCacheDir(), "lyrics_5678.json",
                System.currentTimeMillis() - 8 * DAY, 1);
        FutureTask<Void> writer = new FutureTask<>(() -> {
            method.invoke(null, context, 1234L, lyrics);
            return null;
        });
        Thread producer = new Thread(writer, "test-real-lyric-writer");
        FutureTask<LyricProvider.Lyrics> reader = new FutureTask<>(() -> LyricProvider.readCache(context, 1234L));
        FutureTask<LyricProvider.Lyrics> otherReader = new FutureTask<>(() -> LyricProvider.readCache(context, 5678L));
        try (CacheJanitor.IoLease owner = CacheJanitor.beginWrite(file);
             CacheJanitor.IoLease fallbackOwner = CacheJanitor.beginWrite(fallback)) {
            producer.start();
            long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(5);
            while (!owner.lock.hasQueuedThread(producer)
                    && !writer.isDone() && System.nanoTime() < deadline) Thread.yield();
            assertTrue("实际写端必须被同一文件租约阻挡", owner.lock.hasQueuedThread(producer));
            assertEquals(1L, file.length());
            new Thread(reader, "test-real-lyric-reader").start();
            assertNull("前台读竞争时应返回而不是等锁", reader.get(5, TimeUnit.SECONDS));
            new Thread(otherReader, "test-unrelated-lyric-reader").start();
            LyricProvider.Lyrics unrelated = otherReader.get(5, TimeUnit.SECONDS);
            assertNotNull("不同文件的有效缓存必须继续命中", unrelated);
            assertEquals("unit fixture", unrelated.lines.get(0).text);
            assertEquals(0L, CacheJanitor.purgeExpired(context.getCacheDir(), System.currentTimeMillis()));
            assertTrue(file.isFile());
            assertTrue(unrelatedFresh.isFile());
            assertTrue(fallback.isFile());
        } finally {
            writer.get(10, TimeUnit.SECONDS);
        }
        LyricProvider.Lyrics published = LyricProvider.readCache(context, 1234L);
        assertNotNull(published);
        assertEquals("unit fixture", published.lines.get(0).text);
        assertEquals(1L, CacheJanitor.purgeExpired(context.getCacheDir(), System.currentTimeMillis()));
        assertTrue(unrelatedFresh.isFile());
    }

    @Test
    public void defaultOffFreshCacheReadDoesNotMissWhileOrdinaryWriterOwnsLease() throws Exception {
        Method method = LyricProvider.class.getDeclaredMethod("writeCache", Context.class, long.class,
                LyricProvider.Lyrics.class);
        method.setAccessible(true);
        LyricProvider.Lyrics previous = new LyricProvider.Lyrics();
        LyricProvider.Line line = new LyricProvider.Line();
        line.text = "last complete lyric";
        previous.lines.add(line);
        method.invoke(null, context, 1234L, previous);
        File file = new File(realDir("lyrics"), "1234.json");
        assertFalse(prefs.getBoolean(SharedPreferencesUtil.CACHE_AUTO_CLEAN, false));
        assertTrue(file.isFile());
        assertEquals("last complete lyric", LyricProvider.readCache(context, 1234L).lines.get(0).text);
        try (CacheJanitor.IoLease writer = CacheJanitor.beginWrite(file)) {
            FutureTask<LyricProvider.Lyrics> reader =
                    new FutureTask<>(() -> LyricProvider.readCache(context, 1234L));
            new Thread(reader, "fresh-reader-while-producer-owns-path").start();
            LyricProvider.Lyrics result = reader.get(5, TimeUnit.SECONDS);
            assertNotNull("普通写端尚未替换的有效缓存不能假未命中", result);
            assertEquals("last complete lyric", result.lines.get(0).text);
            assertEquals(0L, CacheJanitor.runIfEnabled(context));
        }
    }

    @Test
    public void networkPublicationFailurePreservesLastCompleteFileAndForeignStaging() throws Exception {
        Method method = LyricProvider.class.getDeclaredMethod("writeCache", Context.class, long.class,
                LyricProvider.Lyrics.class);
        method.setAccessible(true);
        LyricProvider.Lyrics valid = new LyricProvider.Lyrics();
        LyricProvider.Line line = new LyricProvider.Line();
        line.text = "last complete lyric";
        valid.lines.add(line);
        method.invoke(null, context, 1234L, valid);
        File dir = realDir("lyrics");
        File file = new File(dir, "1234.json");
        File foreignStage = realFile(dir, "network-lyrics-foreign.tmp",
                System.currentTimeMillis() - 8 * DAY, 3);
        byte[] published = Files.readAllBytes(file.toPath());
        // Malformed producer input fails serialization after its exclusive staging
        // path was created; the old file and unrelated old staging must survive.
        LyricProvider.Lyrics malformed = new LyricProvider.Lyrics();
        malformed.lines.add(null);
        method.invoke(null, context, 1234L, malformed);
        assertTrue(java.util.Arrays.equals(published, Files.readAllBytes(file.toPath())));
        assertEquals("last complete lyric", LyricProvider.readCache(context, 1234L).lines.get(0).text);
        assertTrue(foreignStage.isFile());
        assertEquals(0L, CacheJanitor.purgeExpired(context.getCacheDir(), System.currentTimeMillis()));
        line.text = "new complete lyric";
        method.invoke(null, context, 1234L, valid);
        assertEquals("new complete lyric", LyricProvider.readCache(context, 1234L).lines.get(0).text);
        assertTrue(foreignStage.isFile());
        String[] staging = dir.list((d, name) -> name.startsWith("network-lyrics-") && name.endsWith(".tmp"));
        assertNotNull(staging);
        assertEquals(1, staging.length);
        assertEquals(foreignStage.getName(), staging[0]);
    }

    @Test
    public void completedCleanupReservationDoesNotPoisonQueuedProducerOrFreshRead() throws Exception {
        File target = realFile(realDir("lyrics"), "1234.json",
                System.currentTimeMillis() - 8 * DAY, 3);
        Method epoch = CacheJanitor.class.getDeclaredMethod("producerWriteEpoch");
        Method claim = CacheJanitor.class.getDeclaredMethod("tryCleanup", File.class, long.class);
        Method publish = LyricProvider.class.getDeclaredMethod("writeCache", Context.class, long.class,
                LyricProvider.Lyrics.class);
        epoch.setAccessible(true); claim.setAccessible(true); publish.setAccessible(true);
        LyricProvider.Lyrics lyrics = new LyricProvider.Lyrics();
        LyricProvider.Line line = new LyricProvider.Line();
        line.text = "post-cleanup lyric";
        lyrics.lines.add(line);
        FutureTask<Void> writing = new FutureTask<>(() -> {
            publish.invoke(null, context, 1234L, lyrics);
            return null;
        });
        Thread producer = new Thread(writing, "producer-queued-behind-cleanup");
        try (CacheJanitor.IoLease cleaner = (CacheJanitor.IoLease) claim.invoke(null, target, epoch.invoke(null))) {
            assertNotNull(cleaner);
            producer.start();
            long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(5);
            while (!cleaner.lock.hasQueuedThread(producer) && !writing.isDone()
                    && System.nanoTime() < deadline) Thread.yield();
            assertTrue(cleaner.lock.hasQueuedThread(producer));
            FutureTask<LyricProvider.Lyrics> oldReader =
                    new FutureTask<>(() -> LyricProvider.readCache(context, 1234L));
            new Thread(oldReader, "expired-reader-during-cleanup").start();
            assertNull(oldReader.get(5, TimeUnit.SECONDS));
            assertTrue(target.delete()); // Simulate final unlink under exclusive cleanup reservation.
        } finally {
            writing.get(10, TimeUnit.SECONDS);
        }
        assertEquals("post-cleanup lyric", LyricProvider.readCache(context, 1234L).lines.get(0).text);
        assertEquals(0L, CacheJanitor.purgeExpired(context.getCacheDir(), System.currentTimeMillis()));
    }

    @Test
    public void completedProducerAfterStatWithSameTimestampIsKept() throws Exception {
        File cache = cacheRoot();
        File target = file(new File(cache, "lyrics"), "1.json", NOW - 8 * DAY, 1);
        long old = target.lastModified();
        long freed = CacheJanitor.purgeDirectory(cache, target.getParentFile(), NOW, name -> {
            try (CacheJanitor.IoLease lease = CacheJanitor.beginWrite(target);
                 RandomAccessFile writer = new RandomAccessFile(target, "rw")) {
                writer.write(9);
                assertTrue(target.setLastModified(old));
            } catch (IOException e) {
                throw new AssertionError(e);
            }
            return true;
        });
        assertEquals("mtime 恰好没变也不能删刚发布的文件", 0L, freed);
        assertTrue(target.isFile());
        try (RandomAccessFile in = new RandomAccessFile(target, "r")) {
            assertEquals(9, in.read());
        }
    }

    @Test
    public void readersShareExactLeaseAndRegistryDoesNotRetainIdlePaths() throws Exception {
        File cache = cacheRoot();
        File active = file(new File(cache, "lyrics"), "1.json", NOW - 8 * DAY, 1);
        File other = file(cache, "lyrics_1.json", NOW - 8 * DAY, 1);
        try (CacheJanitor.IoLease first = CacheJanitor.tryRead(active);
             CacheJanitor.IoLease second = CacheJanitor.tryRead(active)) {
            assertNotNull(first);
            assertNotNull(second);
            assertEquals(1L, CacheJanitor.purgeExpired(cache, NOW));
            assertTrue(active.isFile());
            assertFalse(other.exists());
        }
        assertEquals(1L, CacheJanitor.purgeExpired(cache, NOW));
        for (int i = 1; i <= 200; i++) {
            try (CacheJanitor.IoLease old = CacheJanitor.beginWrite(new File(cache, "lyrics_" + i + ".json"))) {
                assertNotNull(old);
            }
        }
        java.lang.reflect.Field f = CacheJanitor.class.getDeclaredField("OWNERS");
        f.setAccessible(true);
        assertTrue(((java.util.Map<?, ?>) f.get(null)).isEmpty());
    }

    // ---------------------------------------------------------------- 工具

    private File cacheRoot() throws IOException {
        File cache = new File(temporary.newFolder(), "cache");
        assertTrue(cache.mkdir());
        return cache.getCanonicalFile();
    }

    /** Robolectric 真实 cacheDir 下的子目录（runIfEnabled 走真实路径）。 */
    private File realDir(String name) {
        File dir = new File(context.getCacheDir(), name);
        assertTrue(dir.isDirectory() || dir.mkdirs());
        return dir;
    }

    private File realFile(File dir, String name, long mtime, int bytes) throws IOException {
        return write(dir, name, mtime, bytes);
    }

    private File file(File dir, String name, long mtime, int bytes) throws IOException {
        return write(dir, name, mtime, bytes);
    }

    private static File write(File dir, String name, long mtime, int bytes) throws IOException {
        assertTrue("目录创建失败: " + dir, dir.isDirectory() || dir.mkdirs());
        File target = new File(dir, name);
        try (FileOutputStream out = new FileOutputStream(target)) {
            out.write(new byte[bytes]);
        }
        assertTrue("设置修改时间失败: " + target, target.setLastModified(mtime));
        assertEquals("文件系统没有保留指定的修改时间: " + target, mtime, target.lastModified());
        return target;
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
