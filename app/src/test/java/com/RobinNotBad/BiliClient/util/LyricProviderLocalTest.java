package com.RobinNotBad.BiliClient.util;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

import com.RobinNotBad.BiliClient.model.VideoCard;
import com.RobinNotBad.BiliClient.util.music.LrcParser;

import org.junit.Rule;
import org.junit.Test;
import org.junit.rules.TemporaryFolder;
import org.junit.runner.RunWith;
import org.robolectric.RobolectricTestRunner;

import java.io.File;
import java.util.ArrayList;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;

/**
 * 随缓存落盘的歌词（R2，2026-11-21）：下载时写 `lyrics.json`，离线听歌直接读。
 *
 * <p>钉住的契约：文件名固定、JSON 行级字段与 24h 网络缓存一致（可选 `w` 保留逐字区间）、
 * 已有文件不被覆盖、空歌词不落盘。播放侧 `load/readCache` 的优先级由这些行为保证。
 */
@RunWith(RobolectricTestRunner.class)
public class LyricProviderLocalTest {

    @Rule
    public TemporaryFolder temp = new TemporaryFolder();

    private VideoCard localItem(File media) {
        VideoCard item = new VideoCard();
        item.title = "测试歌曲";
        item.localPath = media.getAbsolutePath();
        return item;
    }

    private LyricProvider.Lyrics sample(String source, long timeMs, String text) {
        LyricProvider.Lyrics lyrics = new LyricProvider.Lyrics();
        lyrics.source = source;
        LyricProvider.Line line = new LyricProvider.Line();
        line.timeMs = timeMs;
        line.text = text;
        lyrics.lines.add(line);
        return lyrics;
    }

    @Test
    public void writeThenReadRoundTrip() throws Exception {
        File media = temp.newFile("audio.m4a");
        VideoCard item = localItem(media);
        LyricProvider.writeLocal(item, sample("网易云：歌名 - 歌手", 1234, "第一句"));

        assertTrue(new File(media.getParentFile(), "lyrics.json").exists());

        LyricProvider.Lyrics read = LyricProvider.readLocal(item);
        assertNotNull(read);
        assertEquals("网易云：歌名 - 歌手", read.source);
        assertEquals(1, read.lines.size());
        assertEquals(1234, read.lines.get(0).timeMs);
        assertEquals("第一句", read.lines.get(0).text);
    }

    @Test
    public void existingLocalLyricsAreNotOverwritten() throws Exception {
        File media = temp.newFile("audio.m4a");
        VideoCard item = localItem(media);
        LyricProvider.writeLocal(item, sample("B站字幕", 10, "原文"));
        LyricProvider.writeLocal(item, sample("网易云：另一首", 20, "覆盖"));

        LyricProvider.Lyrics read = LyricProvider.readLocal(item);
        assertNotNull(read);
        assertEquals("B站字幕", read.source);
        assertEquals("原文", read.lines.get(0).text);
    }

    @Test
    public void readLocalReturnsNullWhenNoFile() throws Exception {
        File media = temp.newFile("audio.m4a");
        assertNull(LyricProvider.readLocal(localItem(media)));
    }

    @Test
    public void emptyLyricsWriteNothing() throws Exception {
        File media = temp.newFile("audio.m4a");
        LyricProvider.writeLocal(localItem(media), new LyricProvider.Lyrics());
        assertFalse(new File(media.getParentFile(), "lyrics.json").exists());
    }

    @Test
    public void keySeparatesOnlineCidFromLocalPath() throws Exception {
        VideoCard online = new VideoCard();
        online.cid = 9527;
        assertEquals("c9527", LyricProvider.keyOf(online));

        File media = temp.newFile("audio.m4a");
        VideoCard local = localItem(media);
        assertEquals("p" + media.getAbsolutePath(), LyricProvider.keyOf(local));

        assertTrue(LyricProvider.hasLocalPath(local));
        assertFalse(LyricProvider.hasLocalPath(online));
    }

