package com.RobinNotBad.BiliClient.util;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import android.content.Context;

import androidx.test.core.app.ApplicationProvider;

import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.RobolectricTestRunner;

import java.io.File;
import java.io.FileOutputStream;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;

/** 酷我下载索引单测：JSON 往返、缺失文件过滤与损坏索引容错（不联网）。 */
@RunWith(RobolectricTestRunner.class)
public class KuwoDownloadManagerTest {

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
}
