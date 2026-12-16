package com.RobinNotBad.BiliClient.service;

import java.util.regex.Matcher;
import java.util.regex.Pattern;

/** The native DASH reader issues open-ended byte ranges. Never race unknown representations. */
final class DashResumeRange {
    private static final Pattern REQUEST = Pattern.compile("bytes=(\\d{1,19})-");
    private static final Pattern RESPONSE = Pattern.compile("bytes (\\d{1,19})-(\\d{1,19})/(\\d{1,19})");
    private DashResumeRange() {}

    static long start(String range) {
        if (range == null || range.length() > 26) return -1;
        Matcher m = REQUEST.matcher(range);
        if (!m.matches()) return -1;
        try { return Long.parseLong(m.group(1)); }
        catch (NumberFormatException invalid) { return -1; }
    }

    static long total(String contentRange, long offset, long contentLength) {
        if (offset < 0 || contentRange == null || contentRange.length() > 66) return -1;
        Matcher m = RESPONSE.matcher(contentRange);
        if (!m.matches()) return -1;
        try {
            long from = Long.parseLong(m.group(1));
            long end = Long.parseLong(m.group(2));
            long total = Long.parseLong(m.group(3));
            if (from != offset || end < from || end >= total) return -1;
            if (contentLength >= 0 && contentLength != end - from + 1) return -1;
            return total;
        } catch (NumberFormatException invalid) { return -1; }
    }

    static boolean coversFullTail(String contentRange, long start, long expectedTotal) {
        if (contentRange == null || contentRange.length() > 66) return false;
        Matcher m = RESPONSE.matcher(contentRange);
        if (!m.matches()) return false;
        try {
            return expectedTotal > start && Long.parseLong(m.group(1)) == start
                    && Long.parseLong(m.group(2)) == expectedTotal - 1
                    && Long.parseLong(m.group(3)) == expectedTotal;
        } catch (NumberFormatException invalid) { return false; }
    }

    static boolean accepts(int status, String range, String encoding, long length, long start, long expectedTotal) {
        return status == 206 && expectedTotal > 0 && start > 0
                && (encoding == null || "identity".equalsIgnoreCase(encoding))
                && total(range, start, length) == expectedTotal;
    }
}