    @Test
    public void wordTimingSpansSurviveLocalRoundTripAndPlainLinesStayPlain() throws Exception {
        File media = temp.newFile("song.flac");
        VideoCard item = localItem(media);
        LyricProvider.Lyrics lyrics = sample("酷我逐字歌词", 1000, "你好");
        LrcParser.WordSpan w1 = new LrcParser.WordSpan(1000, 1300, "你");
        LrcParser.WordSpan w2 = new LrcParser.WordSpan(1300, 1800, "好");
        lyrics.lines.get(0).words = new ArrayList<>();
        lyrics.lines.get(0).words.add(w1);
        lyrics.lines.get(0).words.add(w2);
        LyricProvider.Line plain = new LyricProvider.Line();
        plain.timeMs = 2000;
        plain.text = "第二行";
        lyrics.lines.add(plain);

        LyricProvider.writeLocal(item, lyrics);
        LyricProvider.Lyrics read = LyricProvider.readLocal(item);
        assertNotNull(read);
        assertEquals(2, read.lines.size());
        assertNotNull(read.lines.get(0).words);
        assertEquals(2, read.lines.get(0).words.size());
        assertEquals(1300, read.lines.get(0).words.get(1).startMs);
        assertEquals(1800, read.lines.get(0).words.get(1).endMs);
        assertEquals("好", read.lines.get(0).words.get(1).text);
        assertNull("行级歌词不应被补造逐字片段", read.lines.get(1).words);
        assertFalse("写完后不应残留 .tmp", new File(media.getParentFile(), "lyrics.json.tmp").exists());
    }

    @Test
    public void kuwoSongsSharingDirectoryHaveIsolatedSidecarsAndMediaTagGuard() throws Exception {
        File dir = temp.newFolder("shared-kuwo");
        File fileA = new File(dir, "songA.flac");
        File fileB = new File(dir, "songB.flac");
        assertTrue(fileA.createNewFile());
        assertTrue(fileB.createNewFile());

        VideoCard a = localItem(fileA);
        a.audioSource = "kuwo";
        VideoCard b = localItem(fileB);
        b.audioSource = "kuwo";

        LyricProvider.Lyrics la = sample("A歌词", 111L, "甲的歌词");
        la.lines.get(0).words = new ArrayList<>();
        la.lines.get(0).words.add(new LrcParser.WordSpan(111, 222, "甲"));
        LyricProvider.Lyrics lb = sample("B歌词", 999L, "乙的歌词");

        LyricProvider.writeLocal(a, la);
        LyricProvider.writeLocal(b, lb);

        // 不写共享目录 lyrics.json；每首各有自己的 sidecar
        assertFalse(new File(dir, "lyrics.json").exists());
        assertTrue(new File(dir, "songA.flac.lyrics.json").isFile());
        assertTrue(new File(dir, "songB.flac.lyrics.json").isFile());

        // 即便目录里另有其他来源写下的 lyrics.json，酷我曲目也不读它
        LyricProvider.writeLocal(dir, sample("干扰源", 1L, "别的歌"));
        assertTrue(new File(dir, "lyrics.json").isFile());

        LyricProvider.Lyrics ra = LyricProvider.readLocal(a);
        LyricProvider.Lyrics rb = LyricProvider.readLocal(b);
        assertNotNull(ra);
        assertNotNull(rb);
        assertEquals("甲的歌词", ra.lines.get(0).text);
        assertEquals("乙的歌词", rb.lines.get(0).text);
        assertNotNull(ra.lines.get(0).words);
        assertEquals("甲", ra.lines.get(0).words.get(0).text);

        // 人为篡改/错拷 sidecar 内容导致内嵌 media 文件名不匹配时拒绝读取，不串到本曲
        String rawB = com.RobinNotBad.BiliClient.util.FileUtil.readString(
                new File(dir, "songB.flac.lyrics.json")).replace("\"media\":\"songB.flac\"", "\"media\":\"songA.flac\"");
        try (java.io.FileOutputStream out = new java.io.FileOutputStream(new File(dir, "songB.flac.lyrics.json"))) {
            out.write(rawB.getBytes("UTF-8"));
        }
        assertNull("media 标签与文件名不一致的 sidecar 必须拒绝", LyricProvider.readLocal(b));
        assertEquals("甲的歌词", LyricProvider.readLocal(a).lines.get(0).text);
    }

