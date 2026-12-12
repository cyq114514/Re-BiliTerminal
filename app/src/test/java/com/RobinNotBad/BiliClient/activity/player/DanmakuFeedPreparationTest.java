package com.RobinNotBad.BiliClient.activity.player;

import com.RobinNotBad.BiliClient.model.DanmakuElem;
import com.RobinNotBad.BiliClient.model.DmSegMobileReply;
import org.junit.Test;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.List;
import static org.junit.Assert.*;

public class DanmakuFeedPreparationTest {
    @Test public void sortedPreparationIsStableAndDetachedFromSegments() {
        DanmakuElem first = elem(7, 50);
        DanmakuElem second = elem(8, 50);
        DanmakuElem early = elem(9, 10);
        List<DanmakuElem> original = new ArrayList<>(Arrays.asList(first, null));
        DanmakuFeedController feed = DanmakuFeedController.fromSegments(Arrays.asList(
                null, new DmSegMobileReply(original),
                new DmSegMobileReply(Arrays.asList(second, early))));
        original.clear();
        assertEquals(Arrays.asList(early, first, second), feed.ledger());
        assertEquals(Arrays.asList(early, first, second), feed.take(50, true));
    }

    @Test(expected = UnsupportedOperationException.class)
    public void preparedLedgerCannotBeChangedByRenderer() {
        DanmakuFeedController.fromSegments(Collections.emptyList()).ledger().add(elem(1, 0));
    }

    private DanmakuElem elem(long id, int time) {
        DanmakuElem e = new DanmakuElem();
        e.id = id;
        e.progress = time;
        return e;
    }
}
