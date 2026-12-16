package com.RobinNotBad.BiliClient.service;

import org.junit.Test;
import static org.junit.Assert.*;

public class DashRouteHistoryTest {
    @Test public void updatesSmoothedScoreAndKeepsTracksSeparate() {
        DashRouteHistory h = new DashRouteHistory();
        h.record("VIDEO:a", 800, 100);
        h.record("VIDEO:a", 400, 110);
        assertEquals(700, h.score("VIDEO:a", 110));
        assertEquals(-1, h.score("AUDIO:a", 110));
        assertEquals(-1, h.score("VIDEO:a", 110 + DashRouteHistory.TTL_MS));
    }

    @Test public void boundedAndIgnoresInvalidOrNegligibleMeasurements() {
        DashRouteHistory h = new DashRouteHistory();
        for (int i = 0; i <= DashRouteHistory.MAX; i++) h.record("VIDEO:" + i, 400, i);
        assertEquals(-1, h.score("VIDEO:0", 100));
        assertEquals(400, h.score("VIDEO:" + DashRouteHistory.MAX, 100));
        h.record("VIDEO:x", -1, 100);
        h.record("VIDEO:x", 30001, 100);
        assertEquals(-1, h.score("VIDEO:x", 100));
        assertTrue(DashRouteHistory.meaningfullyFaster(200, 400));
        assertFalse(DashRouteHistory.meaningfullyFaster(350, 400));
        assertFalse(DashRouteHistory.meaningfullyFaster(410, 500));
        assertFalse(DashRouteHistory.meaningfullyFaster(-1, 400));
    }
}
