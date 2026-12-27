package com.RobinNotBad.BiliClient.util;

import org.junit.Test;

import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

public class IjkBackendTest {
    @Test public void kitKatAndLollipopSupportDashButDefaultOff() {
        assertFalse(IjkBackend.supportsDash(18));
        assertFalse(IjkBackend.dashDefault(18));
        for (int sdk = 19; sdk <= 22; sdk++) {
            assertTrue(IjkBackend.supportsDash(sdk));
            assertFalse(IjkBackend.dashDefault(sdk));
        }
    }

    @Test public void dashRemainsOptInOnNewerAndroid() {
        assertTrue(IjkBackend.supportsDash(23));
        assertTrue(IjkBackend.supportsDash(30));
        assertFalse(IjkBackend.dashDefault(23));
        assertFalse(IjkBackend.dashDefault(30));
    }

    @Test public void shortsPreferRelayOnEveryAndroidVersion() {
        assertTrue(IjkBackend.proxyForShorts());
    }
}
