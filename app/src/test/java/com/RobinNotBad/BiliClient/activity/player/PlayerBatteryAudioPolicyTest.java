package com.RobinNotBad.BiliClient.activity.player;

import org.junit.Test;
import static org.junit.Assert.*;

public class PlayerBatteryAudioPolicyTest {
    @Test public void defaultOffIneligibleAndChargingNeverConsumeLowBatteryOffer() {
        PlayerBatteryAudioPolicy policy = new PlayerBatteryAudioPolicy();
        assertFalse(policy.claim(false, true, 18, false, 20));
        assertFalse(policy.claim(true, false, 18, false, 20));
        assertFalse(policy.claim(true, true, 18, true, 20));
        assertTrue(policy.claim(true, true, 18, false, 20));
    }

    @Test public void oneOfferPerLowBatteryPeriodAndRearmOnRecoveryOrCharge() {
        PlayerBatteryAudioPolicy policy = new PlayerBatteryAudioPolicy();
        assertTrue(policy.claim(true, true, 20, false, 20));
        assertFalse(policy.claim(true, true, 25, false, 20));
        assertFalse(policy.claim(true, true, 19, false, 20));
        assertFalse(policy.claim(true, false, 26, false, 20));
        assertTrue(policy.claim(true, true, 20, false, 20));
        assertFalse(policy.claim(true, false, 18, true, 20));
        assertTrue(policy.claim(true, true, 18, false, 20));
    }

    @Test public void invalidBatterySamplesNeverOffer() {
        assertEquals(-1, PlayerBatteryAudioPolicy.percent(-1, 100));
        assertEquals(-1, PlayerBatteryAudioPolicy.percent(105, 100));
        assertEquals(-1, PlayerBatteryAudioPolicy.percent(0, 0));
        assertEquals(15, PlayerBatteryAudioPolicy.percent(3, 20));
        assertFalse(PlayerBatteryAudioPolicy.canOffer(true, true, -1, false, 20));
    }

    @Test public void carriesCurrentMillisecondsWithoutUsingHistoryOrSeekingPastEnd() {
        assertEquals(14267, PlayerBatteryAudioPolicy.resumeMs(14267, 20000));
        assertEquals(19999, PlayerBatteryAudioPolicy.resumeMs(20000, 20000));
        assertEquals(0, PlayerBatteryAudioPolicy.resumeMs(-5, 20000));
        assertEquals(2, PlayerBatteryAudioPolicy.resumeMs(2, 20000));
    }
}
