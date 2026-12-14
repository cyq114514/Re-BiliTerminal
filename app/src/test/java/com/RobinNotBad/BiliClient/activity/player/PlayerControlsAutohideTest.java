package com.RobinNotBad.BiliClient.activity.player;

import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import org.junit.Test;

public class PlayerControlsAutohideTest {
    @Test public void keepControlsVisibleUntilEitherMoreMenuCloses() {
        assertFalse(PlayerActivity.shouldAutohideControls(false, true, false));
        assertFalse(PlayerActivity.shouldAutohideControls(false, false, true));
        assertFalse(PlayerActivity.shouldAutohideControls(false, true, true));
        assertTrue(PlayerActivity.shouldAutohideControls(false, false, false));
    }

    @Test public void hidingThePlayButtonIsOptionalAndNeverRemovesRetry() {
        assertFalse(PlayerActivity.shouldHidePlaybackButton(false, false, false));
        assertTrue(PlayerActivity.shouldHidePlaybackButton(true, false, false));
        assertFalse(PlayerActivity.shouldHidePlaybackButton(true, false, true));
        assertFalse(PlayerActivity.shouldHidePlaybackButton(true, true, false));
    }

    @Test public void doNotHidePlaybackErrorControls() {
        assertFalse(PlayerActivity.shouldAutohideControls(true, false, false));
    }
}
