package com.RobinNotBad.BiliClient.util;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import android.content.Context;
import android.content.SharedPreferences;

import androidx.test.core.app.ApplicationProvider;

import com.RobinNotBad.BiliClient.model.HiwearAnnouncement;

import org.junit.Before;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.RobolectricTestRunner;

import java.util.Arrays;
import java.util.Collections;
import java.util.Set;

/** 公告分级提醒、自动检查节流、已读去重与次要公告红点口径。 */
@RunWith(RobolectricTestRunner.class)
public class HiwearAnnouncementManagerTest {

    private static final long NOW = 1_800_000_000_000L;
    private SharedPreferences prefs;

    @Before
    public void setUp() {
        Context context = ApplicationProvider.getApplicationContext();
        prefs = context.getSharedPreferences("hiwear_manager_test", Context.MODE_PRIVATE);
        prefs.edit().clear().commit();
        SharedPreferencesUtil.sharedPreferences = prefs;
    }

    private static HiwearAnnouncement announcement(String number, String status, String body) {
        return announcement(number, status, body, HiwearAnnouncement.TYPE_IMPORTANT);
    }

    private static HiwearAnnouncement announcement(String number, String status, String body, String type) {
        HiwearAnnouncement a = new HiwearAnnouncement();
        a.topicId = 6087L;
        a.title = "测试公告";
        a.number = number;
        a.status = status;
        a.body = body;
        a.type = type;
        a.formatValid = true;
        return a;
    }

    @Test
    public void classifiesTypesAndTreatsUnknownAsRoll() {
        assertEquals(HiwearAnnouncement.Level.IMPORTANT,
                announcement("1", "有效", "正文", "重要公告").level());
        assertEquals(HiwearAnnouncement.Level.MINOR,
                announcement("2", "有效", "正文", " 次要公告 ").level());
        assertEquals(HiwearAnnouncement.Level.ROLL,
                announcement("3", "有效", "正文", "滚木公告").level());
        // 旧公告的版本更新/维护通知等其它类型全部按滚木公告处理
        for (String other : new String[]{"版本更新", "维护通知", "", null}) {
            assertEquals(HiwearAnnouncement.Level.ROLL,
                    announcement("4", "有效", "正文", other).level());
        }
    }

    @Test
    public void promptsOnlyForUnreadActiveImportantAnnouncement() {
        HiwearAnnouncement a = announcement("20261224-01", "有效", "正文");
        assertTrue(HiwearAnnouncementManager.shouldPrompt(a, ""));
        assertFalse(HiwearAnnouncementManager.shouldPrompt(a, "n:20261224-01"));
        // 换了公告编号（发了新公告）就再次提示
        HiwearAnnouncement next = announcement("20261224-02", "有效", "新正文");
        assertTrue(HiwearAnnouncementManager.shouldPrompt(next, "n:20261224-01"));

        // 次要公告只留红点不弹窗；滚木公告（含其它类型）什么都不提醒
        assertFalse(HiwearAnnouncementManager.shouldPrompt(
                announcement("20261224-03", "有效", "次要", "次要公告"), ""));
        assertFalse(HiwearAnnouncementManager.shouldPrompt(
                announcement("20261224-04", "有效", "滚木", "滚木公告"), ""));
        assertFalse(HiwearAnnouncementManager.shouldPrompt(
                announcement("20261224-05", "有效", "旧类型", "版本更新"), ""));
    }

    @Test
    public void skipsEndedAndEmptyAnnouncements() {
        assertFalse(HiwearAnnouncementManager.shouldPrompt(announcement("1", "已结束", "正文"), ""));
        assertFalse(HiwearAnnouncementManager.shouldPrompt(new HiwearAnnouncement(), ""));
        assertFalse(HiwearAnnouncementManager.shouldPrompt(null, ""));
        // 次要公告已结束也不会产生红点
        HiwearAnnouncement endedMinor = announcement("2", "已过期", "正文", "次要公告");
        HiwearAnnouncementManager.syncMinorNotices(Collections.singletonList(endedMinor));
        assertFalse(HiwearAnnouncementManager.hasUnreadMinorNotice());
    }

