package com.RobinNotBad.BiliClient.util;

import org.junit.Test;

import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

public class IjkBackendTest {
    @Test public void oneNativeSetKeepsSingleFilePlaybackOnKitKatAndLollipop() {
        assertFalse(IjkBackend.supportsDash(19));
        assertFalse(IjkBackend.supportsDash(21));
        assertFalse(IjkBackend.supportsDash(22));
    }

    @Test public void dashStartsAtMarshmallow() {
        assertTrue(IjkBackend.supportsDash(23));
        assertTrue(IjkBackend.supportsDash(30));
    }
}
