package com.RobinNotBad.BiliClient.activity.announcement;

import com.RobinNotBad.BiliClient.model.HiwearAnnouncement;
import java.util.LinkedHashSet;

// Q100 (#264) timing, end states and read-key format. Only explicit local opt-in enables polling.
final class NoticePolicy {
    static final long RETRY = 30 * 60_000L, INTERVAL = 6 * 3_600_000L;
    static final int LIMIT = 5;

    static boolean due(boolean enabled, boolean busy, long now, long success, long attempt) {
        return enabled && !busy && elapsed(now, success, INTERVAL) && elapsed(now, attempt, RETRY);
    }

    private static boolean elapsed(long now, long then, long interval) {
        return then <= 0 || then > now || now - then >= interval;
    }

    static String key(HiwearAnnouncement a) {
        return a.number.isEmpty() ? "h:" + a.topicId + ":" + a.updatedAt + ":" + a.body.hashCode()
                : "n:" + a.number;
    }

    static LinkedHashSet<String> keys(String stored, String legacy) {
        LinkedHashSet<String> keys = new LinkedHashSet<>();
        for (String k : stored.split("\n")) if (!k.isEmpty()) keys.add(k);
        if (!legacy.isEmpty()) keys.add(legacy);
        return keys;
    }

    static boolean prompt(HiwearAnnouncement a) {
        String s = a.status.replace(" ", "");
        return a.formatValid && !s.matches("(?s).*(已结束|已失效|已过期|已作废).*|结束|失效|过期|作废");
    }
}
