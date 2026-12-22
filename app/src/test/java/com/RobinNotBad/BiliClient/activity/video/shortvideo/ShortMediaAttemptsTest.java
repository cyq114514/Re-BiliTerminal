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
                        if (plan.proxy()) {
                            assertEquals(0, plan.candidate());
                            proxyCount++;
                        } else {
                            assertEquals(nativeCount++, plan.candidate());
                        }
                        if (plan.soft()) { assertTrue(plan.proxy()); softCount++; }
                        assertTrue(nativeCount + proxyCount <= n + 2);
                    } while (plan.advance(false,n));
                    assertEquals(n, nativeCount);
                    assertEquals(hw ? 2 : 1, proxyCount);
                    assertEquals(hw ? 1 : 0, softCount);
                    assertFalse(plan.advance(false,n));
                }
            }
        }
    }

    @Test public void passiveFailureAfterRenderingDoesNotRestartOrRearmTransport() {
        for (boolean proxy : new boolean[]{true,false}) {
            ShortMediaAttempts plan = new ShortMediaAttempts(proxy, true);
            assertFalse(plan.advance(true,4));
            assertFalse(plan.advance(false,4));
        }
    }
}
