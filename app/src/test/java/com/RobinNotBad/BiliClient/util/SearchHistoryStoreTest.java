package com.RobinNotBad.BiliClient.util;

import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.annotation.Config;

import android.app.Application;
import java.util.ArrayList;
import java.util.Arrays;
import static org.junit.Assert.*;

@RunWith(RobolectricTestRunner.class)
@Config(application = Application.class)
public class SearchHistoryStoreTest {
    @Test public void cappedParserKeepsNewestUniqueEntries() {
        StringBuilder source = new StringBuilder("[\"oldest-of-two\",null,\"oldest-of-two\",{},\"second\"");
        for (int i = 0; i < 200; i++) source.append(",\"term").append(i).append("\"");
        source.append(']');
        ArrayList<String> history = SearchHistoryStore.parse(source.toString());
        assertEquals(SearchHistoryStore.LIMIT, history.size());
        assertEquals(Arrays.asList("oldest-of-two", "second", "term0"), history.subList(0, 3));
        assertEquals("term57", history.get(history.size() - 1));
    }

    @Test public void repeatedTermMovesWithoutDuplicateAndNewTermEvictsOnlyTail() {
        ArrayList<String> history = new ArrayList<>();
        for (int i = 0; i < SearchHistoryStore.LIMIT; i++) history.add("term" + i);
        assertEquals(4, SearchHistoryStore.record(history, "term4"));
        assertEquals("term4", history.get(0));
        assertEquals(0, SearchHistoryStore.record(history, "term4"));
        assertEquals(-1, SearchHistoryStore.record(history, "new"));
        assertEquals(SearchHistoryStore.LIMIT, history.size());
        assertFalse(history.contains("term59"));
    }
}