    @Test
    public void concurrentKuwoSidecarWritesInSameDirectoryStayPerTrack() throws Exception {
        final File dir = temp.newFolder("concurrent-kuwo");
        final int count = 4;
        final VideoCard[] cards = new VideoCard[count];
        for (int i = 0; i < count; i++) {
            File media = new File(dir, "track" + i + ".flac");
            assertTrue(media.createNewFile());
            cards[i] = localItem(media);
            cards[i].audioSource = "kuwo";
            cards[i].aid = 1000 + i;
        }
        ExecutorService pool = Executors.newFixedThreadPool(count);
        final CountDownLatch ready = new CountDownLatch(count);
        final CountDownLatch go = new CountDownLatch(1);
        try {
            java.util.List<Future<?>> futures = new ArrayList<>();
            for (int i = 0; i < count; i++) {
                final int index = i;
                futures.add(pool.submit(() -> {
                    try {
                        ready.countDown();
                        go.await(3, TimeUnit.SECONDS);
                        LyricProvider.writeLocal(cards[index],
                                sample("歌词" + index, 100L + index, "并发行" + index));
                    } catch (InterruptedException e) {
                        Thread.currentThread().interrupt();
                    }
                }));
            }
            assertTrue(ready.await(3, TimeUnit.SECONDS));
            go.countDown();
            for (Future<?> f : futures) f.get(5, TimeUnit.SECONDS);
        } finally {
            pool.shutdownNow();
        }
        assertFalse(new File(dir, "lyrics.json").exists());
        for (int i = 0; i < count; i++) {
            LyricProvider.Lyrics read = LyricProvider.readLocal(cards[i]);
            assertNotNull("track " + i + " must be readable", read);
            assertEquals("并发行" + i, read.lines.get(0).text);
            assertTrue("track " + i + " sidecar must carry its own media tag",
                    new File(cards[i].localPath + ".lyrics.json").isFile());
        }
    }

    @Test
    public void exportSidecarMigrationUpdatesMediaNameAndFailureKeepsSourceIntact() throws Exception {
        File dir = temp.newFolder("export-migrate");
        File source = new File(dir, "oldName.flac");
        assertTrue(source.createNewFile());
        VideoCard card = localItem(source);
        card.audioSource = "kuwo";
        LyricProvider.Lyrics lyrics = sample("酷我逐字歌词", 555L, "导出歌词");
        lyrics.lines.get(0).words = new ArrayList<>();
        lyrics.lines.get(0).words.add(new LrcParser.WordSpan(555, 800, "导"));
        LyricProvider.writeLocal(card, lyrics);
        File sourceSide = new File(source.getAbsolutePath() + ".lyrics.json");
        assertTrue(sourceSide.isFile());

        // 目标 sidecar 已存在时迁移必须失败且不覆盖任何一边
        File exported = new File(dir, "exported.flac");
        assertTrue(exported.createNewFile());
        File occupied = new File(exported.getAbsolutePath() + ".lyrics.json");
        try (java.io.FileOutputStream out = new java.io.FileOutputStream(occupied)) {
            out.write("{\"keep\":true}".getBytes("UTF-8"));
        }
        assertFalse(LyricProvider.migrateLocalSidecarForExport(
                source.getAbsolutePath(), exported.getAbsolutePath()));
        assertTrue("source sidecar must remain after failed migration", sourceSide.isFile());
        assertNotNull(LyricProvider.readLocal(card));
        assertEquals("{\"keep\":true}", com.RobinNotBad.BiliClient.util.FileUtil.readString(occupied));
        assertFalse(new File(dir, "exported.flac.lyrics.json.tmp").exists());

        // 正常迁移：新 sidecar 的 media 改为新文件名，逐字区间保留，旧 sidecar 清理
        File exported2 = new File(dir, "exported2.flac");
        assertTrue(exported2.createNewFile());
        assertTrue(LyricProvider.migrateLocalSidecarForExport(
                source.getAbsolutePath(), exported2.getAbsolutePath()));
        assertFalse("old sidecar must be removed only after new sidecar is durable", sourceSide.exists());
        File newSide = new File(exported2.getAbsolutePath() + ".lyrics.json");
        assertTrue(newSide.isFile());
        String raw = com.RobinNotBad.BiliClient.util.FileUtil.readString(newSide);
        assertTrue(raw.contains("\"media\":\"exported2.flac\""));
        assertFalse(raw.contains("\"media\":\"oldName.flac\""));
        VideoCard exportedCard = localItem(exported2);
        exportedCard.audioSource = "kuwo";
        LyricProvider.Lyrics read = LyricProvider.readLocal(exportedCard);
        assertNotNull(read);
        assertEquals("导出歌词", read.lines.get(0).text);
        assertNotNull(read.lines.get(0).words);
        assertEquals("导", read.lines.get(0).words.get(0).text);
        assertNull("旧路径已迁移，不应再读到旧 sidecar", LyricProvider.readLocal(card));
        assertTrue("occupied sidecar from earlier failure must be untouched",
                occupied.isFile());
    }
}