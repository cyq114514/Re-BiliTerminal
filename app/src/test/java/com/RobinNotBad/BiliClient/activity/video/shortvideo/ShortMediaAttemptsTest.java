package com.RobinNotBad.BiliClient.activity.video.shortvideo;

import org.junit.Test;
import static org.junit.Assert.*;

public class ShortMediaAttemptsTest {
    @Test public void eachTransportGetsOneLinearPassIndependentOfDecoderPreference() {
        for (boolean proxyFirst : new boolean[]{true,false}) {
            for (boolean hw : new boolean[]{true,false}) {
                for (int n : new int[]{1,3,12}) {
                    ShortMediaAttempts plan = new ShortMediaAttempts(proxyFirst, hw);
                    int nativeCount=0, proxyCount=0, softCount=0;
                    assertEquals(proxyFirst, plan.proxy());
                    do {
                        if (proxyFirst) assertTrue("modern devices never bypass the relay",plan.proxy());
                        if (plan.proxy()) {
                            assertEquals(0, plan.candidate());
                            proxyCount++;
                        } else {
                            assertEquals(nativeCount++ % n, plan.candidate());
                        }
                        if (plan.soft()) softCount++;
                        assertTrue(nativeCount + proxyCount <= (hw ? 2 : 1) * (n + 1));
                    } while (plan.advance(false,n));
                    assertEquals(proxyFirst ? 0 : (hw ? 2 : 1) * n, nativeCount);
                    assertEquals(hw ? 2 : 1, proxyCount);
                    assertEquals(hw ? (proxyFirst ? 1 : n + 1) : 0, softCount);
                    assertFalse(plan.advance(false,n));
                }
            }
        }
    }

    @Test public void kitkatKeepsNativeSoftwareBeforeEnteringTheCheckedRelayPermanently() {
        ShortMediaAttempts p = new ShortMediaAttempts(false,true);
        for (int phase=0; phase<4; phase++) {
            assertEquals(phase >= 2, p.proxy());
            assertEquals(phase % 2 != 0, p.soft());
            assertEquals(phase != 3, p.advance(false,1));
        }
        ShortMediaAttempts modern = new ShortMediaAttempts(true,true);
        assertTrue(modern.proxy()); assertFalse(modern.soft());
        assertTrue(modern.advance(false,5));
        assertTrue(modern.proxy()); assertTrue(modern.soft());
        assertFalse(modern.advance(false,5));
    }

    @Test public void passiveFailureAfterRenderingDoesNotRestartOrRearmTransport() {
        for (boolean proxy : new boolean[]{true,false}) {
            ShortMediaAttempts plan = new ShortMediaAttempts(proxy, true);
            assertFalse(plan.advance(true,4));
            assertFalse(plan.advance(false,4));
        }
    }
    @Test public void localNeverTriesAnOnlineTransportAndHasAtMostOneSoftwareFallback() {
        ShortMediaAttempts hard = ShortMediaAttempts.local(true);
        assertFalse(hard.proxy());
        assertFalse(hard.soft());
        assertEquals(0, hard.candidate());
        assertTrue(hard.advance(false, 12));
        assertTrue(hard.soft());
        assertFalse(hard.proxy());
        assertEquals(0, hard.candidate());
        assertFalse(hard.advance(false, 12));
        assertFalse(hard.advance(false, 12));
        assertFalse(ShortMediaAttempts.local(false).advance(false, 12));
        assertFalse(ShortMediaAttempts.local(true).advance(true, 12));
    }
}
