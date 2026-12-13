package com.RobinNotBad.BiliClient.activity.video;

import com.RobinNotBad.BiliClient.model.PlayerData;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.RobolectricTestRunner;
import static org.junit.Assert.*;

@RunWith(RobolectricTestRunner.class)
public class PlaybackRequestTest {
    @Test public void lateVideoResultCannotChangeNewQualityOrProgress() {
        PlayerData original = new PlayerData();
        original.requestedQn = 80;
        original.actualQn = original.qn = 64;
        original.forceProgressMs = 4321;
        PlayerData late = JumpToPlayerActivity.copyForRequest(original);
        PlayerData current = JumpToPlayerActivity.copyForRequest(original);
        assertEquals(80, current.requestedQn);
        current.actualQn = current.qn = 80;
        late.actualQn = late.qn = 16;
        late.forceProgressMs = 0;
        assertEquals(80, current.actualQn);
        assertEquals(4321, current.forceProgressMs);
        assertEquals(64, original.actualQn);
    }

    @Test public void currentQueuedVideoKeepsItsOwnPartAndSeekWhenLookupIsRetried() {
        long[] queue = new long[]{42, 13, 14};
        PlayerData currentPart = new PlayerData();
        currentPart.aid = 42;
        currentPart.cid = 108;
        currentPart.currentPageIndex = 1;
        currentPart.progress = 12000;
        currentPart.forceProgressMs = 15678;

        PlayerData request = JumpToPlayerActivity.copyForRequest(currentPart);
        assertEquals(42, request.aid);
        assertEquals(108, request.cid);
        assertEquals(1, request.currentPageIndex);
        assertEquals(12000, request.progress);
        assertEquals(15678, request.forceProgressMs);
        // Merely preserving or returning playback progress does not signal natural completion.
        assertEquals(0, WatchLaterQueue.nextAfterPlayerResult(queue, request.aid, true, false, true));
    }

    @Test public void lateResponseCannotOverwriteNewEpisodeRequest() {
        PlayerData original = new PlayerData(PlayerData.TYPE_BANGUMI);
        original.epid = 18;
        original.cid = 567;
        original.progress = 12345;
        original.qn = 64;
        original.muteOnStart = true;
        PlayerData late = JumpToPlayerActivity.copyForRequest(original);
        PlayerData current = JumpToPlayerActivity.copyForRequest(original);
        late.videoUrls.add("expired");
        late.progress = 0;
        assertTrue(current.videoUrls.isEmpty());
        assertTrue(current.isBangumi());
        assertEquals(18, current.epid);
        assertEquals(567, current.cid);
        assertEquals(12345, current.progress);
        assertEquals(64, current.qn);
        assertTrue(current.muteOnStart);
    }
}
