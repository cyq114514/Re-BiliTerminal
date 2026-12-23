package com.RobinNotBad.BiliClient.util;

import android.app.Activity;
import android.content.Intent;

import com.RobinNotBad.BiliClient.activity.player.AudioPlayerActivity;
import com.RobinNotBad.BiliClient.model.AudioQueue;
import com.RobinNotBad.BiliClient.model.VideoCard;
import com.RobinNotBad.BiliClient.service.AudioPlayerService;

import org.junit.After;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.Robolectric;
import org.robolectric.RobolectricTestRunner;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertTrue;
import static org.robolectric.Shadows.shadowOf;

@RunWith(RobolectricTestRunner.class)
public class AudioLinkRoutingTest {

    private static Intent nextStarted(Activity activity) {
        return shadowOf(activity).getNextStartedActivity();
    }

    @After
    public void tearDown() {
        AudioQueue.get().clear();
    }

    @Test
    public void audioPageLinksRouteToSingleAudioQueue() {
        for (String link : new String[]{
                "https://bilibili.com/audio/au12023",
                "https://m.bilibili.com/audio/au12023?share_source=copy",
                "//m.bilibili.com/audio/au12023",
                "bilibili.com/audio/au12023",
                "bilibili://music/detail/12023"}) {
            Activity activity = Robolectric.buildActivity(Activity.class).create().get();
            assertTrue(link, LinkUrlUtil.handleAudioLink(activity, link));
            Intent intent = nextStarted(activity);
            assertNotNull(link, intent);
            //与收藏夹「听全部」统一到 AudioPlayerActivity，区别在于队列只有这一首
            assertEquals(AudioPlayerActivity.class.getName(), intent.getComponent().getClassName());
            Intent service = shadowOf(activity).getNextStartedService();
            assertNotNull(link, service);
            assertEquals(AudioPlayerService.ACTION_START, service.getAction());
            assertEquals(1, AudioQueue.get().size());
            assertEquals(-1L, AudioQueue.get().getMediaId());
            VideoCard card = AudioQueue.get().current();
            assertNotNull(link, card);
            assertEquals("audio", card.type);
            assertEquals(12023L, card.aid);
        }
    }

    @Test
    public void playlistLinksAreNotHandledAfterMenuPageRemoved() {
        //歌单页已移除：am 链接不再由音乐页面处理，交回通用链接解析
        for (String link : new String[]{
                "https://bilibili.com/audio/am10624",
                "https://m.bilibili.com/audio/am10624",
                "bilibili://music/menu/detail/10624"}) {
            Activity activity = Robolectric.buildActivity(Activity.class).create().get();
            assertFalse(link, LinkUrlUtil.handleAudioLink(activity, link));
            assertEquals(link, null, nextStarted(activity));
        }
    }

    @Test
    public void unrelatedLinksAreNotHandled() {
        Activity activity = Robolectric.buildActivity(Activity.class).create().get();
        assertFalse(LinkUrlUtil.handleAudioLink(activity, "https://bilibili.com/video/BV1Ps411b7EF"));
        assertFalse(LinkUrlUtil.handleAudioLink(activity, "https://example.com/audio/au12023"));
        assertFalse(LinkUrlUtil.handleAudioLink(activity, "https://m.bilibili.com/audio/au"));
        assertFalse(LinkUrlUtil.handleAudioLink(activity, null));
        assertEquals(null, nextStarted(activity));
    }
}
