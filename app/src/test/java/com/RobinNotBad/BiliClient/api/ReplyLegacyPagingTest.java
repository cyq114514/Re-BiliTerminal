package com.RobinNotBad.BiliClient.api;

import static org.junit.Assert.*;

import android.app.Application;

import com.RobinNotBad.BiliClient.model.Reply;

import org.json.JSONObject;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.annotation.Config;

import java.util.ArrayList;
import java.util.List;

/**
 * 主评论区改走旧版分页接口（/x/v2/reply?pn=）的契约测试：
 * 旧接口完整下发被折叠评论、page.count 与总数一致；路由规则保证 seek 与新版游标仍走新接口。
 */
@RunWith(RobolectricTestRunner.class)
@Config(sdk = 33, application = Application.class)
public class ReplyLegacyPagingTest {

    @Test public void ordinaryPagingRoutesToLegacyWhileSeekAndNewCursorStayOnCursorApi() {
        assertTrue(ReplyApi.usesLegacyPaging(0, ""));
        assertTrue(ReplyApi.usesLegacyPaging(0, "p:2"));
        assertTrue(ReplyApi.usesLegacyPaging(0, null));
        assertFalse("seek 定位必须走支持 seek_rpid 的新接口", ReplyApi.usesLegacyPaging(12345, ""));
        assertFalse("新版游标继续走新接口", ReplyApi.usesLegacyPaging(0, "CAEaCAoG4P2ImcUJKgA="));
    }

    @Test public void legacyPageCursorRoundTrip() {
        assertEquals(1, ReplyApi.legacyPageFromCursor(""));
        assertEquals(1, ReplyApi.legacyPageFromCursor(null));
        assertEquals(3, ReplyApi.legacyPageFromCursor("p:3"));
        assertEquals(1, ReplyApi.legacyPageFromCursor("p:0"));
        assertEquals(1, ReplyApi.legacyPageFromCursor("garbage"));
    }

    @Test public void legacySortMapsToOldTimeAndHotValues() {
        assertEquals(0, ReplyApi.legacySortFor(2)); // 新 mode=2 时间 → 旧 sort=0
        assertEquals(1, ReplyApi.legacySortFor(3)); // 新 mode=3 热度 → 旧 sort=1
    }

    @Test public void firstPageParsesTopRepliesAndKeepsTotalWithNextPageCursor() throws Exception {
        // 形态取自抓包：开发者动态 oid=419790071 type=11，旧接口把被折叠的 327812267744 一并下发
        JSONObject root = new JSONObject("{\"code\":0,\"data\":{\"page\":{\"num\":1,\"size\":20,\"count\":45},"
                + "\"top_replies\":[{\"rpid\":1,\"content\":{\"message\":\"pinned\"}}],"
                + "\"replies\":[{\"rpid\":2,\"content\":{\"message\":\"visible\"}},"
                + "{\"rpid\":327812267744,\"content\":{\"message\":\"folded\"}}]}}");
        List<Reply> out = new ArrayList<>();
        ReplyApi.ReplyResult r = ReplyApi.parseLegacyReplyPage(root, 1, out);
        assertTrue(r.isSuccess());
        assertFalse(r.isEnd());
        assertEquals("p:2", r.nextOffset);
        assertEquals(45, r.allCount);
        assertEquals(3, out.size()); // 置顶 1 + 普通 1 + 被折叠 1（宁多勿漏）
        assertEquals(327812267744L, out.get(2).rpid);
    }

    @Test public void lastPageEndsWhenPageNumbersCoverTotal() throws Exception {
        JSONObject root = new JSONObject("{\"code\":0,\"data\":{\"page\":{\"num\":3,\"size\":20,\"count\":45},"
                + "\"replies\":[{\"rpid\":9,\"content\":{\"message\":\"tail\"}}]}}");
        List<Reply> out = new ArrayList<>();
        ReplyApi.ReplyResult r = ReplyApi.parseLegacyReplyPage(root, 3, out);
        assertTrue(r.isSuccess());
        assertTrue(r.isEnd());
        assertEquals("", r.nextOffset);
        assertEquals(45, r.allCount);
        assertEquals(1, out.size());
    }

    @Test public void emptyPageEndsAndMissingCountIsReportedAsUnknown() throws Exception {
        JSONObject empty = new JSONObject("{\"code\":0,\"data\":{\"page\":{\"num\":2,\"size\":20,\"count\":45},\"replies\":[]}}");
        List<Reply> out = new ArrayList<>();
        ReplyApi.ReplyResult r = ReplyApi.parseLegacyReplyPage(empty, 2, out);
        assertTrue(r.isEnd());
        assertTrue(out.isEmpty());

        JSONObject noCount = new JSONObject("{\"code\":0,\"data\":{\"page\":{\"num\":1,\"size\":20},"
                + "\"replies\":[{\"rpid\":5,\"content\":{\"message\":\"x\"}}]}}");
        List<Reply> out2 = new ArrayList<>();
        ReplyApi.ReplyResult r2 = ReplyApi.parseLegacyReplyPage(noCount, 1, out2);
        assertEquals(-1, r2.allCount);
        assertEquals("p:2", r2.nextOffset);
    }

    @Test public void missingDataIsNetworkErrorNotCrash() throws Exception {
        ReplyApi.ReplyResult r = ReplyApi.parseLegacyReplyPage(new JSONObject("{\"code\":0}"), 1, new ArrayList<>());
        assertEquals(ReplyApi.ReplyResult.STATUS_NET_ERROR, r.status);
    }
}
