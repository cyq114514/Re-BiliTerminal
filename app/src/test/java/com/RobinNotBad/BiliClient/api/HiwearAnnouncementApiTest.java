package com.RobinNotBad.BiliClient.api;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import com.RobinNotBad.BiliClient.model.HiwearAnnouncement;

import org.junit.Test;

import java.util.ArrayList;
import java.util.List;

/** 公告作者白名单与公告列表排序口径。 */
public class HiwearAnnouncementApiTest {

    @Test
    public void whitelistAcceptsTheFiveAnnouncementAuthors() {
        assertTrue(HiwearAnnouncementApi.isAllowedAuthor("Qcumber100"));
        assertTrue(HiwearAnnouncementApi.isAllowedAuthor("qcumber100"));
        assertTrue(HiwearAnnouncementApi.isAllowedAuthor("  QCUMBER100  "));
        assertTrue(HiwearAnnouncementApi.isAllowedAuthor("你滴勋宗"));
        assertTrue(HiwearAnnouncementApi.isAllowedAuthor("紫色空灵_伊莲"));
        assertTrue(HiwearAnnouncementApi.isAllowedAuthor("一只毛子球"));
        assertTrue(HiwearAnnouncementApi.isAllowedAuthor("跃迁信绪"));
    }

    @Test
    public void whitelistRejectsOtherReplies() {
        assertFalse(HiwearAnnouncementApi.isAllowedAuthor("ssansb"));
        assertFalse(HiwearAnnouncementApi.isAllowedAuthor("你滴勋宗小号"));
        assertFalse(HiwearAnnouncementApi.isAllowedAuthor(""));
        assertFalse(HiwearAnnouncementApi.isAllowedAuthor("   "));
        assertFalse(HiwearAnnouncementApi.isAllowedAuthor(null));
    }

    @Test
    public void sortsNewestFirstWithFloorTieBreak() {
        List<HiwearAnnouncement> list = new ArrayList<>();
        HiwearAnnouncement older = announcement(1L, 100L, 1);
        HiwearAnnouncement newer = announcement(2L, 300L, 5);
        HiwearAnnouncement newerLowerFloor = announcement(3L, 300L, 2);
        list.add(older);
        list.add(newerLowerFloor);
        list.add(newer);

        HiwearAnnouncementApi.sortNewestFirst(list);

        assertEquals(2L, list.get(0).postId);
        assertEquals(3L, list.get(1).postId);
        assertEquals(1L, list.get(2).postId);
    }

    private static HiwearAnnouncement announcement(long postId, long timestamp, int floor) {
        HiwearAnnouncement a = new HiwearAnnouncement();
        a.postId = postId;
        a.timestamp = timestamp;
        a.floor = floor;
        return a;
    }
}
