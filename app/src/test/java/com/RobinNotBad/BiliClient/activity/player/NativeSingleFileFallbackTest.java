package com.RobinNotBad.BiliClient.activity.player;

import org.junit.Test;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

public class NativeSingleFileFallbackTest {
    private static final String URL = "https://fixture.bilivideo.com/video.mp4?key=old";
    private static final String REFRESHED = "https://fixture.bilivideo.com/video.mp4?key=new";

    @Test public void onlyActualDirectSingleFileFailureBeforePrepareCanClaim() {
        NativeSingleFileFallback gate = new NativeSingleFileFallback();
        assertFalse(gate.claim(URL, false, false, true));
        assertFalse(gate.claim(URL, true, true, true));
        assertFalse(gate.claim(URL, true, false, false));
        assertTrue(gate.claim(URL, true, false, true));
        assertTrue(gate.consume(URL));
        assertFalse(gate.consume(URL));
        assertFalse(gate.claim(URL, true, false, true));
    }

    @Test public void automaticSourceRefreshCancelsPendingAttemptWithoutRearming() {
        NativeSingleFileFallback gate = new NativeSingleFileFallback();
        assertTrue(gate.claim(URL, true, false, true));
        gate.sourceChanged();
        assertFalse(gate.consume(URL));
        assertFalse(gate.claim(REFRESHED, true, false, true));
        gate.reset();
        assertTrue(gate.claim(REFRESHED, true, false, true));
        assertTrue(gate.consume(REFRESHED));
    }

    @Test public void attemptCannotMoveToAnotherAddress() {
        NativeSingleFileFallback gate = new NativeSingleFileFallback();
        assertTrue(gate.claim(URL, true, false, true));
        assertFalse(gate.consume(REFRESHED));
        assertFalse(gate.consume(URL));
    }

    @Test public void rejectUnsupportedAndCredentialBearingUrl() {
        NativeSingleFileFallback gate = new NativeSingleFileFallback();
        for (String invalid : new String[]{null, "file:///media.mp4", "https://user:pass@fixture.test/clip",
                "https://fixture.test/clip#fragment"}) {
            assertFalse(gate.claim(invalid, true, false, true));
        }
        assertTrue(gate.claim(URL, true, false, true));
    }
}
