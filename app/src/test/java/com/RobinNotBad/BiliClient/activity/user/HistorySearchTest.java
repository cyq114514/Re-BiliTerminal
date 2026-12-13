package com.RobinNotBad.BiliClient.activity.user;

import com.RobinNotBad.BiliClient.model.VideoCard;

import org.junit.Test;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.List;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertTrue;

public class HistorySearchTest {
    @Test
    public void matchesTitleOrAuthorInHistoryOrderIgnoringCaseAndOuterWhitespace() {
        VideoCard authorMatch = card("第一条", "AnotherUP");
        VideoCard titleMatch = card("The Other Documentary", null);
        List<VideoCard> rows = Arrays.asList(authorMatch, null, card(null, null), titleMatch);
        List<VideoCard> visible = new ArrayList<>();
        HistorySearch.appendMatches(visible, rows, "  OTHER  ");
        assertEquals(Arrays.asList(authorMatch, titleMatch), visible);
    }

    @Test
    public void noResultsInFirstPageDoesNotPreventMatchesFromLaterPages() {
        List<VideoCard> visible = new ArrayList<>();
        HistorySearch.appendMatches(visible, Collections.singletonList(card("测试", null)), "小猫");
        assertTrue(visible.isEmpty());
        VideoCard laterMatch = card("小猫散步", "旅行");
        HistorySearch.appendMatches(visible, Collections.singletonList(laterMatch), "小猫");
        assertEquals(Collections.singletonList(laterMatch), visible);
    }

    @Test
    public void clearRestoresAllRowsWithoutChangingSourceList() {
        VideoCard first = card("历史", null);
        VideoCard second = card(null, "作者");
        List<VideoCard> rows = Arrays.asList(first, second);
        List<VideoCard> visible = new ArrayList<>();
        HistorySearch.appendMatches(visible, rows, "作者");
        assertEquals(Collections.singletonList(second), visible);
        visible.clear();
        HistorySearch.appendMatches(visible, rows, " ");
        assertEquals(rows, visible);
        assertEquals(Arrays.asList(first, second), rows);
    }

    private static VideoCard card(String title, String author) {
        VideoCard row = new VideoCard();
        row.title = title;
        row.upName = author;
        return row;
    }
}
