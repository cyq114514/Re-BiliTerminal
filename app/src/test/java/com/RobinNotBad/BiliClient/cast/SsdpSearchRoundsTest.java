package com.RobinNotBad.BiliClient.cast;

import org.junit.Test;

import static org.junit.Assert.*;

public class SsdpSearchRoundsTest {
    @Test
    public void cancelledWorkerCannotPublishSocketAfterNewRound() {
        SsdpDiscovery.SearchRounds<Object> rounds = new SsdpDiscovery.SearchRounds<>();
        int oldRound = rounds.begin();
        assertNull(rounds.cancel(oldRound));
        int newRound = rounds.begin();
        Object newSocket = new Object();
        assertTrue(rounds.publish(newRound, newSocket));
        assertFalse(rounds.publish(oldRound, new Object()));
        assertSame(newSocket, rounds.cancel(newRound));
        assertFalse(rounds.isRunning());
    }

    @Test
    public void lateFinishAndDismissCannotClearNewRound() {
        SsdpDiscovery.SearchRounds<Object> rounds = new SsdpDiscovery.SearchRounds<>();
        int oldRound = rounds.begin();
        Object oldSocket = new Object();
        assertTrue(rounds.publish(oldRound, oldSocket));
        assertSame(oldSocket, rounds.cancel(oldRound));
        int newRound = rounds.begin();
        assertNull(rounds.cancel(oldRound));
        assertFalse(rounds.finish(oldRound));
        assertTrue(rounds.owns(newRound));
        assertEquals(0, rounds.begin());
        assertTrue(rounds.finish(newRound));
        assertFalse(rounds.isRunning());
    }
}
