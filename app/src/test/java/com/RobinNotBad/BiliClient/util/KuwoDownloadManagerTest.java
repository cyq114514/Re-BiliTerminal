package com.RobinNotBad.BiliClient.util;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

import android.content.Context;

import androidx.test.core.app.ApplicationProvider;

import com.RobinNotBad.BiliClient.model.KuwoSong;

import org.junit.After;
import org.junit.Before;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.util.ReflectionHelpers;

import com.RobinNotBad.BiliClient.BiliTerminal;
import com.RobinNotBad.BiliClient.api.KuwoApi;

import java.io.File;
import java.io.FileOutputStream;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.concurrent.CyclicBarrier;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicReference;

import okhttp3.MediaType;
import okhttp3.OkHttpClient;
import okhttp3.Protocol;
import okhttp3.Request;
import okhttp3.Response;
import okhttp3.ResponseBody;

/** 酷我下载索引单测：JSON 往返、缺失文件过滤与损坏索引容错（不联网）。 */
@RunWith(RobolectricTestRunner.class)
public class KuwoDownloadManagerTest {

    private File journalFile;

    @Before
    public void setUp() {
        Context context = ApplicationProvider.getApplicationContext();
        KuwoDownloadManager.resetStateForTests();
        journalFile = new File(KuwoDownloadManager.baseDir(context), "pending_downloads.json");
        if (journalFile.exists()) assertTrue(journalFile.delete());
    }

    @After
    public void tearDown() {
        KuwoDownloadManager.resetStateForTests();
        if (journalFile != null && journalFile.exists()) journalFile.delete();
    }

    private static KuwoDownloadManager.DownloadedSong song(long id, String path) {
        KuwoDownloadManager.DownloadedSong song = new KuwoDownloadManager.DownloadedSong();
        song.id = id;
        song.name = "晴天";
        song.artist = "周杰伦";
        song.cover = "https://img4.kuwo.cn/star/albumcover/300/a.jpg";
        song.filePath = path;
        song.format = "mp3";
        song.label = "320K MP3";
        song.bitrate = 320;
        song.durationSec = 269;
        song.sizeBytes = 123456;
        return song;
    }

    @Test
    public void indexRoundTripsAllFields() {
        File file = new File(ApplicationProvider.getApplicationContext().getCacheDir(), "dl_index.json");
        if (file.exists()) assertTrue(file.delete());
        List<KuwoDownloadManager.DownloadedSong> list = new ArrayList<>();
        list.add(song(228908L, "C:/music/228908.mp3"));
        assertTrue(KuwoDownloadManager.saveIndex(file, list));
        List<KuwoDownloadManager.DownloadedSong> loaded = KuwoDownloadManager.loadIndex(file);
        assertEquals(1, loaded.size());
        KuwoDownloadManager.DownloadedSong s = loaded.get(0);
        assertEquals(228908L, s.id);
        assertEquals("晴天", s.name);
        assertEquals("周杰伦", s.artist);
        assertEquals("C:/music/228908.mp3", s.filePath);
        assertEquals("mp3", s.format);
        assertEquals("320K MP3", s.label);
        assertEquals(320, s.bitrate);
        assertEquals(269, s.durationSec);
        assertEquals(123456L, s.sizeBytes);
    }

    @Test
    public void listFiltersEntriesWhoseFilesAreGone() throws Exception {
        Context context = ApplicationProvider.getApplicationContext();
        File dir = KuwoDownloadManager.baseDir(context);
        if (!dir.exists()) assertTrue(dir.mkdirs());
        File index = new File(dir, "downloads.json");
        File real = new File(dir, "228908.mp3");
        try (FileOutputStream out = new FileOutputStream(real)) {
            out.write(new byte[]{1, 2, 3});
        }
        List<KuwoDownloadManager.DownloadedSong> stored = new ArrayList<>();
        stored.add(song(1, real.getAbsolutePath()));
        stored.add(song(2, new File(dir, "missing.mp3").getAbsolutePath()));
        assertTrue(KuwoDownloadManager.saveIndex(index, stored));

        List<KuwoDownloadManager.DownloadedSong> listed = KuwoDownloadManager.list(context);
        assertEquals(1, listed.size());
        assertEquals(1L, listed.get(0).id);
        //清理测试文件
        index.delete();
        real.delete();
    }

