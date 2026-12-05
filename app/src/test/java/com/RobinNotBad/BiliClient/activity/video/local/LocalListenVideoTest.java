package com.RobinNotBad.BiliClient.activity.video.local;

import static org.junit.Assert.assertEquals;

import com.RobinNotBad.BiliClient.model.LocalVideo;
import com.RobinNotBad.BiliClient.model.VideoCard;

import org.junit.Rule;
import org.junit.Test;
import org.junit.rules.TemporaryFolder;
import org.junit.runner.RunWith;
import org.robolectric.RobolectricTestRunner;

import java.io.File;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;

/**
 * 缓存页「听视频」队列组装回归。
 *
 * <p>缓存视频的 video.mp4 与纯音频缓存的 audio.m4a 都要能进本地音频队列；
 * 文件缺失的条目跳过，单集用目录名、多P 用「目录名 · 分P名」。
 */
@RunWith(RobolectricTestRunner.class)
public class LocalListenVideoTest {

    @Rule
    public TemporaryFolder temp = new TemporaryFolder();

    @Test
    public void includesVideoAndAudioPartsInOrder() throws Exception {
        File video = temp.newFile("video.mp4");
        File audio = temp.newFile("audio.m4a");

        LocalVideo item = new LocalVideo();
        item.title = "合集";
        item.cover = "/cover.png";
        item.pageList = new ArrayList<>(Arrays.asList("P1", "P2"));
        item.videoFileList = new ArrayList<>(Arrays.asList(
                video.getAbsolutePath(), audio.getAbsolutePath()));

        ArrayList<VideoCard> cards = LocalListActivity.buildVideoAudioItems(
                Collections.singletonList(item));

        assertEquals("video.mp4 与 audio.m4a 都应入队", 2, cards.size());
        assertEquals("P1", "合集 · P1", cards.get(0).title);
        assertEquals(video.getAbsolutePath(), cards.get(0).localPath);
        assertEquals("P2", "合集 · P2", cards.get(1).title);
        assertEquals(audio.getAbsolutePath(), cards.get(1).localPath);
        assertEquals("本地缓存", cards.get(0).upName);
    }

    @Test
    public void singleItemUsesFolderTitleAndSkipsMissingFile() throws Exception {
        File video = temp.newFile("single.mp4");
        LocalVideo item = new LocalVideo();
        item.title = "单集标题";
        item.videoFileList = new ArrayList<>(Arrays.asList(
                video.getAbsolutePath(), video.getAbsolutePath() + ".missing"));

        ArrayList<VideoCard> cards = LocalListActivity.buildVideoAudioItems(
                Collections.singletonList(item));

        assertEquals("缺失文件应跳过", 1, cards.size());
        assertEquals("单集用目录名", "单集标题", cards.get(0).title);
    }

    @Test
    public void emptyAndNullInputsAreSafe() {
        assertEquals(0, LocalListActivity.buildVideoAudioItems(null).size());
        assertEquals(0, LocalListActivity.buildVideoAudioItems(new ArrayList<>()).size());
    }
}