package com.RobinNotBad.BiliClient.activity.user;

import com.RobinNotBad.BiliClient.model.VideoCard;

import java.util.List;
import java.util.Locale;
import java.util.Map;

final class HistorySearch {
    private HistorySearch() {}

    static void appendMatches(List<VideoCard> output, List<VideoCard> rows, String query) {
        appendMatches(output, rows, query, java.util.Collections.emptyMap(), 0);
    }

    static void appendMatches(List<VideoCard> output, List<VideoCard> rows, String query,
                              Map<VideoCard, Integer> years, int selectedYear) {
        String keyword = query == null ? "" : query.trim().toLowerCase(Locale.ROOT);
        for (VideoCard card : rows) {
            if (card != null && HistoryYearFilter.matches(years.get(card), selectedYear)
                    && (keyword.isEmpty() || contains(card.title, keyword)
                    || contains(card.upName, keyword))) {
                output.add(card);
            }
        }
    }

    private static boolean contains(String text, String keyword) {
        return text != null && text.toLowerCase(Locale.ROOT).contains(keyword);
    }
}
