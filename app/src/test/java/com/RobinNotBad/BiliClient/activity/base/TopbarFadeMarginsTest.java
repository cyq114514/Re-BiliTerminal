package com.RobinNotBad.BiliClient.activity.base;

import static org.junit.Assert.assertArrayEquals;
import static org.junit.Assert.assertEquals;

import android.app.Application;
import android.view.View;
import android.view.ViewGroup.MarginLayoutParams;

import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.RuntimeEnvironment;
import org.robolectric.annotation.Config;

@RunWith(RobolectricTestRunner.class)
@Config(sdk = 33, application = Application.class)
public class TopbarFadeMarginsTest {
    private static MarginLayoutParams margins(int left, int top, int right, int bottom) {
        MarginLayoutParams params = new MarginLayoutParams(100, 40);
        params.setMargins(left, top, right, bottom);
        return params;
    }

    private static void assertMargins(MarginLayoutParams params, int... expected) {
        assertArrayEquals(expected, new int[]{params.leftMargin, params.topMargin,
                params.rightMargin, params.bottomMargin});
    }

    @Test public void offIsNoOpUntilFadeOwnsMarginsAndRestoresAfterToggles() {
        View bar = new View(RuntimeEnvironment.getApplication());
        MarginLayoutParams params = margins(3, 5, 7, 11);
        bar.setLayoutParams(params);
        TopbarFadeMargins.apply(bar, 0, 0);
        assertMargins(params, 3, 5, 7, 11);
        TopbarFadeMargins.apply(bar, 9, 13);
        assertMargins(params, -6, -8, -2, -2);
        TopbarFadeMargins.apply(bar, 9, 13);
        assertMargins(params, -6, -8, -2, -2);
        TopbarFadeMargins.apply(bar, 2, 4);
        assertMargins(params, 1, 1, 5, 7);
        TopbarFadeMargins.apply(bar, 0, 0);
        assertMargins(params, 3, 5, 7, 11);
    }

    @Test public void relativeMarginsAndReplacedParamsSurvive() {
        View bar = new View(RuntimeEnvironment.getApplication());
        MarginLayoutParams params = margins(1, 2, 3, 4);
        params.setMarginStart(13);
        params.setMarginEnd(17);
        bar.setLayoutParams(params);
        TopbarFadeMargins.apply(bar, 9, 4);
        assertEquals(4, params.getMarginStart());
        assertEquals(8, params.getMarginEnd());
        TopbarFadeMargins.apply(bar, 0, 0);
        assertEquals(13, params.getMarginStart());
        assertEquals(17, params.getMarginEnd());

        TopbarFadeMargins.apply(bar, 9, 4);
        MarginLayoutParams replaced = margins(2, 4, 6, 8);
        bar.setLayoutParams(replaced);
        TopbarFadeMargins.apply(bar, 0, 0);
        assertMargins(replaced, 2, 4, 6, 8);
    }
}
