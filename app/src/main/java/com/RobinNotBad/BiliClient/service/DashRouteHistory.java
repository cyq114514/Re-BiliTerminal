package com.RobinNotBad.BiliClient.service;

import java.util.LinkedHashMap;

/** Recent actual resume-range first-byte measurements, never synthetic probes. */
final class DashRouteHistory {
    static final int MAX = 96;
    static final long TTL_MS = 10 * 60_000L;
    private final LinkedHashMap<String, Sample> scores = new LinkedHashMap<>();

    private static final class Sample {
        final long ms, last;
        Sample(long ms, long last) { this.ms = ms; this.last = last; }
    }

    synchronized void record(String key, long cost, long now) {
        if (key == null || cost < 0 || cost > 30_000) return;
        Sample previous = fresh(key, now);
        scores.remove(key);
        scores.put(key, new Sample(previous == null ? cost : (previous.ms * 3 + cost + 2) / 4, now));
        while (scores.size() > MAX) scores.remove(scores.keySet().iterator().next());
    }

    synchronized long score(String key, long now) {
        Sample s = fresh(key, now);
        return s == null ? -1 : s.ms;
    }

    private Sample fresh(String key, long now) {
        Sample s = scores.get(key);
        if (s != null && (now < s.last || now - s.last >= TTL_MS)) {
            scores.remove(key);
            return null;
        }
        return s;
    }

    static boolean meaningfullyFaster(long candidate, long preferred) {
        return candidate >= 0 && preferred >= 0 && preferred - candidate >= 120 && candidate * 5 <= preferred * 4;
    }
}
