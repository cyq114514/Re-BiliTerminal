package com.RobinNotBad.BiliClient.activity.video.local;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertTrue;

import com.RobinNotBad.BiliClient.model.LocalVideo;
import com.RobinNotBad.BiliClient.model.ShortVideoItem;

import org.junit.Rule;
import org.junit.Test;
import org.junit.rules.TemporaryFolder;

import java.io.File;
import java.io.FileOutputStream;
import java.io.IOException;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.Random;
import java.util.Set;

/** 缓存刷视频：目录扫描口径与信息流条目组装。 */
public class LocalFeedItemsTest {

    @Rule
    public TemporaryFolder tmp = new TemporaryFolder();

    @Test
    public void expandsEachCachedEpisodeAndSkipsAudioDownloadingAndMissingFiles() throws Exception {
        File root = tmp.newFolder("cache");

        File single = folder(root, "单集作品");
        write(new File(single, "video.mp4"), 10);
        write(new File(single, "cover.png"), 4);

        File multi = folder(root, "多集作品");
        File page1 = folder(multi, "第1话");
        write(new File(page1, "video.mp4"), 10);
        write(new File(page1, "cover.png"), 4);
        File page2 = folder(multi, "第2话");
        write(new File(page2, "video.mp4"), 10);
        write(new File(multi, "cover.png"), 4);

        // 只有音频：只进听歌模式，不进视频信息流
        File audio = folder(root, "纯音频");
        write(new File(audio, "audio.m4a"), 10);

        // 仍在下载中的单集与分集都要跳过（扫描器以 .DOWNLOADING 占位为准）
        File downloading = folder(root, "下载中");
        write(new File(downloading, "video.mp4"), 10);
        write(new File(downloading, ".DOWNLOADING"), 1);

        ArrayList<LocalVideo> scanned = new ArrayList<>();
        LocalCacheScanner.scan(scanned, root);
        ArrayList<ShortVideoItem> items = LocalFeedItems.build(scanned, null);

        assertEquals(3, items.size());
        java.util.Map<String, ShortVideoItem> byTitle = new java.util.HashMap<>();
        for (ShortVideoItem item : items) byTitle.put(item.title, item);
        assertEquals(new java.util.HashSet<>(java.util.Arrays.asList(
                "单集作品", "多集作品 · 第1话", "多集作品 · 第2话")), byTitle.keySet());
        ShortVideoItem singleItem = byTitle.get("单集作品");
        ShortVideoItem pageOne = byTitle.get("多集作品 · 第1话");
        ShortVideoItem pageTwo = byTitle.get("多集作品 · 第2话");
        assertEquals("本地缓存", singleItem.authorName);
        assertEquals(new File(single, "video.mp4").getAbsolutePath(), singleItem.localPath);
        assertEquals(new File(single, "cover.png").getAbsolutePath(), singleItem.cover);
        assertEquals(new File(page1, "cover.png").getAbsolutePath(), pageOne.cover);
        // 分集没有自己的封面时回落到作品层封面
        assertEquals(new File(multi, "cover.png").getAbsolutePath(), pageTwo.cover);
        for (ShortVideoItem item : items) {
            assertTrue(item.localPath.endsWith("video.mp4"));
            assertTrue(new File(item.localPath).isFile());
        }
    }

    @Test
    public void skipsNilUnreadableAndNonVideoEntries() throws Exception {
        File root = tmp.newFolder("cache2");
        LocalVideo audioOnly = new LocalVideo();
        audioOnly.title = "纯音频";
        audioOnly.audioOnly = true;
        audioOnly.videoFileList = new ArrayList<>(java.util.Collections.singletonList(
                new File(root, "whatever.mp4").getAbsolutePath()));
        LocalVideo missing = new LocalVideo();
        missing.title = "已删除";
        missing.videoFileList = new ArrayList<>(java.util.Arrays.asList(
                new File(root, "missing.mp4").getAbsolutePath(),
                new File(root, "audio.m4a").getAbsolutePath()));
        ArrayList<LocalVideo> videos = new ArrayList<>(java.util.Arrays.asList(audioOnly, missing, null));

        assertTrue(LocalFeedItems.build(videos, null).isEmpty());
        assertTrue(LocalFeedItems.build(null, null).isEmpty());
    }

    @Test
    public void shuffleKeepsEveryEpisodeExactlyOnce() throws Exception {
        File root = tmp.newFolder("cache3");
        for (int i = 0; i < 6; i++) {
            File dir = folder(root, "作品" + i);
            write(new File(dir, "video.mp4"), 8);
        }
        ArrayList<LocalVideo> scanned = new ArrayList<>();
        LocalCacheScanner.scan(scanned, root);
        ArrayList<ShortVideoItem> ordered = LocalFeedItems.build(scanned, null);
        ArrayList<ShortVideoItem> shuffled = LocalFeedItems.build(scanned, new Random(42));
        assertEquals(6, ordered.size());
        assertEquals(6, shuffled.size());
        Set<String> paths = new HashSet<>();
        for (ShortVideoItem item : shuffled) assertTrue("重复条目：" + item.localPath, paths.add(item.localPath));
        for (ShortVideoItem item : ordered) assertTrue(paths.contains(item.localPath));
    }

    @Test
    public void verifiesTheCurrentRootAndFreshDownloadMarkerBeforeOpening() throws Exception {
        File root = tmp.newFolder("cache-root");
        File work = folder(root, "work");
        File episode = folder(work, "only-downloaded-episode");
        File media = new File(episode, "video.mp4");
        write(media, 8);
        ArrayList<LocalVideo> scanned = new ArrayList<>();
        LocalCacheScanner.scan(scanned, root);
        assertEquals("work · only-downloaded-episode", LocalFeedItems.build(scanned, null).get(0).title);
        assertTrue(LocalFeedItems.isReadableVideo(root, media.getAbsolutePath()));
        File downloading = new File(episode, ".DOWNLOADING");
        assertTrue(downloading.createNewFile());
        assertTrue(LocalFeedItems.build(scanned, null).isEmpty());
        assertTrue(!LocalFeedItems.isReadableVideo(root, media.getAbsolutePath()));
        assertTrue(downloading.delete());
        assertTrue(media.delete());
        assertTrue(!LocalFeedItems.isReadableVideo(root, media.getAbsolutePath()));
        write(media, 0);
        assertTrue(!LocalFeedItems.isReadableVideo(root, media.getAbsolutePath()));
        File elsewhere = tmp.newFolder("outside-cache");
        File other = new File(elsewhere, "video.mp4");
        write(other, 8);
        assertTrue(!LocalFeedItems.isReadableVideo(root, other.getAbsolutePath()));
    }

    private static File folder(File parent, String name) throws IOException {
        File dir = new File(parent, name);
        if (!dir.mkdirs()) throw new IOException("mkdir failed: " + dir);
        return dir;
    }

    private static void write(File file, int bytes) throws IOException {
        try (FileOutputStream out = new FileOutputStream(file)) {
            out.write(new byte[bytes]);
        }
    }
}
