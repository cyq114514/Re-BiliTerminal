package com.RobinNotBad.BiliClient.util;

import org.junit.Test;

import static org.junit.Assert.assertEquals;

public class DynamicScheduleTest {
    private static final long NOW = 1_797_000_000L;

    @Test public void immediatePublicationDoesNotRequireASchedule() {
        assertEquals(DynamicSchedule.Status.VALID, DynamicSchedule.validate(null, NOW));
    }

    @Test public void serviceWindowIsInclusiveAtBothEnds() {
        assertEquals(DynamicSchedule.Status.TOO_SOON, DynamicSchedule.validate(NOW + 359, NOW));
        assertEquals(DynamicSchedule.Status.VALID, DynamicSchedule.validate(NOW + 360, NOW));
        assertEquals(DynamicSchedule.Status.VALID, DynamicSchedule.validate(NOW + 604800, NOW));
        assertEquals(DynamicSchedule.Status.TOO_LATE, DynamicSchedule.validate(NOW + 604801, NOW));
    }

    @Test public void aPreviouslyValidScheduleCanExpireDuringUpload() {
        long picked = NOW + 370;
        assertEquals(DynamicSchedule.Status.VALID, DynamicSchedule.validate(picked, NOW));
        assertEquals(DynamicSchedule.Status.TOO_SOON, DynamicSchedule.validate(picked, NOW + 11));
        assertEquals(DynamicSchedule.Status.TOO_SOON, DynamicSchedule.validate(NOW - 1, NOW));
    }
}