    @Test
    public void corruptOrEmptyIndexIsTreatedAsEmpty() throws Exception {
        File corrupt = new File(ApplicationProvider.getApplicationContext().getCacheDir(), "dl_corrupt.json");
        try (FileOutputStream out = new FileOutputStream(corrupt)) {
            out.write("not json".getBytes(StandardCharsets.UTF_8));
        }
        assertTrue(KuwoDownloadManager.loadIndex(corrupt).isEmpty());
        assertTrue(KuwoDownloadManager.loadIndex(new File(corrupt.getParent(), "absent.json")).isEmpty());
        assertTrue(KuwoDownloadManager.saveIndex(null, Collections.<KuwoDownloadManager.DownloadedSong>emptyList()) == false);
    }

    @Test
    public void activeDownloadFlagsStartIdle() {
        assertFalse(KuwoDownloadManager.isDownloading(228908L));
        assertFalse(KuwoDownloadManager.hasActiveDownloads());
    }

    @Test
    public void downloadQualityOrderPutsChosenKeyFirstWithoutDuplicates() {
        List<String> base = java.util.Arrays.asList("2000.flac", "320.mp3", "128.mp3");
        assertEquals(java.util.Arrays.asList("128.mp3", "2000.flac", "320.mp3"),
                KuwoDownloadManager.qualityOrderForDownload(base, "128.mp3"));
        assertEquals(base, KuwoDownloadManager.qualityOrderForDownload(base, null));
        assertEquals(base, KuwoDownloadManager.qualityOrderForDownload(base, "  "));
        // 用户点名的音质即使不在基础表中也先尝试，再按基础表回落
        assertEquals(java.util.Arrays.asList("20201.mflac", "2000.flac", "320.mp3", "128.mp3"),
                KuwoDownloadManager.qualityOrderForDownload(base, "20201.mflac"));
    }

    @Test
    public void activeProgressFormattersHandleUnknownTotalAndZeroSpeed() {
        // 总量已知：已下 / 总量（AppStorageStats.formatBytes 口径）
        assertEquals("5.0MB / 10.0MB",
                KuwoDownloadManager.formatSizeText(5 * 1024 * 1024, 10 * 1024 * 1024));
        assertEquals("0B / 10.0MB", KuwoDownloadManager.formatSizeText(0, 10 * 1024 * 1024));
        // 总量未知：只显示已下载大小
        assertEquals("已下 512KB", KuwoDownloadManager.formatSizeText(512 * 1024, -1));
        assertEquals("已下 0B", KuwoDownloadManager.formatSizeText(-10, 0));

        assertEquals(50, KuwoDownloadManager.progressPercent(50, 100));
        assertEquals(100, KuwoDownloadManager.progressPercent(150, 100));
        assertEquals(0, KuwoDownloadManager.progressPercent(-5, 100));
        assertEquals(-1, KuwoDownloadManager.progressPercent(50, -1));
        assertEquals(-1, KuwoDownloadManager.progressPercent(50, 0));

        assertEquals("排队中", KuwoDownloadManager.statusSpeedText("排队中", 2048));
        assertEquals("下载中", KuwoDownloadManager.statusSpeedText("下载中", 0));
        assertEquals("下载中 · 2.0 KB/s", KuwoDownloadManager.statusSpeedText("下载中", 2048));
        assertEquals("下载并解密 · 1.5 MB/s",
                KuwoDownloadManager.statusSpeedText("下载并解密", 1.5 * 1024 * 1024));
    }

    @Test
    public void activeTasksSnapshotAndCancelAreSafeAndIsolated() {
        KuwoDownloadManager.ActiveTask task = new KuwoDownloadManager.ActiveTask(12345L);
        task.name = "测试歌";
        task.status = "排队中";
        assertEquals("kuwo:12345", task.key());
        assertFalse(task.cancelRequested);
        // 未在下载列表中的 id 取消返回 false，不抛异常
        assertFalse(KuwoDownloadManager.cancelDownload(999999999L));
        assertTrue(KuwoDownloadManager.activeTasks().isEmpty());
    }

