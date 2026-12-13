package com.RobinNotBad.BiliClient.activity.video;

import static org.junit.Assert.assertEquals;

import org.junit.Test;

public class QuickCacheQualityTest {
    @Test public void exactPolicyDoesNotChooseAnUnadvertisedQuality() {
        assertEquals(-1, QuickCacheQuality.position(2, new int[]{16, 64, 32}, 4));
        assertEquals(1, QuickCacheQuality.position(3, new int[]{16, 64, 32}, 4));
        assertEquals(2, QuickCacheQuality.position(4, new int[]{16, 64, 32}, 4));
    }

    @Test public void highestUsesUnsortedServerEntriesAndIgnoresInvalidIds() {
        assertEquals(2, QuickCacheQuality.position(1, new int[]{16, 0, 112, 80}, 6));
        assertEquals(-1, QuickCacheQuality.position(1, new int[]{0, -1}, 2));
    }

    @Test public void dialogAndUnknownPreferencesDoNotAutoQueue() {
        assertEquals(-1, QuickCacheQuality.position(0, new int[]{64}, 4));
        assertEquals(-1, QuickCacheQuality.position(25, new int[]{64}, 4));
    }

    @Test public void audioUsesItsOwnItemAndNeedsUsableList() {
        assertEquals(7, QuickCacheQuality.position(6, new int[]{64}, 7));
        assertEquals(-1, QuickCacheQuality.position(6, null, 7));
        assertEquals(-1, QuickCacheQuality.position(6, new int[0], 7));
    }
}
