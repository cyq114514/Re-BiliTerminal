package com.RobinNotBad.BiliClient.activity.reply;

import static org.junit.Assert.*;
import android.app.Application;
import com.RobinNotBad.BiliClient.model.Reply;
import com.RobinNotBad.BiliClient.api.ReplyApi;
import org.json.JSONArray;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.annotation.Config;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.HashSet;
import java.util.List;

/** Execute production parsing/tally on returned objects, not source strings or rcount estimates. */
@RunWith(RobolectricTestRunner.class)
@Config(sdk = 33, application = Application.class)
public class FoldedReplyHintTest {
    private static Reply row(long id, long... previewIds) {
        Reply r = new Reply(); r.rpid = id; r.childCount = 99;
        for (long childId : previewIds) { Reply c = new Reply(); c.rpid = childId; r.childMsgList.add(c); }
        return r;
    }

    @Test public void countsOnlyReturnedPreviewsEvenWhenPlatformDeclaresNinetyNine() throws Exception {
        JSONArray source = new JSONArray("[{\"rpid\":11,\"rcount\":99,\"content\":{\"message\":\"first\"},"
                + "\"replies\":[{\"rpid\":12,\"content\":{\"message\":\"one\"}},"
                + "{\"rpid\":13,\"content\":{\"message\":\"two\"}}]}]");
        List<Reply> parsed = new ArrayList<>(); ReplyApi.analyzeReplyArray(true, source, parsed);
        assertEquals(99, parsed.get(0).childCount);
        ReplyPageCounts c = new ReplyPageCounts(); c.record(104, parsed);
        assertEquals(104,c.reportedTotal()); assertEquals(1,c.rootCount()); assertEquals(2,c.previewCount());
    }

    @Test public void pinnedDuplicateAcrossPagesCanContributeNewPreviewButNotAnotherRoot() {
        ReplyPageCounts c = new ReplyPageCounts();
        c.record(104, Arrays.asList(row(11,12,13),row(11,12)));
        List<Reply> second = new ArrayList<>(Arrays.asList(row(11,13,14),row(21,22)));
        c.record(-1, second);
        ReplyApi.filterDuplicateReplies(second, new HashSet<>(Collections.singletonList(11L)));
        assertEquals(1,second.size()); assertEquals(21,second.get(0).rpid);
        assertEquals(104,c.reportedTotal()); assertEquals(2,c.rootCount()); assertEquals(4,c.previewCount());
    }

    @Test public void invalidIdsAndEmptyPagesDoNotInventComments() {
        ReplyPageCounts c = new ReplyPageCounts(); c.record(-1, Arrays.asList(null,row(0,1),row(9,0,-1,9,2,2)));
        c.record(0, Collections.emptyList());
        assertEquals(0,c.reportedTotal()); assertEquals(1,c.rootCount()); assertEquals(1,c.previewCount());
    }

    @Test public void aLateOldGenerationAndLocalOnlyInsertCannotChangeNewServerSnapshot() {
        ReplyPageCounts old = new ReplyPageCounts(), current = new ReplyPageCounts();
        List<Reply> display = new ArrayList<>(Collections.singletonList(row(11,22)));
        current.record(-1, display);
        display.add(row(31)); // optimistic UI only, not returned by a server page
        display.get(0).childMsgList.add(row(23)); // optimistic nested reply, no retroactive mutation
        old.record(500,Arrays.asList(row(1),row(2),row(3)));
        assertEquals(-1,current.reportedTotal()); assertEquals(1,current.rootCount()); assertEquals(1,current.previewCount());
    }
}