    @Test
    public void promptsNewestUnreadImportantEvenWhenNewerMinorOrRollExist() {
        HiwearAnnouncement rollLatest = announcement("20261224-04", "有效", "滚木", "滚木公告");
        HiwearAnnouncement minorLatest = announcement("20261224-03", "有效", "次要", "次要公告");
        HiwearAnnouncement important = announcement("20261224-02", "有效", "重要");
        HiwearAnnouncement olderImportant = announcement("20261224-01", "有效", "旧重要");
        Set<String> none = Collections.emptySet();
        Set<String> importantRead = Collections.singleton("n:20261224-02");

        // 最新的次要/滚木不弹，但不会挡住更早的未读重要公告
        assertTrue(HiwearAnnouncementManager.pickLatestForPrompt(
                Arrays.asList(rollLatest, minorLatest, important, olderImportant), none) == important);
        // 重要公告已读后，继续找下一条未读重要公告
        assertTrue(HiwearAnnouncementManager.pickLatestForPrompt(
                Arrays.asList(rollLatest, minorLatest, important, olderImportant), importantRead) == olderImportant);
        // 没有未读重要公告就完全不弹
        Set<String> allRead = new java.util.HashSet<>(Arrays.asList("n:20261224-02", "n:20261224-01"));
        assertTrue(HiwearAnnouncementManager.pickLatestForPrompt(
                Arrays.asList(rollLatest, minorLatest, olderImportant), allRead) == null);
        // 非公告格式 / 空列表：不弹
        HiwearAnnouncement invalid = announcement("20261224-05", "有效", "正文");
        invalid.formatValid = false;
        assertTrue(HiwearAnnouncementManager.pickLatestForPrompt(
                Arrays.asList(invalid, olderImportant), allRead) == null);
        assertTrue(HiwearAnnouncementManager.pickLatestForPrompt(null, none) == null);
    }

    @Test
    public void minorUnreadControlsAnswerDotUntilEveryMinorIsRead() {
        HiwearAnnouncement minorA = announcement("20261224-11", "有效", "次要1", "次要公告");
        HiwearAnnouncement minorB = announcement("20261224-10", "有效", "次要2", "次要公告");
        HiwearAnnouncement important = announcement("20261224-12", "有效", "重要");
        HiwearAnnouncement roll = announcement("20261224-13", "有效", "滚木", "滚木公告");
        HiwearAnnouncementManager.syncMinorNotices(Arrays.asList(important, minorA, minorB, roll));

        // 只有次要公告未读才亮红点；重要和滚木不计入
        assertTrue(HiwearAnnouncementManager.hasUnreadMinorNotice());
        HiwearAnnouncementManager.markRead(minorA);
        assertTrue(HiwearAnnouncementManager.hasUnreadMinorNotice());
        HiwearAnnouncementManager.markRead(minorB);
        assertFalse(HiwearAnnouncementManager.hasUnreadMinorNotice());

        // 只滚木/重要公告的列表永远不亮红点
        HiwearAnnouncementManager.syncMinorNotices(Arrays.asList(important, roll));
        assertFalse(HiwearAnnouncementManager.hasUnreadMinorNotice());
        // 已读集合变化与次要集合变化都要刷新菜单角标
        assertTrue(HiwearAnnouncementManager.affectsBadge(HiwearAnnouncementManager.KEY_MINOR_KEYS));
        assertTrue(HiwearAnnouncementManager.affectsBadge(HiwearAnnouncementManager.KEY_READ_KEYS));
    }

    @Test
    public void popupReminderDefaultsOn() {
        assertFalse("测试前应清空偏好", prefs.contains(SharedPreferencesUtil.HIWEAR_ANNOUNCEMENT_AUTO_CHECK));
        assertTrue("公告弹窗提醒默认打开", HiwearAnnouncementManager.autoCheckEnabled());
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
