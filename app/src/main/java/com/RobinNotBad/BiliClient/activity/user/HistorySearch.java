package com.RobinNotBad.BiliClient.activity.user;

import com.RobinNotBad.BiliClient.model.VideoCard;

import java.util.List;
import java.util.Locale;

final class HistorySearch {
    private HistorySearch() {}

    static void appendMatches(List<VideoCard> output, List<VideoCard> rows, String query) {
        String keyword = query == null ? "" : query.trim().toLowerCase(Locale.ROOT);
        for (VideoCard card : rows) {
            if (card != null && (keyword.isEmpty() || contains(card.title, keyword)
                    || contains(card.upName, keyword))) {
                output.add(card);
            }
        }
    }

    private static boolean contains(String text, String keyword) {
        return text != null && text.toLowerCase(Locale.ROOT).contains(keyword);
    }
}
