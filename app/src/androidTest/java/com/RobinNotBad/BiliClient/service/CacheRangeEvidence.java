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

    /** Only for a fixed representation and the sequential NORMAL retry case.
     * A request header and a final file hash alone do not prove the missing suffix arrived
     * over that range. Track actual fixture response bytes; a restarted full GET is not resume. */
    static final class NormalResume {
        private final long total;
        private long covered;
        private boolean valid, anyPayload;

        NormalResume(long prefix, long total) {
            this.total = total;
            this.covered = prefix;
            valid = prefix > 0 && prefix < total;
        }

        void record(String range, String validator, long bytes) {
            if (!valid) return;
            Kind type = kind(range, validator, covered, total);
            if (bytes < 0 || type == Kind.INVALID) { valid = false; return; }
            if (type == Kind.PROBE) { if (bytes > 1) valid = false; return; }
            // Reject any non-probe attempt to replace the suffix with data from zero.
            if (type != Kind.RESUME) { valid = false; return; }
            Matcher bounds = RANGE.matcher(range);
            if (!bounds.matches()) { valid = false; return; }
            long start = Long.parseLong(bounds.group(1));
            long end = bounds.group(2).isEmpty() ? total - 1 : Long.parseLong(bounds.group(2));
            if ((!anyPayload && bytes <= 1) || bytes > end - start + 1) { valid = false; return; }
            if (bytes > 1) anyPayload = true;
            covered = Math.max(covered, start + bytes);
        }

        boolean finished() { return valid && anyPayload && covered == total; }
    }

    private CacheRangeEvidence() {}
}
