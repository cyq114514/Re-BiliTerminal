package com.RobinNotBad.BiliClient.activity.player;

import org.junit.Test;
import static org.junit.Assert.*;

public class PlaybackSeekGuardTest {
    @Test public void staleGraceCannotClearNewSeek() {
        PlaybackSeekGuard guard = new PlaybackSeekGuard();
        long first = guard.beginGrace();
        long latest = guard.beginGrace();
        guard.finishGrace(first);
        assertTrue(guard.isSeeking());
        guard.finishGrace(latest);
        assertTrue(guard.isSettled(latest));
        assertFalse(guard.isSettled(first));
    }

    @Test public void dragAndPlayerReplacementInvalidateOldWork() {
        PlaybackSeekGuard guard = new PlaybackSeekGuard();
        long first = guard.beginGrace();
        guard.beginDrag();
        guard.finishGrace(first);
        assertTrue(guard.isSeeking());
        long overlapping = guard.beginGrace();
        guard.finishGrace(overlapping);
        assertTrue(guard.isSeeking());
        guard.endDrag();
        assertTrue(guard.isSettled(overlapping));
        guard.reset();
        long nextPlayer = guard.beginGrace();
        guard.finishGrace(overlapping);
        assertTrue(guard.isSeeking());
        guard.finishGrace(nextPlayer);
        assertFalse(guard.isSeeking());
    }

    @Test public void backwardLandingAloneDoesNotDismissOverlayButPlaybackDoes() {
        PlaybackSeekGuard guard = new PlaybackSeekGuard();
        long old = guard.generation();
        assertFalse(guard.hasPlaybackProgress(old, 60_000, 0, 1));
        long back = guard.beginGrace();
        assertFalse(guard.hasPlaybackProgress(back, 10_000, 1100, 1));
        guard.finishGrace(back);
        assertFalse(guard.hasPlaybackProgress(old, 60_500, 1201, 1));
        assertFalse(guard.hasPlaybackProgress(back, 10_000, 1202, 1));
        assertFalse(guard.hasPlaybackProgress(back, 10_250, 1452, 1));
        assertTrue(guard.hasPlaybackProgress(back, 10_500, 1702, 1));
    }

    @Test public void bufferingRestartAndDiscontinuityNeverCountAsPlayback() {
        PlaybackSeekGuard guard = new PlaybackSeekGuard();
        long token = guard.generation();
        assertFalse(guard.hasPlaybackProgress(token, 10_000, 0, 1));
        assertFalse(guard.hasPlaybackProgress(token, 50_000, 250, 1));
        assertFalse(guard.hasPlaybackProgress(token, 50_250, 500, 1));
        assertTrue(guard.hasPlaybackProgress(token, 50_500, 750, 1));
        guard.resetBufferProgress();
        assertFalse(guard.hasPlaybackProgress(token, 51_000, 1250, 1));
        assertFalse(guard.hasPlaybackProgress(token, 51_500, 4000, 1));
        assertFalse(guard.hasPlaybackProgress(token, 51_500, 4250, 1));
        assertTrue(guard.hasPlaybackProgress(token, 52_000, 4500, 2));
    }
}
