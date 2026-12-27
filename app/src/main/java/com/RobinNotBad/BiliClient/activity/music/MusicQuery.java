package com.RobinNotBad.BiliClient.activity.music;

import java.util.Locale;

final class MusicQuery {
    private final String term;
    final long sid;

    MusicQuery(String text) {
        term = text.trim().toLowerCase(Locale.ROOT);
        sid = parseId(term.startsWith("au") ? term.substring(2) : term);
    }

    static long parseId(String digits) {
        if (!digits.matches("[0-9]{1,19}")) return 0;
        try {
            return Long.parseLong(digits);
        } catch (NumberFormatException overflow) {
            return 0;
        }
    }

    boolean matches(long id, String title, String artist) {
        return term.isEmpty() || (id > 0 && sid == id)
                || (title != null && title.toLowerCase(Locale.ROOT).contains(term))
                || (artist != null && artist.toLowerCase(Locale.ROOT).contains(term));
    }
}
