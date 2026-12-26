package com.RobinNotBad.BiliClient.activity.announcement;

import com.RobinNotBad.BiliClient.model.HiwearAnnouncement;
import org.junit.Test;
import static org.junit.Assert.*;

public class NoticePolicyTest {
    @Test public void disabledBusyCooldownAndClockRollback() {
        long now = 100_000_000L;
        assertFalse(NoticePolicy.due(false,false,now,0,0));
        assertFalse(NoticePolicy.due(true,true,now,0,0));
        assertFalse(NoticePolicy.due(true,false,now,now-21_599_999,0));
        assertFalse(NoticePolicy.due(true,false,now,0,now-1_799_999));
        assertTrue(NoticePolicy.due(true,false,now,now-21_600_000,now-1_800_000));
        assertTrue(NoticePolicy.due(true,false,now,now+1,now+1));
        assertFalse(NoticePolicy.due(true,false,now,now+1,now-100));
    }

    @Test public void oldSingleKeyAndSetCoexistAndEndedNoticesStayManual() {
        HiwearAnnouncement a = new HiwearAnnouncement();
        a.number="1";
        assertEquals("n:1", NoticePolicy.key(a));
        assertTrue(NoticePolicy.keys("n:3\nn:2\nn:3", "n:1").contains(NoticePolicy.key(a)));
        assertEquals(3, NoticePolicy.keys("n:3\nn:2\nn:3", "n:1").size());
        assertFalse(NoticePolicy.prompt(a));
        a.formatValid=true;
        for (String status : new String[]{"已 过 期","已失效","作废","结束"}) {
            a.status=status;
            assertFalse(NoticePolicy.prompt(a));
        }
        a.status="尚未失效";
        assertTrue(NoticePolicy.prompt(a));
    }
}
