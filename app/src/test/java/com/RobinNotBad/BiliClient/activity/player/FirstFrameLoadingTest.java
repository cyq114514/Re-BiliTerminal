package com.RobinNotBad.BiliClient.activity.player;

import android.os.Handler;
import android.os.Looper;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.annotation.LooperMode;
import java.util.concurrent.TimeUnit;
import static org.junit.Assert.*;
import static org.robolectric.Shadows.shadowOf;

@RunWith(RobolectricTestRunner.class)
@LooperMode(LooperMode.Mode.PAUSED)
public class FirstFrameLoadingTest {
    private int finished;
    private final FirstFrameLoading loading = new FirstFrameLoading(
            new Handler(Looper.getMainLooper()), () -> finished++);

    @Test public void textureWaitsForActualUpdateEvenAfterNativeNotification() {
        loading.begin(true);
        loading.update(true, false, true);
        assertTrue(loading.active());
        loading.update(true, true, true);
        assertFalse(loading.active());
        assertEquals(1, finished);
    }

    @Test public void surfaceWaitsForBothFrameAndLayoutInEitherOrder() {
        loading.begin(false);
        loading.update(false, false, true);
        assertTrue(loading.active());
        loading.update(true, false, true);
        assertEquals(1, finished);
        loading.begin(false);
        loading.update(true, false, false);
        assertTrue(loading.active());
        loading.update(true, false, true);
        assertEquals(2, finished);
    }

    @Test public void replacementCancelsOldTimeoutAndMissingFrameExpiresOnce() {
        loading.begin(true);
        shadowOf(Looper.getMainLooper()).idleFor(4, TimeUnit.SECONDS);
        loading.cancel();
        loading.begin(false);
        shadowOf(Looper.getMainLooper()).idleFor(1, TimeUnit.SECONDS);
        assertEquals(0, finished);
        shadowOf(Looper.getMainLooper()).idleFor(4, TimeUnit.SECONDS);
        assertEquals(1, finished);
        loading.update(true, false, true);
        assertEquals(1, finished);
    }

    @Test public void pauseFinishesImmediatelyWithoutLateDismissal() {
        loading.begin(true);
        loading.finish();
        assertEquals(1, finished);
        shadowOf(Looper.getMainLooper()).idleFor(6, TimeUnit.SECONDS);
        assertEquals(1, finished);
    }
}
