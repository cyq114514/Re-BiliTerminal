package com.RobinNotBad.BiliClient.util;

import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import org.junit.Test;

public class TitleNavigationPolicyTest {
    @Test
    public void defaultAndUnknownValuesLeaveExistingActionsAlone() {
        for (int mode : new int[]{0, -1, 3, Integer.MAX_VALUE}) {
            assertFalse(TitleNavigationPolicy.closesDetails(mode));
            assertFalse(TitleNavigationPolicy.opensMenu(mode));
        }
    }

    @Test
    public void detailsOnlyDoesNotOpenMenuOnBrowsePages() {
        assertTrue(TitleNavigationPolicy.closesDetails(TitleNavigationPolicy.DETAILS_ONLY));
        assertFalse(TitleNavigationPolicy.opensMenu(TitleNavigationPolicy.DETAILS_ONLY));
    }

    @Test
    public void bothCategoriesCanBeEnabledWithoutChangingDefault() {
        assertTrue(TitleNavigationPolicy.closesDetails(TitleNavigationPolicy.DETAILS_AND_BROWSE));
        assertTrue(TitleNavigationPolicy.opensMenu(TitleNavigationPolicy.DETAILS_AND_BROWSE));
    }
}