    @Test
    public void interruptedTaskSurvivesRestartAsRetryableFailure() {
        Context context = ApplicationProvider.getApplicationContext();
        KuwoSong song = new KuwoSong();
        song.id = 1001L;
        song.name = "测试歌曲";
        song.artist = "测试歌手";
        song.coverUrl = "https://example.invalid/cover.jpg";
        KuwoDownloadManager.ActiveTask task = new KuwoDownloadManager.ActiveTask(song.id);
        task.song = song;
        task.name = song.name;
        task.artist = song.artist;
        task.cache = true;
        task.qualityKey = "320.mp3";
        task.label = "320K MP3";
        // 模拟上次进程在下载途中被杀：日志里留着 active=true 的任务
        assertTrue(KuwoDownloadManager.writeJournalForTests(context, task, true, ""));

        KuwoDownloadManager.resetStateForTests();
        List<KuwoDownloadManager.ActiveTask> failed = KuwoDownloadManager.failedTasks(context);
        assertEquals(1, failed.size());
        KuwoDownloadManager.ActiveTask restored = failed.get(0);
        assertTrue(restored.failed);
        assertTrue(restored.interrupted);
        assertEquals("下载中断", restored.status);
        assertTrue(restored.error.contains("中断"));
        assertEquals("320K MP3", restored.label);
        assertEquals("320.mp3", restored.qualityKey);
        assertTrue(restored.cache);
        // 不会出现在进行中列表里堵住队列/被重复执行
        assertTrue(KuwoDownloadManager.activeTasks().isEmpty());
        assertFalse(KuwoDownloadManager.isDownloading(song.id));

        // 重启后已归一为失败记录：再次重启仍可看到并可移除
        KuwoDownloadManager.resetStateForTests();
        List<KuwoDownloadManager.ActiveTask> again = KuwoDownloadManager.failedTasks(context);
        assertEquals(1, again.size());
        assertFalse(again.get(0).interrupted);
        assertEquals("下载失败", again.get(0).status);
        assertTrue(KuwoDownloadManager.dismissFailed(context, song.id));
        assertFalse(KuwoDownloadManager.dismissFailed(context, song.id));

        KuwoDownloadManager.resetStateForTests();
        assertTrue(KuwoDownloadManager.failedTasks(context).isEmpty());
    }

    @Test
    public void persistedFailureKeepsReasonAndQualityForRetry() {
        Context context = ApplicationProvider.getApplicationContext();
        KuwoSong song = new KuwoSong();
        song.id = 1002L;
        song.name = "失败歌曲";
        song.artist = "歌手";
        KuwoDownloadManager.ActiveTask task = new KuwoDownloadManager.ActiveTask(song.id);
        task.song = song;
        task.name = song.name;
        task.artist = song.artist;
        task.cache = false;
        task.qualityKey = "128.mp3";
        task.label = "128K MP3";
        task.error = "HTTP 403";
        assertTrue(KuwoDownloadManager.writeJournalForTests(context, task, false, task.error));

        KuwoDownloadManager.resetStateForTests();
        List<KuwoDownloadManager.ActiveTask> failed = KuwoDownloadManager.failedTasks(context);
        assertEquals(1, failed.size());
        KuwoDownloadManager.ActiveTask restored = failed.get(0);
        assertTrue(restored.failed);
        assertFalse(restored.interrupted);
        assertEquals("HTTP 403", restored.error);
        assertEquals("128K MP3", restored.label);
        assertEquals("128.mp3", restored.qualityKey);
        assertFalse(restored.cache);
    }

    @Test
    public void saveIndexAtomicallyReplacesExistingFile() {
        Context context = ApplicationProvider.getApplicationContext();
        java.io.File index = new java.io.File(context.getCacheDir(),
                "test-index-" + System.nanoTime() + ".json");
        try {
            List<KuwoDownloadManager.DownloadedSong> first = new java.util.ArrayList<>();
            KuwoDownloadManager.DownloadedSong a = new KuwoDownloadManager.DownloadedSong();
            a.id = 11L; a.name = "old"; a.filePath = "/tmp/a.mp3";
            first.add(a);
            assertTrue(KuwoDownloadManager.saveIndex(index, first));

            List<KuwoDownloadManager.DownloadedSong> second = new java.util.ArrayList<>();
            KuwoDownloadManager.DownloadedSong b = new KuwoDownloadManager.DownloadedSong();
            b.id = 22L; b.name = "new"; b.filePath = "/tmp/b.mp3";
            second.add(b);
            assertTrue("rename must atomically replace existing target without pre-delete",
                    KuwoDownloadManager.saveIndex(index, second));
            List<KuwoDownloadManager.DownloadedSong> loaded = KuwoDownloadManager.loadIndex(index);
            assertEquals(1, loaded.size());
            assertEquals(22L, loaded.get(0).id);
            assertFalse(new java.io.File(index.getAbsolutePath() + ".tmp").exists());
        } finally {
            index.delete();
            new java.io.File(index.getAbsolutePath() + ".tmp").delete();
        }
    }

