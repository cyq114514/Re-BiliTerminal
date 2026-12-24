package com.RobinNotBad.BiliClient.activity.video.shortvideo;

import org.junit.Test;
import static org.junit.Assert.*;

public class LocalPlaybackPositionTest {
    @Test public void retirementDuringAsyncSeekKeepsRequestedPositionNotZero() {
        LocalPlaybackPosition state = new LocalPlaybackPosition();
        state.observe(4200);
        state.seekRequested(10500);
        state.retire(0);
        assertEquals(10500, state.resumeMs());
        state.seekRequested(state.resumeMs());
        state.seekReported(0);
        assertEquals(10500, state.displayPosition(0));
        state.retire(0);
        assertEquals(10500, state.resumeMs());
    }

    @Test public void staleSeekCompletionCannotEraseNewerTargetAndSettledClockIsSaved() {
        LocalPlaybackPosition state = new LocalPlaybackPosition();
        state.seekRequested(3000);
        state.seekRequested(14000);
        state.seekReported(3000);
        state.observe(3500);
        assertEquals(14000, state.displayPosition(3500));
        state.seekReported(13750);
        state.observe(14900);
        state.retire(15100);
        assertEquals(15100, state.resumeMs());
        state.newClip();
        assertEquals(0, state.resumeMs());
    }

    @Test public void retiredPreparationNeverOverwritesSavedPosition() {
        LocalPlaybackPosition state = new LocalPlaybackPosition();
        state.observe(7000);
        state.retire(-1);
        assertEquals(7000, state.resumeMs());
        state.seekRequested(7000);
        state.retire(-1);
        assertEquals(7000, state.resumeMs());
    }
}
