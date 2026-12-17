package com.RobinNotBad.BiliClient.service;

import org.junit.Test;

import static org.junit.Assert.*;

public class DashResumeRangeTest {
    @Test public void parsesOnlyNativeOpenEndedRanges() {
        assertEquals(0L, DashResumeRange.start("bytes=0-"));
        assertEquals(168619244L, DashResumeRange.start("bytes=168619244-"));
        for (String invalid : new String[]{null, "bytes=-10", "bytes=1-2", "bytes=1-,2-", "bytes=9223372036854775808-"}) {
            assertEquals(invalid, -1L, DashResumeRange.start(invalid));
        }
    }

    @Test public void mirrorsMustReturnTheExactStartAndRepresentationLength() {
        assertTrue(DashResumeRange.accepts(206, "bytes 2-4/5", "identity", 3, 2, 5));
        assertFalse(DashResumeRange.accepts(200, "bytes 2-4/5", null, 3, 2, 5));
        assertFalse(DashResumeRange.accepts(206, "bytes 1-4/5", null, 4, 2, 5));
        assertFalse(DashResumeRange.accepts(206, "bytes 2-4/6", null, 3, 2, 5));
        assertFalse(DashResumeRange.accepts(206, "bytes 2-4/*", null, 3, 2, 5));
        assertFalse(DashResumeRange.accepts(206, "bytes 2-5/5", null, 4, 2, 5));
        assertFalse(DashResumeRange.accepts(206, "bytes 2-4/5", null, 4, 2, 5));
        assertFalse(DashResumeRange.accepts(206, "bytes 2-4/5", "gzip", 3, 2, 5));
    }
}
