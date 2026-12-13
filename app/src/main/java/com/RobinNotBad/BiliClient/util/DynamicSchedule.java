package com.RobinNotBad.BiliClient.util;

/** Validates Bilibili scheduled publication timestamps, expressed in Unix seconds. */
public final class DynamicSchedule {
    private static final long MIN_LEAD_SECONDS = 6 * 60L;
    private static final long MAX_LEAD_SECONDS = 7 * 24 * 60 * 60L;

    public enum Status { VALID, TOO_SOON, TOO_LATE }

    private DynamicSchedule() {}

    public static Status validate(Long scheduledAt, long now) {
        if (scheduledAt == null) return Status.VALID; // Regular immediate publication.
        long delay = scheduledAt - now;
        if (delay < MIN_LEAD_SECONDS) return Status.TOO_SOON;
        return delay <= MAX_LEAD_SECONDS ? Status.VALID : Status.TOO_LATE;
    }
}
