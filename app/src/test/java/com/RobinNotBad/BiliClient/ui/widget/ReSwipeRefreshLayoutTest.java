package com.RobinNotBad.BiliClient.ui.widget;

import static org.junit.Assert.assertEquals;

import android.app.Application;

import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.annotation.Config;

@RunWith(RobolectricTestRunner.class)
@Config(sdk = 33, application = Application.class)
public class ReSwipeRefreshLayoutTest {
    @Test
    public void legacyIndicatorUsesWhiteForDarkOrTransparentAccents() {
        assertEquals(0xFFFFFFFF, ReSwipeRefreshLayout.readableLegacyColor(0xFF000000));
        assertEquals(0xFFFFFFFF, ReSwipeRefreshLayout.readableLegacyColor(0xFF262626));
        assertEquals(0xFFFFFFFF, ReSwipeRefreshLayout.readableLegacyColor(0x00FFFFFF));
    }

    @Test
    public void legacyIndicatorKeepsReadableAccent() {
        assertEquals(0xFFFE679A, ReSwipeRefreshLayout.readableLegacyColor(0xFFFE679A));
    }
}
