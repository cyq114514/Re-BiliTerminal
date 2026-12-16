package com.RobinNotBad.BiliClient.activity.video;

import java.util.Collection;
import java.util.LinkedHashSet;

/** Playback session identity, independent of the mutable Watch Later adapter. */
public final class WatchLaterQueue {
    public static final String EXTRA_ITEMS = "watch_later_queue_aids";
    public static final String EXTRA_ACTIVE = "watch_later_queue_active";
    public static final String EXTRA_HAS_NEXT = "watch_later_queue_has_next";
    public static final String EXTRA_ADVANCE = "watch_later_queue_advance";
    private static final int MAX_ITEMS = 200;

    private WatchLaterQueue() {}

    /** No valid selected entry means no queue, never reinterpret the click as the first video. */
    public static long[] fromSelected(Collection<Long> orderedAids, long selectedAid) {
        if (selectedAid <= 0) return new long[0];
        LinkedHashSet<Long> items = new LinkedHashSet<>();
        boolean started = false;
        for (Long aid : orderedAids) {
            if (aid == null || aid <= 0) continue;
            if (aid == selectedAid) started = true;
            if (started) items.add(aid);
            if (items.size() == MAX_ITEMS) break;
        }
        long[] result = new long[items.size()];
        int index = 0;
        for (Long aid : items) result[index++] = aid;
        return result;
    }

    public static boolean contains(long[] items, long aid) {
        if (items == null || items.length > MAX_ITEMS || aid <= 0) return false;
        for (long entry : items) if (entry == aid) return true;
        return false;
    }

    /** Completion-only gate: ordinary, paused-in-background or exhausted sessions do not advance. */
    public static boolean shouldAdvanceOnCompletion(boolean autoNext, boolean active,
                                                     boolean hasNext, boolean foreground) {
        return autoNext && active && hasNext && foreground;
    }

    /** Used by the jump page on an Activity result; ordinary returns must not advance the queue. */
    static long nextAfterPlayerResult(long[] items, long currentAid, boolean success,
                                      boolean advanceSignaled, boolean usesBuiltIn) {
        return success && advanceSignaled && usesBuiltIn ? next(items, currentAid) : 0;
    }

    public static long next(long[] items, long currentAid) {
        if (items == null || items.length > MAX_ITEMS || currentAid <= 0) return 0;
        for (int i = 0; i < items.length - 1; i++) {
            if (items[i] == currentAid) {
                long candidate = items[i + 1];
                return candidate > 0 && candidate != currentAid ? candidate : 0;
            }
        }
        return 0;
    }
}
