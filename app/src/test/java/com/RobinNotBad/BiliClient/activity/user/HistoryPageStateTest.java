package com.RobinNotBad.BiliClient.activity.user;

import com.RobinNotBad.BiliClient.model.ApiResult;
import org.junit.Test;
import static org.junit.Assert.*;

public class HistoryPageStateTest {
    @Test public void refreshStartsFromBeginningAndDiscardsDelayedPagination() {
        HistoryPageState pages = new HistoryPageState();
        ApiResult page1 = new ApiResult().setOffset(100, 5, "archive");
        assertTrue(pages.finish(pages.begin(true), page1));
        HistoryPageState.Request stale = pages.begin(false);
        assertSame(page1, stale.cursor);
        HistoryPageState.Request refresh = pages.begin(true);
        assertEquals(0, refresh.cursor.offset);
        assertNull(pages.begin(true));
        assertFalse(pages.finish(stale, new ApiResult().setOffset(50, 10, "archive")));
        ApiResult replacement = new ApiResult().setOffset(200, 2, "pgc");
        assertTrue(pages.finish(refresh, replacement));
        assertSame(replacement, pages.begin(false).cursor);
    }

    @Test public void failedRefreshKeepsPreviouslyDisplayedPaginationCursor() {
        HistoryPageState pages = new HistoryPageState();
        ApiResult previous = new ApiResult().setOffset(100, 5, "archive");
        assertTrue(pages.finish(pages.begin(true), previous));
        assertTrue(pages.finish(pages.begin(true), new ApiResult(-1, "offline")));
        assertSame(previous, pages.begin(false).cursor);
    }
}
