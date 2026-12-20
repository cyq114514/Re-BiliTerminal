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
        assertEquals("B", attempt.takeAlternate("A", false, true, 100));
        assertNull(attempt.takeAlternate("B", false, true, 100));
        attempt.resetForManualRetry();
        assertEquals("A", attempt.takeAlternate("B", false, true, 100));
        assertNull(attempt.takeAlternate("A", false, true, 100));
    }

    @Test public void doesNotSwitchAfterPreparedOrWhenOnlyCurrentExists() {
        LiveRouteAttempt attempt = new LiveRouteAttempt(Arrays.asList("A", "B"));
        assertNull(attempt.takeAlternate("A", true, true, 100));
        assertEquals("B", attempt.takeAlternate("A", false, true, 100));
        assertNull(new LiveRouteAttempt(Collections.singletonList("A")).takeAlternate("A", false, true, 100));
    }

    @Test public void twoFastSameKindFailuresMayReachOneEquivalentOppositeKind() {
        String a = "https://a.bilivideo.com/r.flv?sig=a.m3u8";
        String b = "https://b.bilivideo.com/r.FLV?sig=b";
        String c = "https://a.bilivideo.com/r.m3u8?sig=c.flv";
        String d = "https://d.bilivideo.com/r.m3u8";
        LiveRouteAttempt t = new LiveRouteAttempt(Arrays.asList(a, b, c, d));
        assertEquals(b, t.takeAlternate(a, false, true, 100));
        assertEquals(c, t.takeAlternate(b, false, true, 100));
        assertNull(t.takeAlternate(c, false, true, 100));
        assertFalse(t.routeSummary(c).contains("sig"));
        assertFalse(t.routeSummary(c).contains("bilivideo"));
        t = new LiveRouteAttempt(Arrays.asList(c, d, a, b));
        assertEquals(d, t.takeAlternate(c, false, true, 100));
        assertEquals(a, t.takeAlternate(d, false, true, 100));
        assertNull(t.takeAlternate(a, false, true, 100));
    }

    @Test public void extraRetryRequiresKnownIdenticalKindsAndTwoNativeFailures() {
        String a = "https://a.bilivideo.com/a.flv", b = "https://b.bilivideo.com/a.flv";
        String c = "https://a.bilivideo.com/h.m3u8", mystery = "https://a.bilivideo.com/play?format=.flv";
        for (boolean firstNative : new boolean[]{false, true})
            for (boolean secondNative : new boolean[]{false, true}) {
                LiveRouteAttempt t = new LiveRouteAttempt(Arrays.asList(a,b,c));
                assertEquals(b, t.takeAlternate(a, false, firstNative, 9500));
                assertEquals(firstNative && secondNative ? c : null, t.takeAlternate(b, false, secondNative, 100));
            }
        for (String first : Arrays.asList(c, mystery)) {
            LiveRouteAttempt t = new LiveRouteAttempt(Arrays.asList(first,b,a));
            assertEquals(b, t.takeAlternate(first, false, true, 100));
            assertNull(t.takeAlternate(b, false, true, 100));
        }
        LiveRouteAttempt t = new LiveRouteAttempt(Arrays.asList(a,b,mystery));
        assertEquals(b, t.takeAlternate(a, false, true, 100));
        assertNull(t.takeAlternate(b, false, true, 100));
        assertEquals("unknown", LiveRouteAttempt.mediaKind(mystery));
        t = new LiveRouteAttempt(Arrays.asList(a,b,c));
        assertEquals(b, t.takeAlternate(a, false, true, 4000));
        assertNull(t.takeAlternate(b, false, true, 3001));
        assertTrue(LiveRouteAttempt.isFastOpen(3000));
        assertFalse(LiveRouteAttempt.isFastOpen(3001));
    }

    @Test public void javaRecoveryIsSingleUseExactRouteAndOnlyForPreHeaderNativeFailure() {
        String selected = "https://a.bilivideo.com/a.flv?proof=one";
        String alternate = "https://b.bilivideo.com/b.flv?proof=two";
        String hls = "https://b.bilivideo.com/b.m3u8?proof=three";
        LiveRouteAttempt t = new LiveRouteAttempt(Arrays.asList(selected, alternate, hls));
        assertEquals(alternate, t.takeAlternate(selected, false, true, 100));
        assertEquals(hls, t.takeAlternate(alternate, false, true, 100));
        assertNull(t.takeAlternate(hls, false, true, 100));
        assertFalse(t.claimJava(hls, true, true));
        assertFalse(t.claimJava(hls, false, false));
        assertFalse(t.claimJava(hls.replace("three", "changed"), false, true));
        assertTrue(t.claimJava(hls, false, true));
        assertTrue(t.usesJava(hls));
        assertFalse(t.usesJava(alternate));
        assertFalse(t.claimJava(hls, false, true));
        assertFalse(t.claimJava(alternate, false, true));
        assertNull(t.takeAlternate(hls, false, true, 100));
        t.resetForManualRetry();
        assertFalse(t.usesJava(hls));
        assertEquals(selected, t.takeAlternate(hls, false, true, 100));
    }

    @Test public void recognizesNativeReportInEitherErrorCodeField() {
        assertTrue(LiveRouteAttempt.isNativeOpenFailure(-10000, 0));
        assertTrue(LiveRouteAttempt.isNativeOpenFailure(1, -10000));
        assertFalse(LiveRouteAttempt.isNativeOpenFailure(1, -38));
    }
}
