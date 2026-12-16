package com.RobinNotBad.BiliClient.activity.player;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

import org.junit.Test;

import java.util.Arrays;
import java.util.Collections;

public class LiveRouteAttemptTest {
    @Test public void oneAutomaticRetryPerAttemptThenManualRetryCanTryAgain() {
        LiveRouteAttempt attempt = new LiveRouteAttempt(Arrays.asList("A", "A", "B", "C"));
        assertEquals("B", attempt.takeAlternate("A", false));
        assertNull(attempt.takeAlternate("B", false));
        attempt.resetForManualRetry();
        assertEquals("A", attempt.takeAlternate("B", false));
        assertNull(attempt.takeAlternate("A", false));
    }

    @Test public void doesNotSwitchAfterPreparedOrWhenOnlyCurrentExists() {
        LiveRouteAttempt attempt = new LiveRouteAttempt(Arrays.asList("A", "B"));
        assertNull(attempt.takeAlternate("A", true));
        assertEquals("B", attempt.takeAlternate("A", false));
        assertNull(new LiveRouteAttempt(Collections.singletonList("A")).takeAlternate("A", false));
    }

    @Test public void recognizesNativeReportInEitherErrorCodeField() {
        assertTrue(LiveRouteAttempt.isNativeOpenFailure(-10000, 0));
        assertTrue(LiveRouteAttempt.isNativeOpenFailure(1, -10000));
        assertFalse(LiveRouteAttempt.isNativeOpenFailure(1, -38));
    }
}
