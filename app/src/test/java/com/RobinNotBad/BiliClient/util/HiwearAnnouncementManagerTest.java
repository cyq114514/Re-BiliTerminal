package com.RobinNotBad.BiliClient.util;

import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import com.RobinNotBad.BiliClient.model.HiwearAnnouncement;

import org.junit.Test;

/** 公告自动检查的节流与去重口径。 */
public class HiwearAnnouncementManagerTest {

    private static final long NOW = 1_800_000_000_000L;

    private static HiwearAnnouncement announcement(String number, String status, String body) {
        HiwearAnnouncement a = new HiwearAnnouncement();
        a.topicId = 6055L;
        a.title = "测试公告";
        a.number = number;
        a.status = status;
        a.body = body;
        return a;
    }

    @Test
    public void promptsOnlyForUnreadActiveAnnouncement() {
        HiwearAnnouncement a = announcement("20261224-01", "有效", "正文");
        assertTrue(HiwearAnnouncementManager.shouldPrompt(a, ""));
        assertFalse(HiwearAnnouncementManager.shouldPrompt(a, "n:20261224-01"));
        // 换了公告编号（发了新公告）就再次提示
        HiwearAnnouncement next = announcement("20261224-02", "有效", "新正文");
        assertTrue(HiwearAnnouncementManager.shouldPrompt(next, "n:20261224-01"));
    }

    @Test
    public void skipsEndedAndEmptyAnnouncements() {
        assertFalse(HiwearAnnouncementManager.shouldPrompt(announcement("1", "已结束", "正文"), ""));
        assertFalse(HiwearAnnouncementManager.shouldPrompt(new HiwearAnnouncement(), ""));
        assertFalse(HiwearAnnouncementManager.shouldPrompt(null, ""));
    }

    @Test
    public void throttlesByCheckIntervalAndRetryCooldown() {
        long hour = 60 * 60 * 1000L;
        // 从没查过：该查
        assertTrue(HiwearAnnouncementManager.shouldCheck(NOW, 0L, 0L, false));
        // 刚成功过：不查
        assertFalse(HiwearAnnouncementManager.shouldCheck(NOW, NOW - hour, 0L, false));
        // 距上次成功已过 6 小时：该查
        assertTrue(HiwearAnnouncementManager.shouldCheck(NOW, NOW - 7 * hour, 0L, false));
        // 上次失败还在 30 分钟冷却内：不查
        assertFalse(HiwearAnnouncementManager.shouldCheck(NOW, 0L, NOW - 10 * 60 * 1000L, false));
        // 冷却结束：重试
        assertTrue(HiwearAnnouncementManager.shouldCheck(NOW, 0L, NOW - 31 * 60 * 1000L, false));
        // 有请求在飞：不查
        assertFalse(HiwearAnnouncementManager.shouldCheck(NOW, 0L, 0L, true));
    }
}
