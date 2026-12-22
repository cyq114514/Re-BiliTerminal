package com.RobinNotBad.BiliClient.api;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import com.RobinNotBad.BiliClient.model.VideoCard;

import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.RobolectricTestRunner;

import java.util.ArrayList;

/**
 * 收藏夹 v3 内容解析：音频(type=12)现在必须保留为 audio 卡片并交给音乐播放器，
 * 视频合集(21)等不支持的仍跳过；视频(2)逻辑保持原样。
 */
@RunWith(RobolectricTestRunner.class)
public class FavoriteMediaParseTest {

    @Test
    public void keepsAudioFavoriteAsAudioCard() {
        FavoriteApi.V3Media item = new FavoriteApi.V3Media();
        item.type = 12;
        item.id = 12023;
        item.title = "威風堂堂";
        item.cover = "http://i0.hdslb.com/bfs/music/cover.jpg";
        item.duration = 200;
        item.attr = 0;
        item.bvid = "";
        item.upper = new RecommendApi.Owner();
        item.upper.name = "测试UP";
        item.cnt_info = new FavoriteApi.V3Count();
        item.cnt_info.play = 123456;

        ArrayList<VideoCard> out = new ArrayList<>();
        FavoriteApi.appendMedia(item, out);

        assertEquals(1, out.size());
        VideoCard card = out.get(0);
        assertEquals("audio", card.type);
        assertEquals(12023, card.aid);
        assertEquals("", card.bvid);
        assertEquals(0, card.cid);
        assertEquals("威風堂堂", card.title);
        assertEquals("测试UP", card.upName);
        assertEquals(200, card.duration);
        assertFalse(card.invalid);
        assertTrue(card.view.endsWith("播放"));
    }

    @Test
    public void marksInvalidAudioAndNormalizesMillisecondDuration() {
        FavoriteApi.V3Media item = new FavoriteApi.V3Media();
        item.type = 12;
        item.id = 999;
        item.title = "失效音频";
        item.duration = 240_000; // 毫秒，应折算为 240 秒
        item.attr = 1;
        item.cnt_info = new FavoriteApi.V3Count();
        item.cnt_info.play = 0;

        ArrayList<VideoCard> out = new ArrayList<>();
        FavoriteApi.appendMedia(item, out);

        assertEquals(1, out.size());
        assertEquals("audio", out.get(0).type);
        assertEquals(240, out.get(0).duration);
        assertTrue(out.get(0).invalid);
        assertEquals("已失效", out.get(0).view);
    }

    @Test
    public void keepsVideoAndSkipsUnsupportedCollection() {
        FavoriteApi.V3Media video = new FavoriteApi.V3Media();
        video.type = 2;
        video.id = 1001;
        video.title = "普通视频";
        video.bvid = "BV1xx411c7xx";
        video.duration = 300;
        video.ugc = new FavoriteApi.V3Ugc();
        video.ugc.first_cid = 2002;
        video.cnt_info = new FavoriteApi.V3Count();
        video.cnt_info.play = 500;

        FavoriteApi.V3Media collection = new FavoriteApi.V3Media();
        collection.type = 21;
        collection.id = 3003;
        collection.title = "视频合集";

        ArrayList<VideoCard> out = new ArrayList<>();
        FavoriteApi.appendMedia(video, out);
        FavoriteApi.appendMedia(collection, out);

        assertEquals(1, out.size());
        VideoCard card = out.get(0);
        assertEquals("video", card.type);
        assertEquals(1001, card.aid);
        assertEquals("BV1xx411c7xx", card.bvid);
        assertEquals(2002, card.cid);
        assertEquals(300, card.duration);
    }
}
