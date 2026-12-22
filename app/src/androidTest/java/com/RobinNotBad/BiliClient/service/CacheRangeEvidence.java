package com.RobinNotBad.BiliClient.service;

import java.util.regex.Matcher;
import java.util.regex.Pattern;

/** Evidence from the *request*, not a 206 response (the fixture deliberately sends bad 206s). */
final class CacheRangeEvidence {
    enum Kind { ZERO, PROBE, RESUME, INVALID }
    private static final Pattern RANGE = Pattern.compile("^bytes=([0-9]+)-([0-9]*)$");

    static Kind kind(String range, String validator, long verifiedPrefix, long total) {
        if (total <= 0) return Kind.INVALID;
        if (range == null) return validator == null ? Kind.ZERO : Kind.INVALID;
        Matcher r = RANGE.matcher(range);
        if (!r.matches()) return Kind.INVALID;
        try {
            long from = Long.parseLong(r.group(1));
            long end = r.group(2).isEmpty() ? total - 1 : Long.parseLong(r.group(2));
            if (from > end || end >= total) return Kind.INVALID;
            if (from == end) return Kind.PROBE;
            if (from == 0) return validator == null ? Kind.ZERO : Kind.INVALID;
            return from <= verifiedPrefix && "\"orig\"".equals(validator) ? Kind.RESUME : Kind.INVALID;
        } catch (NumberFormatException invalid) {
            return Kind.INVALID;
        }
    }

    static boolean payloadWitness(Kind kind, boolean expectedResume, long bytesSent) {
        return bytesSent > 1 && kind == (expectedResume ? Kind.RESUME : Kind.ZERO);
    }

    private CacheRangeEvidence() {}
}
