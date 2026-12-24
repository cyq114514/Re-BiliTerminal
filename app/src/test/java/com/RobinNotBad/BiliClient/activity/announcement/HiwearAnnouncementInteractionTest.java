package com.RobinNotBad.BiliClient.activity.announcement;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

import com.RobinNotBad.BiliClient.model.HiwearAnnouncement;
import com.RobinNotBad.BiliClient.util.HiwearLikeStore;

import org.junit.After;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.RobolectricTestRunner;

/** 公告交互口径：原文地址、点赞按钮文案与点赞状态覆盖、正文缩放范围。 */
@RunWith(RobolectricTestRunner.class)
public class HiwearAnnouncementInteractionTest {

    @After
    public void tearDown() {
        HiwearLikeStore.clear();
    }

    @Test
    public void originalUrlPointsToFloorOrFallsBackToTopic() {
        HiwearAnnouncement a = new HiwearAnnouncement();
        a.topicId = 6055L;
        a.postId = 34807L;
        assertEquals("https://bbs.hiwear.net/posts/34807/", a.originalUrl());

        a.postId = 0L;
        assertEquals("https://bbs.hiwear.net/threads/6055/", a.originalUrl());

        a.topicId = 0L;
        assertEquals("", a.originalUrl());
    }

    @Test
    public void likeLabelReflectsCountAndLikedState() {
        HiwearAnnouncement a = new HiwearAnnouncement();
        a.postId = 34807L;
        a.likeCount = 0;
        a.isLiked = false;
        assertEquals("点赞", HiwearAnnouncementViews.likeLabel(a));

        a.likeCount = 3;
        assertEquals("点赞（3）", HiwearAnnouncementViews.likeLabel(a));

        a.isLiked = true;
        assertEquals("已赞（3）", HiwearAnnouncementViews.likeLabel(a));
    }

    @Test
    public void likeStoreOverridesStaleAnnouncementValues() {
        HiwearAnnouncement a = new HiwearAnnouncement();
        a.postId = 34807L;
        a.likeCount = 1;
        a.isLiked = false;

        HiwearLikeStore.record(34807L, true, 2);
        assertEquals("已赞（2）", HiwearAnnouncementViews.likeLabel(a));
        assertTrue(HiwearLikeStore.isLiked(34807L, false));
        assertEquals(2, HiwearLikeStore.likeCount(34807L, 1));
        // 公告对象本身不被覆盖，列表显示以 store 为准
        assertFalse(a.isLiked);

        HiwearLikeStore.clear();
        assertNull(HiwearLikeStore.get(34807L));
        assertEquals("点赞（1）", HiwearAnnouncementViews.likeLabel(a));
    }

    @Test
    public void zoomScaleIsClampedToAllowedRange() {
        assertEquals(AnnouncementTextZoom.MIN_SCALE, AnnouncementTextZoom.clamp(0.1f), 0f);
        assertEquals(AnnouncementTextZoom.MAX_SCALE, AnnouncementTextZoom.clamp(10f), 0f);
        assertEquals(1.5f, AnnouncementTextZoom.clamp(1.5f), 0f);
        assertEquals(1f, AnnouncementTextZoom.clamp(Float.NaN), 0f);
    }
}
