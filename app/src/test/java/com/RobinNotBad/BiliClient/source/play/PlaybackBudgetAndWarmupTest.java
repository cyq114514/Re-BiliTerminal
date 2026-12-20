package com.RobinNotBad.BiliClient.source.play;
import java.util.Collections;
import org.junit.Test;
import static org.junit.Assert.*;
public class PlaybackBudgetAndWarmupTest {
    @Test public void resolutionCannotSpendPreparationReserve() {
        EpisodeAttemptQueue<String> q = new EpisodeAttemptQueue<>(Collections.singletonList("a"),100,25000);
        assertEquals(22000,q.remaining(100,3000)); assertEquals(0,q.remaining(22200,3000));
        assertEquals(2900,q.remaining(22200,0)); assertEquals(0,q.remaining(26000,0));
    }
    @Test public void eligibilityRequiresValidUnroundedProgressAndKnownBattery() {
        assertFalse(WarmupPolicy.eligibleProgress(80,101)); assertTrue(WarmupPolicy.eligibleProgress(81,101));
        assertFalse(WarmupPolicy.eligibleProgress(9,0)); assertFalse(WarmupPolicy.eligibleProgress(110,100));
        assertTrue(WarmupPolicy.healthyBattery(30,100)); assertFalse(WarmupPolicy.healthyBattery(29,100));
        assertFalse(WarmupPolicy.healthyBattery(-1,100)); assertFalse(WarmupPolicy.healthyBattery(100,0));
    }
}
