package com.RobinNotBad.BiliClient.util;

import org.junit.Test;

import static org.junit.Assert.*;

public class IjkBackendTest {
    @Test public void dualLibrariesKeepKitKatAndLollipopOnOriginalPlayback() {
        assertFalse(IjkBackend.supportsDash(true, true, 19));
        assertFalse(IjkBackend.supportsDash(true, true, 21));
        assertFalse(IjkBackend.supportsDash(true, true, 22));
        assertTrue(IjkBackend.supportsDash(true, true, 23));
        assertTrue(IjkBackend.supportsDash(true, true, 30));
    }

    @Test public void unchangedBuildAndExplicitExperimentKeepTheirOriginalPolicy() {
        assertFalse(IjkBackend.supportsDash(false, false, 30));
        assertTrue(IjkBackend.supportsDash(true, false, 30));
    }
}
