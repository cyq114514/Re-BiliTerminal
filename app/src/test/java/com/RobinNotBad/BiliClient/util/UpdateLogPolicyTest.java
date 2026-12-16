package com.RobinNotBad.BiliClient.util;

import org.junit.Test;

import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

public class UpdateLogPolicyTest {
    @Test public void firstInstallDoesNotInterruptOnboarding() {
        assertFalse(UpdateLogPolicy.isUpgrade(20261214, -1, "1.5.2", "", false));
    }

    @Test public void coveringVeryOldInstallShowsCurrentNotes() {
        assertTrue(UpdateLogPolicy.isUpgrade(20261214, -1, "1.5.2", "", true));
    }

    @Test public void existingLegacyNameMigratesWithoutRepeatingAlreadySeenNotes() {
        assertFalse(UpdateLogPolicy.isUpgrade(20261214, -1, "1.5.2", "1.5.2", true));
        assertTrue(UpdateLogPolicy.isUpgrade(20261214, -1, "1.5.2", "1.5.1", true));
    }

    @Test public void buildUpgradeIsDetectedEvenWhenPublicNameDidNotChange() {
        assertTrue(UpdateLogPolicy.isUpgrade(20261214, 20261213, "1.5.2", "1.5.2", true));
    }

    @Test public void sameOrLowerBuildDoesNotOpenNotes() {
        assertFalse(UpdateLogPolicy.isUpgrade(20261214, 20261214, "1.5.2", "1.5.2", true));
        assertFalse(UpdateLogPolicy.isUpgrade(20261214, 20261215, "1.5.2", "1.5.3", true));
    }
}