    // ---------- 取消与文件提交竞态（合成媒体字节 + 假 HTTP 客户端，全程零外网） ----------

    private interface ActionWithException { void run() throws Exception; }

    private void withSyntheticMp3Source(ActionWithException body) throws Exception {
        Context context = ApplicationProvider.getApplicationContext();
        Context oldContext = BiliTerminal.context;
        Object oldClient = ReflectionHelpers.getStaticField(KuwoApi.class, "sClient");
        BiliTerminal.context = context;
        byte[] fakeMp3 = new byte[16 * 1024];
        for (int i = 0; i < fakeMp3.length; i++) fakeMp3[i] = (byte) (i & 0x7F);
        fakeMp3[0] = 'I'; fakeMp3[1] = 'D'; fakeMp3[2] = '3';
        OkHttpClient fake = new OkHttpClient.Builder()
                .followRedirects(false).followSslRedirects(false)
                .addInterceptor(chain -> {
                    Request req = chain.request();
                    String host = req.url().host();
                    if ("mobi.kuwo.cn".equals(host)) {
                        return new Response.Builder().request(req).protocol(Protocol.HTTP_1_1)
                                .code(200).message("OK")
                                .body(ResponseBody.create(MediaType.parse("application/json"),
                                        "{\"code\":200,\"data\":{\"bitrate\":128,\"format\":\"mp3\","
                                                + "\"url\":\"https://cdn.kuwo.cn/synthetic-128.mp3\"}}"))
                                .build();
                    }
                    if ("cdn.kuwo.cn".equals(host)) {
                        return new Response.Builder().request(req).protocol(Protocol.HTTP_1_1)
                                .code(200).message("OK")
                                .body(ResponseBody.create(MediaType.parse("audio/mpeg"), fakeMp3))
                                .build();
                    }
                    throw new AssertionError("unexpected network host: " + host);
                }).build();
        ReflectionHelpers.setStaticField(KuwoApi.class, "sClient", fake);
        try {
            body.run();
        } finally {
            KuwoDownloadManager.beforeCommitHookForTests = null;
            KuwoDownloadManager.resetStateForTests();
            ReflectionHelpers.setStaticField(KuwoApi.class, "sClient", oldClient);
            BiliTerminal.context = oldContext;
        }
    }

    private static KuwoSong songForDownload(long id) {
        KuwoSong song = new KuwoSong();
        song.id = id;
        song.name = "合成歌曲" + id;
        song.artist = "测试歌手";
        song.qualities = new ArrayList<>();
        return song;
    }

    private static boolean indexHas(long id) {
        Context context = ApplicationProvider.getApplicationContext();
        for (KuwoDownloadManager.DownloadedSong d : KuwoDownloadManager.list(context)) {
            if (d != null && d.id == id) return true;
        }
        return false;
    }

    private static boolean failedHas(long id) {
        Context context = ApplicationProvider.getApplicationContext();
        for (KuwoDownloadManager.ActiveTask t : KuwoDownloadManager.failedTasks(context)) {
            if (t != null && t.id == id) return true;
        }
        return false;
    }

