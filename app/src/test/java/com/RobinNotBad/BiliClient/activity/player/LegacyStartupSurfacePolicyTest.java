package com.RobinNotBad.BiliClient.activity.player;

import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import org.junit.Test;

public class LegacyStartupSurfacePolicyTest {
    @Test public void android5AttachedSoftwareWindowWithNoTextureFallsBack() {
        assertTrue(LegacyStartupSurfacePolicy.shouldFallback(21, true, false, false));
        assertTrue(LegacyStartupSurfacePolicy.shouldFallback(22, true, false, false));
    }

    @Test public void waitsForNormalSurfaceWhenWindowCouldSupportTextureRendering() {
        assertFalse(LegacyStartupSurfacePolicy.shouldFallback(21, true, true, false));
        assertFalse(LegacyStartupSurfacePolicy.shouldFallback(21, false, false, false));
        assertFalse(LegacyStartupSurfacePolicy.shouldFallback(21, true, false, true));
    }

    @Test public void doesNotChangeOtherVersions() {
        assertFalse(LegacyStartupSurfacePolicy.shouldFallback(19, true, false, false));
        assertFalse(LegacyStartupSurfacePolicy.shouldFallback(23, true, false, false));
        assertFalse(LegacyStartupSurfacePolicy.shouldFallback(35, true, false, false));
    }
}
