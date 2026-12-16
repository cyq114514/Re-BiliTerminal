package com.RobinNotBad.BiliClient.service;

import org.junit.Test;

import static org.junit.Assert.*;

public class AudioAbLoopTest {
    @Test public void definesExplicitBoundsThenTurnsOff() {
        AudioAbLoop pending = AudioAbLoop.OFF.next(2000, 15000);
        assertEquals(2000, pending.start);
        assertFalse(pending.isActive());
        AudioAbLoop active = pending.next(7000, 15000);
        assertTrue(active.isActive());
        assertFalse(active.reachedEnd(6999));
        assertTrue(active.reachedEnd(7000));
        assertSame(AudioAbLoop.OFF, active.next(9000, 15000));
    }

    @Test public void acceptsReverseOrder() {
        AudioAbLoop active = AudioAbLoop.OFF.next(7000, 15000).next(2000, 15000);
        assertEquals(2000, active.start);
        assertEquals(7000, active.end);
    }

    @Test public void rejectsShortRangeWithoutInventingAnEndpoint() {
        AudioAbLoop pending = AudioAbLoop.OFF.next(3000, 15000);
        assertSame(pending, pending.next(3999, 15000));
        assertTrue(pending.next(4000, 15000).isActive());
    }

    @Test public void boundsMarkersAndRejectsUnknownDuration() {
        assertSame(AudioAbLoop.OFF, AudioAbLoop.OFF.next(1000, 0));
        AudioAbLoop active = AudioAbLoop.OFF.next(-10, 5000).next(999999, 5000);
        assertEquals(0, active.start);
        assertEquals(4999, active.end);
    }
}