    @Test public void cancelBeforeCommitLeavesNoFileIndexOrFailedRecord() throws Exception {
        final Context context = ApplicationProvider.getApplicationContext();
        final long id = 710000000L + Math.abs(System.nanoTime() % 100000L);
        File target = new File(KuwoDownloadManager.baseDir(context), id + ".mp3");
        target.delete();
        final boolean[] cancelOk = {false};
        final AtomicReference<Thread> worker = new AtomicReference<>();
        KuwoDownloadManager.beforeCommitHookForTests = taskId -> {
            worker.set(Thread.currentThread());
            // 从独立线程取消并 join，避免 worker 自己 interrupt 自己
            Thread canceller = new Thread(() -> cancelOk[0] = KuwoDownloadManager.cancelDownload(id));
            canceller.start();
            canceller.join(3000L);
        };
        try {
            withSyntheticMp3Source(() -> {
                KuwoDownloadManager.download(context, songForDownload(id), "128.mp3");
                // 等 worker 进入钩子并完成取消后退出整个 runTask
                long deadline = System.currentTimeMillis() + 5000L;
                while (worker.get() == null && System.currentTimeMillis() < deadline) {
                    Thread.yield();
                }
                Thread w = worker.get();
                assertTrue("worker thread never reached commit hook", w != null);
                w.join(6000L);
                assertFalse("worker did not finish in time", w.isAlive());
            });
            assertTrue(cancelOk[0]);
            assertFalse("cancelled task must not commit target file", target.exists());
            assertFalse("cancelled task must not appear in completed index", indexHas(id));
            assertFalse(KuwoDownloadManager.isDownloading(id));
            assertFalse(failedHas(id));
        } finally {
            target.delete();
            KuwoDownloadManager.delete(context, id);
        }
    }

    @Test public void cancelAfterCommitReturnsFalseAndKeepsCommittedFileAndIndex() throws Exception {
        final Context context = ApplicationProvider.getApplicationContext();
        final long id = 720000000L + Math.abs(System.nanoTime() % 100000L);
        File target = new File(KuwoDownloadManager.baseDir(context), id + ".mp3");
        target.delete();
        final AtomicReference<Thread> worker = new AtomicReference<>();
        KuwoDownloadManager.beforeCommitHookForTests = taskId -> worker.set(Thread.currentThread());
        try {
            withSyntheticMp3Source(() -> {
                KuwoDownloadManager.download(context, songForDownload(id), "128.mp3");
                long deadline = System.currentTimeMillis() + 5000L;
                while (worker.get() == null && System.currentTimeMillis() < deadline) Thread.yield();
                Thread w = worker.get();
                assertTrue(w != null);
                w.join(6000L);
                assertFalse(w.isAlive());
            });
            assertTrue(target.isFile());
            assertTrue(indexHas(id));
            assertFalse("已提交完成的任务不能被取消掉界面记录", KuwoDownloadManager.cancelDownload(id));
            assertTrue("取消已完成任务不得删文件", target.isFile());
            assertTrue(indexHas(id));
        } finally {
            KuwoDownloadManager.delete(context, id);
            target.delete();
        }
    }

    @Test public void concurrentCancelAndCommitAlwaysObeyAtomicInvariant() throws Exception {
        final Context context = ApplicationProvider.getApplicationContext();
        for (int i = 0; i < 15; i++) {
            final long id = 730000000L + i * 1009L + Math.abs(System.nanoTime() % 1000L);
            File target = new File(KuwoDownloadManager.baseDir(context), id + ".mp3");
            target.delete();
            final CyclicBarrier barrier = new CyclicBarrier(2);
            final AtomicReference<Thread> worker = new AtomicReference<>();
            KuwoDownloadManager.beforeCommitHookForTests = taskId -> {
                worker.set(Thread.currentThread());
                barrier.await(3, TimeUnit.SECONDS);
            };
            final boolean[] cancelResult = {false};
            try {
                withSyntheticMp3Source(() -> {
                    KuwoDownloadManager.download(context, songForDownload(id), "128.mp3");
                    barrier.await(3, TimeUnit.SECONDS);
                    cancelResult[0] = KuwoDownloadManager.cancelDownload(id);
                    Thread w = worker.get();
                    assertTrue(w != null);
                    w.join(6000L);
                    assertFalse("worker stuck", w.isAlive());
                });
                boolean fileThere = target.isFile();
                boolean indexThere = indexHas(id);
                assertFalse(KuwoDownloadManager.isDownloading(id));
                if (cancelResult[0]) {
                    assertFalse("cancel returned true but file was committed on iter " + i, fileThere);
                    assertFalse("cancel returned true but index entry committed on iter " + i, indexThere);
                } else {
                    assertTrue("cancel returned false (committed) but file missing on iter " + i, fileThere);
                    assertTrue("cancel returned false but index entry missing on iter " + i, indexThere);
                }
            } finally {
                KuwoDownloadManager.beforeCommitHookForTests = null;
                KuwoDownloadManager.delete(context, id);
                target.delete();
            }
        }
    }
}
