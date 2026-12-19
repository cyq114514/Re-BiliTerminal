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
public class PlaybackStartupTest {
    private final PlaybackStartup startup = new PlaybackStartup(new Handler(Looper.getMainLooper()));
    private int timeouts;

    private void advance(long milliseconds) {
        shadowOf(Looper.getMainLooper()).idleFor(milliseconds, TimeUnit.MILLISECONDS);
    }

    @Test public void slowStartupAllowsManualRetryThenTimesOutOnce() {
        startup.watch(() -> timeouts++);
        advance(4999);
        assertFalse(startup.canRetryEarly());
        advance(1);
        assertTrue(startup.canRetryEarly());
        advance(19999);
        assertEquals(0, timeouts);
        advance(1);
        assertEquals(1, timeouts);
        assertFalse(startup.canRetryEarly());
        advance(25000);
        assertEquals(1, timeouts);
    }

    @Test public void replacedAndRetiredPlayersCannotTriggerRecovery() {
        startup.watch(() -> timeouts++);
        advance(20000);
        startup.watch(() -> timeouts++);
        advance(5000);
        assertEquals(0, timeouts);
        startup.cancel();
        advance(25000);
        assertEquals(0, timeouts);
    }

    @Test public void nativeResourceFailureCancelsTimeoutWithoutAutomaticRetry() {
        startup.watch(() -> timeouts++);
        assertFalse(startup.submitNativePrepare(() -> { throw new OutOfMemoryError(); }));
        advance(30_000);
        assertEquals(0, timeouts);
        assertFalse(startup.takeRetry());
        startup.reset();
        assertTrue(startup.submitNativePrepare(() -> {}));
        assertTrue(startup.takeRetry());
    }

    @Test(expected = IllegalStateException.class)
    public void nativeIllegalStateStillReachesExistingErrorHandling() {
        startup.submitNativePrepare(() -> { throw new IllegalStateException(); });
    }

    @Test public void fallbackDoesNotLoopAndNextStartGetsItsOwnBudget() {
        assertTrue(startup.takeRetry());
        startup.watch(() -> timeouts++);
        startup.cancel();
        assertFalse(startup.takeRetry());
        startup.watch(() -> timeouts++);
        startup.reset();
        advance(25000);
        assertEquals(0, timeouts);
        assertTrue(startup.takeRetry());
    }
}
