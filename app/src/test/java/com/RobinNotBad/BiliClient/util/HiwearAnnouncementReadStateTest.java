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
import org.robolectric.annotation.Config;

/** 公告已读集合、未读统计与连续失败 5 次停止自动检查的口径。 */
@RunWith(RobolectricTestRunner.class)
@Config(sdk = 33)
public class HiwearAnnouncementReadStateTest {

    private SharedPreferences sp;

    @Before
    public void setUp() {
        Context ctx = ApplicationProvider.getApplicationContext();
        sp = ctx.getSharedPreferences("default", Context.MODE_PRIVATE);
        sp.edit().clear().commit();
        SharedPreferencesUtil.sharedPreferences = sp;
    }

    private static HiwearAnnouncement announcement(String number, String body) {
        HiwearAnnouncement a = new HiwearAnnouncement();
        a.topicId = 6055L;
        a.title = "测试公告";
        a.number = number;
        a.body = body;
        return a;
    }

    @Test
    public void readSetTracksUnreadAndMigratesLegacyKey() {
        HiwearAnnouncement first = announcement("20261224-01", "第一条");
        HiwearAnnouncement second = announcement("20261224-02", "第二条");
        assertEquals(2, HiwearAnnouncementManager.unreadCount(java.util.Arrays.asList(first, second)));

        HiwearAnnouncementManager.markRead(first);
        assertTrue(HiwearAnnouncementManager.isRead(first));
        assertFalse(HiwearAnnouncementManager.isRead(second));
        assertEquals(1, HiwearAnnouncementManager.unreadCount(java.util.Arrays.asList(first, second)));
        assertFalse(HiwearAnnouncementManager.shouldPrompt(first, HiwearAnnouncementManager.readKeys()));
        assertTrue(HiwearAnnouncementManager.shouldPrompt(second, HiwearAnnouncementManager.readKeys()));

        // 旧版本只存单个已读键，升级后应继续视为已读
        SharedPreferencesUtil.putString(HiwearAnnouncementManager.KEY_READ_KEY, "n:legacy-01");
        assertTrue(HiwearAnnouncementManager.readKeys().contains("n:legacy-01"));
    }

    @Test
    public void consecutiveFailuresDisableAutoCheckAtFiveAndSuccessResets() {
        assertTrue(HiwearAnnouncementManager.autoCheckEnabled());
        for (int i = 1; i <= 4; i++) {
            HiwearAnnouncementManager.recordFetchFailure();
            assertEquals(i, HiwearAnnouncementManager.consecutiveFailures());
            assertTrue("未到 5 次仍保留自动检查", HiwearAnnouncementManager.autoCheckEnabled());
        }
        HiwearAnnouncementManager.recordFetchFailure();
        assertEquals(5, HiwearAnnouncementManager.consecutiveFailures());
        assertFalse("连续失败 5 次后停止自动请求", HiwearAnnouncementManager.autoCheckEnabled());

        HiwearAnnouncementManager.recordFetchSuccess();
        assertEquals(0, HiwearAnnouncementManager.consecutiveFailures());
    }
}
