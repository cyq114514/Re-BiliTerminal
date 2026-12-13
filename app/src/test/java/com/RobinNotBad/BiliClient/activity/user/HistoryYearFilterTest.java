package com.RobinNotBad.BiliClient.activity.user;

import com.RobinNotBad.BiliClient.model.VideoCard;

import org.junit.Test;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.HashMap;
import java.util.Map;
import java.util.TimeZone;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

public class HistoryYearFilterTest {
    private static final TimeZone UTC = TimeZone.getTimeZone("UTC");
    private static final TimeZone CHINA = TimeZone.getTimeZone("Asia/Shanghai");
    private static final long DEC_31_2025_16_UTC = 1767196800L;

    @Test
    public void followsTheLocalNewYearBoundaryAndIgnoresMissingOrOverflowValues() {
        Map<String, Long> timestamps = new HashMap<>();
        timestamps.put("boundary", DEC_31_2025_16_UTC);
        timestamps.put("oneSecondEarlier", DEC_31_2025_16_UTC - 1);
        timestamps.put("missing", 0L);
        timestamps.put("bad", Long.MAX_VALUE);
        Map<String, Integer> years = HistoryYearFilter.resolveYears(timestamps, CHINA);
        assertEquals(Integer.valueOf(2026), years.get("boundary"));
        assertEquals(Integer.valueOf(2025), years.get("oneSecondEarlier"));
        assertEquals(2, years.size());
        assertEquals(Integer.valueOf(2025), HistoryYearFilter.resolveYears(timestamps, UTC).get("boundary"));
    }

    @Test
    public void automaticPagingStopsOnlyAfterCrossingToStrictlyOlderYear() {
        assertFalse(HistoryYearFilter.isBeforeYear(DEC_31_2025_16_UTC, 2026, CHINA));
        assertTrue(HistoryYearFilter.isBeforeYear(DEC_31_2025_16_UTC - 1, 2026, CHINA));
        assertFalse(HistoryYearFilter.isBeforeYear(0, 2026, CHINA));
    }

    @Test
    public void combinesKeywordAndYearAndLetsAllYearsShowUnknownDates() {
        VideoCard current = card("纪录片：雪");
        VideoCard old = card("纪录片：猫");
        VideoCard different = card("旅行");
        VideoCard unknown = card("纪录片：海");
        Map<VideoCard, Integer> years = new HashMap<>();
        years.put(current, 2026);
        years.put(old, 2025);
        years.put(different, 2026);
        ArrayList<VideoCard> results = new ArrayList<>();
        java.util.List<VideoCard> rows = Arrays.asList(current, old, different, unknown);
        HistorySearch.appendMatches(results, rows, "纪录片", years, 2026);
        assertEquals(Collections.singletonList(current), results);
        results.clear();
        HistorySearch.appendMatches(results, rows, "纪录片", years, 0);
        assertEquals(Arrays.asList(current, old, unknown), results);
        assertEquals(Arrays.asList(2026, 2025), HistoryYearFilter.availableYears(years.values()));
    }

    private static VideoCard card(String title) {
        VideoCard card = new VideoCard();
        card.title = title;
        return card;
    }
}
