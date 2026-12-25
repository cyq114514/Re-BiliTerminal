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
        a.formatValid = true;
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
    public void promptsOnlyLatestAnnouncementAndNeverOlderOnes() {
        HiwearAnnouncement latest = announcement("20261224-02", "有效", "新公告");
        HiwearAnnouncement older = announcement("20261224-01", "有效", "旧公告");
        java.util.Set<String> none = java.util.Collections.emptySet();
        java.util.Set<String> latestRead = java.util.Collections.singleton("n:20261224-02");

        // 最新未读：只弹最新这一条
        assertTrue(HiwearAnnouncementManager.pickLatestForPrompt(
                java.util.Arrays.asList(latest, older), none) == latest);
        // 最新已读：不再回头弹更早的未读公告
        assertTrue(HiwearAnnouncementManager.pickLatestForPrompt(
                java.util.Arrays.asList(latest, older), latestRead) == null);
        // 最新已结束：不回退到旧的
        HiwearAnnouncement endedLatest = announcement("20261224-03", "已结束", "已结束");
        assertTrue(HiwearAnnouncementManager.pickLatestForPrompt(
                java.util.Arrays.asList(endedLatest, older), none) == null);
        // 非公告格式 / 空列表：不弹
        HiwearAnnouncement invalid = announcement("20261224-04", "有效", "正文");
        invalid.formatValid = false;
        assertTrue(HiwearAnnouncementManager.pickLatestForPrompt(
                java.util.Arrays.asList(invalid, older), none) == null);
        assertTrue(HiwearAnnouncementManager.pickLatestForPrompt(null, none) == null);
    }

    @Test
    public void throttlesAutoCheckAndCooldownAfterFailure() {
        long sixHours = 6 * 60 * 60 * 1000L;
        long thirtyMin = 30 * 60 * 1000L;
        // 首次运行：从未成功/尝试，允许检查
        assertTrue(HiwearAnnouncementManager.shouldCheck(true, false, NOW, 0L, 0L));
        // 成功检查后 6 小时内不重复
        assertFalse(HiwearAnnouncementManager.shouldCheck(true, false, NOW + sixHours - 1, NOW, NOW));
        assertTrue(HiwearAnnouncementManager.shouldCheck(true, false, NOW + sixHours, NOW, NOW));
        // 失败后（无成功记录）30 分钟冷却内不重试，冷却结束再试
        assertFalse(HiwearAnnouncementManager.shouldCheck(true, false, NOW + thirtyMin - 1, 0L, NOW));
        assertTrue(HiwearAnnouncementManager.shouldCheck(true, false, NOW + thirtyMin, 0L, NOW));
        // 已有检查在途 / 开关关闭：直接跳过
        assertFalse(HiwearAnnouncementManager.shouldCheck(true, true, NOW + sixHours + 1, NOW, NOW));
        assertFalse(HiwearAnnouncementManager.shouldCheck(false, false, NOW + sixHours + 1, NOW, NOW));
    }
}
