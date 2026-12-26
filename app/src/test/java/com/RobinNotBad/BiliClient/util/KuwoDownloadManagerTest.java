package com.RobinNotBad.BiliClient.util;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

import android.Manifest;
import android.content.Context;
import android.os.Environment;

import androidx.test.core.app.ApplicationProvider;

import com.RobinNotBad.BiliClient.model.KuwoSong;

import org.junit.After;
import org.junit.Before;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.Shadows;
import org.robolectric.shadows.ShadowEnvironment;
import org.robolectric.util.ReflectionHelpers;

import com.RobinNotBad.BiliClient.BiliTerminal;
import com.RobinNotBad.BiliClient.api.KuwoApi;

import java.io.File;
import java.io.FileOutputStream;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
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

    // ---------- 下载/导出事务：索引失败不得覆盖/删除旧文件，导出 sidecar media 同步更新 ----------

    private static File currentIndexFile(Context context) {
        return new File(KuwoDownloadManager.baseDir(context), "downloads.json");
    }

    private static void seedIndexEntry(Context context, long id, File file) {
        File index = currentIndexFile(context);
        List<KuwoDownloadManager.DownloadedSong> all = KuwoDownloadManager.loadIndex(index);
        List<KuwoDownloadManager.DownloadedSong> next = new ArrayList<>();
        for (KuwoDownloadManager.DownloadedSong s : all) {
            if (s != null && s.id != id) next.add(s);
        }
        KuwoDownloadManager.DownloadedSong e = new KuwoDownloadManager.DownloadedSong();
        e.id = id; e.name = "合成歌曲" + id; e.artist = "测试歌手";
        e.filePath = file.getAbsolutePath(); e.format = "mp3"; e.label = "128K MP3";
        e.bitrate = 128; e.sizeBytes = file.length();
        next.add(0, e);
        assertTrue(KuwoDownloadManager.saveIndex(index, next));
    }

    private static KuwoDownloadManager.DownloadedSong findIndexEntry(Context context, long id) {
        for (KuwoDownloadManager.DownloadedSong s : KuwoDownloadManager.loadIndex(currentIndexFile(context))) {
            if (s != null && s.id == id) return s;
        }
        return null;
    }

    private static void removeIndexEntry(Context context, long id) {
        File index = currentIndexFile(context);
        List<KuwoDownloadManager.DownloadedSong> all = KuwoDownloadManager.loadIndex(index);
        List<KuwoDownloadManager.DownloadedSong> next = new ArrayList<>();
        for (KuwoDownloadManager.DownloadedSong s : all) if (s != null && s.id != id) next.add(s);
        KuwoDownloadManager.saveIndex(index, next);
    }

    private static File forceIndexSaveFailure(Context context) {
        File tmp = new File(currentIndexFile(context).getAbsolutePath() + ".tmp");
        if (tmp.exists() && tmp.isFile()) assertTrue(tmp.delete());
        assertTrue("mkdir tmp dir for forced saveIndex failure", tmp.mkdirs());
        return tmp;
    }

    private static void clearForcedIndexSaveFailure(File tmpDir) {
        if (tmpDir != null && tmpDir.exists()) assertTrue(tmpDir.delete());
    }

    private static void writeBytes(File f, byte[] data) throws Exception {
        File parent = f.getParentFile();
        if (parent != null && !parent.exists()) assertTrue(parent.mkdirs());
        try (FileOutputStream out = new FileOutputStream(f)) { out.write(data); }
    }

    private static byte[] readBytes(File f) throws Exception {
        byte[] out = new byte[(int) f.length()];
        try (java.io.FileInputStream in = new java.io.FileInputStream(f)) {
            int off = 0, n;
            while (off < out.length && (n = in.read(out, off, out.length - off)) >= 0) off += n;
        }
        return out;
    }

    private static void attachCommitWorkerWatcher(AtomicReference<Thread> worker) {
        KuwoDownloadManager.beforeCommitHookForTests = taskId -> worker.set(Thread.currentThread());
    }

    private static void awaitWorkerFinished(AtomicReference<Thread> worker, long timeoutMs) throws Exception {
        long deadline = System.currentTimeMillis() + timeoutMs;
        while (worker.get() == null && System.currentTimeMillis() < deadline) Thread.sleep(10L);
        Thread t = worker.get();
        assertTrue("worker never reached commit hook", t != null);
        t.join(timeoutMs);
        assertFalse("worker did not finish", t.isAlive());
    }

    @Test public void redownloadIndexFailureKeepsExistingAudioAndIndex() throws Exception {
        final Context context = ApplicationProvider.getApplicationContext();
        final long id = 810000000L + Math.abs(System.nanoTime() % 100000L);
        final File oldFile = new File(KuwoDownloadManager.baseDir(context), id + ".mp3");
        final byte[] oldBytes = "OLD_AUDIO_MUST_SURVIVE".getBytes(StandardCharsets.UTF_8);
        writeBytes(oldFile, oldBytes);
        seedIndexEntry(context, id, oldFile);
        final File tmpDir = forceIndexSaveFailure(context);
        final AtomicReference<Thread> worker = new AtomicReference<>();
        try {
            attachCommitWorkerWatcher(worker);
            withSyntheticMp3Source(() -> {
                KuwoDownloadManager.download(context, songForDownload(id), "128.mp3");
                awaitWorkerFinished(worker, 6000L);
            });
            assertTrue("index save failure must not delete existing audio", oldFile.isFile());
            assertTrue("existing audio bytes must stay intact when index commit fails",
                    java.util.Arrays.equals(oldBytes, readBytes(oldFile)));
            KuwoDownloadManager.DownloadedSong entry = findIndexEntry(context, id);
            assertTrue(entry != null);
            assertEquals(oldFile.getAbsolutePath(), entry.filePath);
            assertEquals(oldBytes.length, entry.sizeBytes);
            assertFalse("failed replace should be recorded for retry", !failedHas(id));
        } finally {
            clearForcedIndexSaveFailure(tmpDir);
            oldFile.delete();
            removeIndexEntry(context, id);
        }
    }

    @Test public void retryAfterIndexFailureReplacesOldAudioOnlyAfterSuccess() throws Exception {
        final Context context = ApplicationProvider.getApplicationContext();
        final long id = 820000000L + Math.abs(System.nanoTime() % 100000L);
        final File oldFile = new File(KuwoDownloadManager.baseDir(context), id + ".mp3");
        final byte[] oldBytes = "OLD_AUDIO_RETRY_BASE".getBytes(StandardCharsets.UTF_8);
        writeBytes(oldFile, oldBytes);
        seedIndexEntry(context, id, oldFile);
        final File tmpDir = forceIndexSaveFailure(context);
        final AtomicReference<Thread> worker = new AtomicReference<>();
        try {
            attachCommitWorkerWatcher(worker);
            withSyntheticMp3Source(() -> {
                KuwoDownloadManager.download(context, songForDownload(id), "128.mp3");
                awaitWorkerFinished(worker, 6000L);
                long deadline = System.currentTimeMillis() + 3000L;
                while (System.currentTimeMillis() < deadline && !failedHas(id)) Thread.sleep(20L);
                assertTrue("failed task should be retryable", failedHas(id));
                // 读取索引失败前旧文件仍在
                assertTrue(oldFile.isFile());
                // 解除索引写入故障并重试同一任务（仍使用同一合成客户端，不发真实网络请求）
                clearForcedIndexSaveFailure(tmpDir);
                AtomicReference<Thread> retryWorker = new AtomicReference<>();
                attachCommitWorkerWatcher(retryWorker);
                assertTrue(KuwoDownloadManager.retryFailed(context, id));
                awaitWorkerFinished(retryWorker, 6000L);
                KuwoDownloadManager.DownloadedSong entry = findIndexEntry(context, id);
                assertTrue("index entry must exist after retry", entry != null);
                File committed = new File(entry.filePath);
                assertTrue("committed audio must exist", committed.isFile());
                assertTrue("new audio bytes must be complete", committed.length() > oldBytes.length);
                assertFalse("old path must be cleaned only after durable index switch",
                        oldFile.exists() && !committed.getAbsolutePath().equals(oldFile.getAbsolutePath()));
                assertFalse(failedHas(id));
            });
        } finally {
            clearForcedIndexSaveFailure(tmpDir);
            removeIndexEntry(context, id);
            oldFile.delete();
        }
    }

    @Test public void exportIndexFailureKeepsSourceAndReportsFailure() throws Exception {
        final Context context = ApplicationProvider.getApplicationContext();
        Shadows.shadowOf((android.app.Application) context).grantPermissions(
                Manifest.permission.WRITE_EXTERNAL_STORAGE, Manifest.permission.READ_EXTERNAL_STORAGE);
        ShadowEnvironment.setExternalStorageState(Environment.MEDIA_MOUNTED);
        File publicDir = KuwoDownloadManager.publicMusicDir(context);
        assertTrue("public Music directory should be writable in test env", publicDir != null);
        final long id = 830000000L + Math.abs(System.nanoTime() % 100000L);
        final File source = new File(KuwoDownloadManager.baseDir(context), id + ".mp3");
        final byte[] sourceBytes = "PRIVATE_SOURCE_EXPORT".getBytes(StandardCharsets.UTF_8);
        writeBytes(source, sourceBytes);
        seedIndexEntry(context, id, source);
        Set<String> before = new HashSet<>();
        for (File f : publicDir.listFiles()) before.add(f.getName());
        File[] added = null;
        final File tmpDir = forceIndexSaveFailure(context);
        try {
            KuwoDownloadManager.ExportResult result = KuwoDownloadManager.exportToPublicMusic(context, id);
            assertFalse("index failure must make export fail", result.ok);
            assertTrue("source audio must remain after failed export", source.isFile());
            assertTrue(java.util.Arrays.equals(sourceBytes, readBytes(source)));
            KuwoDownloadManager.DownloadedSong entry = findIndexEntry(context, id);
            assertTrue(entry != null);
            assertEquals(source.getAbsolutePath(), entry.filePath);
            Set<String> after = new HashSet<>();
            for (File f : publicDir.listFiles()) after.add(f.getName());
            after.removeAll(before);
            assertTrue("failed export must not leave committed files in public dir: " + after, after.isEmpty());
        } finally {
            clearForcedIndexSaveFailure(tmpDir);
            source.delete();
            LyricProvider.deleteLocalSidecarForMedia(source.getAbsolutePath());
            removeIndexEntry(context, id);
            File[] now = publicDir.listFiles();
            if (now != null) for (File f : now) if (!before.contains(f.getName())) f.delete();
        }
    }

    @Test public void exportIndexFailureKeepsSourceSidecarAndMediaName() throws Exception {
        final Context context = ApplicationProvider.getApplicationContext();
        Shadows.shadowOf((android.app.Application) context).grantPermissions(
                Manifest.permission.WRITE_EXTERNAL_STORAGE, Manifest.permission.READ_EXTERNAL_STORAGE);
        ShadowEnvironment.setExternalStorageState(Environment.MEDIA_MOUNTED);
        File publicDir = KuwoDownloadManager.publicMusicDir(context);
        assertTrue(publicDir != null);
        final long id = 860000000L + Math.abs(System.nanoTime() % 100000L);
        final File source = new File(KuwoDownloadManager.baseDir(context), id + ".mp3");
        writeBytes(source, "EXPORT_FAIL_SIDECAR_SOURCE".getBytes(StandardCharsets.UTF_8));
        seedIndexEntry(context, id, source);
        com.RobinNotBad.BiliClient.model.VideoCard srcCard = new com.RobinNotBad.BiliClient.model.VideoCard();
        srcCard.type = "audio"; srcCard.audioSource = "kuwo"; srcCard.aid = id;
        srcCard.localPath = source.getAbsolutePath();
        LyricProvider.Lyrics lyrics = new LyricProvider.Lyrics();
        lyrics.source = "酷我歌词";
        LyricProvider.Line line = new LyricProvider.Line();
        line.timeMs = 777L; line.text = "索引失败也应保留歌词";
        lyrics.lines.add(line);
        LyricProvider.writeLocal(srcCard, lyrics);
        File srcSide = new File(source.getAbsolutePath() + ".lyrics.json");
        assertTrue(srcSide.isFile());
        Set<String> before = new HashSet<>();
        for (File f : publicDir.listFiles()) before.add(f.getName());
        final File tmpDir = forceIndexSaveFailure(context);
        try {
            KuwoDownloadManager.ExportResult result = KuwoDownloadManager.exportToPublicMusic(context, id);
            assertFalse("index failure must make export fail", result.ok);
            assertTrue("source audio must remain", source.isFile());
            assertTrue("source sidecar must remain after failed export", srcSide.isFile());
            String raw = new String(readBytes(srcSide), StandardCharsets.UTF_8);
            assertTrue("source sidecar media tag must stay unchanged: " + raw,
                    raw.contains("\"media\":\"" + source.getName() + "\""));
            LyricProvider.Lyrics read = LyricProvider.readLocal(srcCard);
            assertTrue("source lyrics must stay readable", read != null && !read.isEmpty());
            assertEquals("索引失败也应保留歌词", read.lines.get(0).text);
            Set<String> after = new HashSet<>();
            for (File f : publicDir.listFiles()) after.add(f.getName());
            after.removeAll(before);
            assertTrue("failed export must not leave public files or sidecar: " + after, after.isEmpty());
        } finally {
            clearForcedIndexSaveFailure(tmpDir);
            source.delete();
            srcSide.delete();
            removeIndexEntry(context, id);
        }
    }

    @Test public void exportRenamesSidecarWithNewMediaNameAndKeepsTrackIsolation() throws Exception {
        final Context context = ApplicationProvider.getApplicationContext();
        Shadows.shadowOf((android.app.Application) context).grantPermissions(
                Manifest.permission.WRITE_EXTERNAL_STORAGE, Manifest.permission.READ_EXTERNAL_STORAGE);
        ShadowEnvironment.setExternalStorageState(Environment.MEDIA_MOUNTED);
        File publicDir = KuwoDownloadManager.publicMusicDir(context);
        assertTrue(publicDir != null);
        final long id = 840000000L + Math.abs(System.nanoTime() % 100000L);
        final File source = new File(KuwoDownloadManager.baseDir(context), id + ".mp3");
        writeBytes(source, "EXPORT_WITH_LYRICS".getBytes(StandardCharsets.UTF_8));
        seedIndexEntry(context, id, source);
        com.RobinNotBad.BiliClient.model.VideoCard srcCard = new com.RobinNotBad.BiliClient.model.VideoCard();
        srcCard.type = "audio"; srcCard.audioSource = "kuwo"; srcCard.aid = id;
        srcCard.localPath = source.getAbsolutePath();
        LyricProvider.Lyrics lyrics = new LyricProvider.Lyrics();
        lyrics.source = "酷我歌词";
        LyricProvider.Line line = new LyricProvider.Line();
        line.timeMs = 1234; line.text = "导出的歌词";
        line.words = new ArrayList<>();
        line.words.add(new com.RobinNotBad.BiliClient.util.music.LrcParser.WordSpan(1234, 1500, "导出"));
        lyrics.lines.add(line);
        LyricProvider.writeLocal(srcCard, lyrics);
        File srcSide = new File(source.getAbsolutePath() + ".lyrics.json");
        assertTrue(srcSide.isFile());
        File exported = null;
        try {
            KuwoDownloadManager.ExportResult result = KuwoDownloadManager.exportToPublicMusic(context, id);
            assertTrue("export should succeed: " + result.message, result.ok);
            assertTrue(result.file != null && result.file.isFile());
            exported = result.file;
            KuwoDownloadManager.DownloadedSong entry = findIndexEntry(context, id);
            assertTrue(entry != null);
            assertEquals(exported.getAbsolutePath(), entry.filePath);
            assertFalse("source audio removed only after durable export", source.exists());
            assertFalse("old sidecar must be removed after migration", srcSide.exists());
            com.RobinNotBad.BiliClient.model.VideoCard dstCard = new com.RobinNotBad.BiliClient.model.VideoCard();
            dstCard.type = "audio"; dstCard.audioSource = "kuwo"; dstCard.aid = id;
            dstCard.localPath = exported.getAbsolutePath();
            LyricProvider.Lyrics read = LyricProvider.readLocal(dstCard);
            assertTrue("exported per-track sidecar must remain readable with updated media tag", read != null);
            assertEquals("导出的歌词", read.lines.get(0).text);
            assertTrue(read.lines.get(0).words != null && read.lines.get(0).words.size() == 1);
            File dstSide = new File(exported.getAbsolutePath() + ".lyrics.json");
            assertTrue(dstSide.isFile());
            String raw = new String(readBytes(dstSide), StandardCharsets.UTF_8);
            assertTrue("sidecar mediaName must be rewritten to new basename: " + raw,
                    raw.contains("\"media\":\"" + exported.getName() + "\""));
        } finally {
            source.delete();
            LyricProvider.deleteLocalSidecarForMedia(source.getAbsolutePath());
            if (exported != null) {
                exported.delete();
                LyricProvider.deleteLocalSidecarForMedia(exported.getAbsolutePath());
            }
            removeIndexEntry(context, id);
        }
    }

    @Test public void concurrentExportsOfSameSongCommitOneValidPublicFile() throws Exception {
        final Context context = ApplicationProvider.getApplicationContext();
        Shadows.shadowOf((android.app.Application) context).grantPermissions(
                Manifest.permission.WRITE_EXTERNAL_STORAGE, Manifest.permission.READ_EXTERNAL_STORAGE);
        ShadowEnvironment.setExternalStorageState(Environment.MEDIA_MOUNTED);
        File publicDir = KuwoDownloadManager.publicMusicDir(context);
        assertTrue(publicDir != null);
        final long id = 850000000L + Math.abs(System.nanoTime() % 100000L);
        final File source = new File(KuwoDownloadManager.baseDir(context), id + ".mp3");
        final byte[] sourceBytes = "CONCURRENT_EXPORT_AUDIO".getBytes(StandardCharsets.UTF_8);
        writeBytes(source, sourceBytes);
        seedIndexEntry(context, id, source);
        com.RobinNotBad.BiliClient.model.VideoCard srcCard = new com.RobinNotBad.BiliClient.model.VideoCard();
        srcCard.type = "audio"; srcCard.audioSource = "kuwo"; srcCard.aid = id;
        srcCard.localPath = source.getAbsolutePath();
        LyricProvider.Lyrics lyrics = new LyricProvider.Lyrics();
        lyrics.source = "酷我歌词";
        LyricProvider.Line line = new LyricProvider.Line();
        line.timeMs = 321; line.text = "并发导出歌词";
        lyrics.lines.add(line);
        LyricProvider.writeLocal(srcCard, lyrics);
        Set<String> before = new HashSet<>();
        for (File f : publicDir.listFiles()) before.add(f.getName());
        final CyclicBarrier copied = new CyclicBarrier(2);
        KuwoDownloadManager.exportCopyHookForTests = () -> {
            try {
                copied.await(3, TimeUnit.SECONDS);
            } catch (Exception e) {
                throw new RuntimeException(e);
            }
        };
        final java.util.concurrent.atomic.AtomicReference<KuwoDownloadManager.ExportResult> r1 =
                new java.util.concurrent.atomic.AtomicReference<>();
        final java.util.concurrent.atomic.AtomicReference<KuwoDownloadManager.ExportResult> r2 =
                new java.util.concurrent.atomic.AtomicReference<>();
        final java.util.concurrent.atomic.AtomicReference<Throwable> err = new java.util.concurrent.atomic.AtomicReference<>();
        Thread t1 = new Thread(() -> { try { r1.set(KuwoDownloadManager.exportToPublicMusic(context, id)); } catch (Throwable t) { err.compareAndSet(null, t); } });
        Thread t2 = new Thread(() -> { try { r2.set(KuwoDownloadManager.exportToPublicMusic(context, id)); } catch (Throwable t) { err.compareAndSet(null, t); } });
        File exported = null;
        try {
            t1.start(); t2.start();
            t1.join(7000L); t2.join(7000L);
            assertFalse("export worker hung", t1.isAlive() || t2.isAlive());
            assertTrue("export threw: " + err.get(), err.get() == null);
            assertTrue(r1.get() != null && r2.get() != null);
            assertTrue("at least one export must succeed", r1.get().ok || r2.get().ok);
            Set<String> added = new HashSet<>();
            for (File f : publicDir.listFiles()) if (!before.contains(f.getName())) added.add(f.getName());
            assertEquals("no temp/part leftovers and exactly one exported audio+sidecar: " + added, 2, added.size());
            KuwoDownloadManager.DownloadedSong entry = findIndexEntry(context, id);
            assertTrue(entry != null);
            exported = new File(entry.filePath);
            assertTrue("index must point to an existing exported public file", exported.isFile());
            assertTrue(exported.getAbsolutePath().contains(publicDir.getAbsolutePath()));
            assertTrue("exported bytes must match source", java.util.Arrays.equals(sourceBytes, readBytes(exported)));
            assertFalse("source private audio must be deleted only after durable export", source.exists());
            assertFalse("source sidecar must be gone after migration", new File(source.getAbsolutePath() + ".lyrics.json").exists());
            com.RobinNotBad.BiliClient.model.VideoCard dstCard = new com.RobinNotBad.BiliClient.model.VideoCard();
            dstCard.type = "audio"; dstCard.audioSource = "kuwo"; dstCard.aid = id;
            dstCard.localPath = exported.getAbsolutePath();
            LyricProvider.Lyrics read = LyricProvider.readLocal(dstCard);
            assertTrue("exported sidecar must be readable with new media name", read != null);
            assertEquals("并发导出歌词", read.lines.get(0).text);
            for (String name : added) {
                assertFalse("no .part/.tmp files may remain: " + name,
                        name.endsWith(".part") || name.endsWith(".tmp"));
            }
        } finally {
            KuwoDownloadManager.exportCopyHookForTests = null;
            source.delete();
            LyricProvider.deleteLocalSidecarForMedia(source.getAbsolutePath());
            if (exported != null) {
                exported.delete();
                LyricProvider.deleteLocalSidecarForMedia(exported.getAbsolutePath());
            }
            removeIndexEntry(context, id);
            File[] now = publicDir.listFiles();
            if (now != null) for (File f : now) if (!before.contains(f.getName())) f.delete();
        }
    }
}
