package com.RobinNotBad.BiliClient.activity.user;

import java.util.ArrayList;
import java.util.Calendar;
import java.util.Collection;
import java.util.Collections;
import java.util.HashMap;
import java.util.Map;
import java.util.TimeZone;
import java.util.TreeSet;

final class HistoryYearFilter {
    private HistoryYearFilter() {}

    static <T> Map<T, Integer> resolveYears(Map<T, Long> timestamps, TimeZone zone) {
        Calendar calendar = Calendar.getInstance(zone);
        Map<T, Integer> years = new HashMap<>();
        for (Map.Entry<T, Long> entry : timestamps.entrySet()) {
            int year = resolveYear(entry.getValue(), calendar);
            if (year != 0) years.put(entry.getKey(), year);
        }
        return years;
    }

    private static int resolveYear(Long timestamp, Calendar calendar) {
        if (timestamp == null || timestamp <= 0 || timestamp > Long.MAX_VALUE / 1000L) return 0;
        calendar.setTimeInMillis(timestamp * 1000L);
        return calendar.get(Calendar.YEAR);
    }

    static boolean matches(Integer rowYear, int selection) {
        return selection == 0 || (rowYear != null && rowYear == selection);
    }

    static boolean isBeforeYear(long timestamp, int selection, TimeZone zone) {
        int year = resolveYear(timestamp, Calendar.getInstance(zone));
        return year > 0 && year < selection;
    }

    static ArrayList<Integer> availableYears(Collection<Integer> knownYears) {
        TreeSet<Integer> years = new TreeSet<>(Collections.reverseOrder());
        years.addAll(knownYears);
        return new ArrayList<>(years);
    }
}
