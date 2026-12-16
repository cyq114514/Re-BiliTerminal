package com.RobinNotBad.BiliClient.activity.player;

import static com.RobinNotBad.BiliClient.activity.player.MidstreamPlaybackWatchdog.Action.*;
import static org.junit.Assert.assertEquals;

import org.junit.Test;

public class MidstreamPlaybackWatchdogTest {
    @Test public void sustainedFreezeReloadsOnceEvenWithANewPlayer() {
        MidstreamPlaybackWatchdog watchdog = new MidstreamPlaybackWatchdog();
        assertEquals(RELOAD, freeze(watchdog, new Object(), 5000, 0));
        assertEquals(OFFER_RETRY, freeze(watchdog, new Object(), 5300, 30_000));
    }

    @Test public void slowButAdvancingPlaybackIsNotReloaded() {
        MidstreamPlaybackWatchdog watchdog = new MidstreamPlaybackWatchdog();
        Object player = new Object();
        for (int t = 0; t < 80; t++) {
            assertEquals(NONE, watchdog.sample(player, 4000 + t * 35, 45_000, t * 1000));
        }
    }

    @Test public void startupEndAndUnknownDurationDoNotTriggerRecovery() {
        for (int duration : new int[]{0, 45_000}) {
            MidstreamPlaybackWatchdog watchdog = new MidstreamPlaybackWatchdog();
            Object player = new Object();
            for (int t = 0; t < 35; t++) {
                assertEquals(NONE, watchdog.sample(player, 0, duration, t * 1000));
            }
            for (int t = 0; t < 35; t++) {
                assertEquals(NONE, watchdog.sample(player, 44_500, duration, (t + 35) * 1000));
            }
        }
    }

    @Test public void pauseSeekAndMissingSamplesStartAFreshWindow() {
        MidstreamPlaybackWatchdog watchdog = new MidstreamPlaybackWatchdog();
        Object player = new Object();
        for (int t = 0; t < 25; t++) {
            assertEquals(NONE, watchdog.sample(player, 5000, 45_000, t * 1000));
        }
        assertEquals(NONE, watchdog.sample(player, 2000, 45_000, 25_000)); // seek backwards
        assertEquals(NONE, watchdog.sample(player, 2000, 45_000, 60_000)); // gap
        watchdog.resetObservation(); // user pause or background
        assertEquals(RELOAD, freeze(watchdog, player, 2000, 65_000));
    }

    private static MidstreamPlaybackWatchdog.Action freeze(MidstreamPlaybackWatchdog watchdog,
                                                            Object player, int position, long start) {
        for (long t = 0; t < MidstreamPlaybackWatchdog.STALL_MS; t += 1000) {
            assertEquals(NONE, watchdog.sample(player, position, 45_000, start + t));
        }
        return watchdog.sample(player, position, 45_000, start + MidstreamPlaybackWatchdog.STALL_MS);
    }
}
