package com.RobinNotBad.BiliClient.activity.video;

import com.RobinNotBad.BiliClient.model.PlayerData;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.RobolectricTestRunner;
import static org.junit.Assert.*;

@RunWith(RobolectricTestRunner.class)
public class PlaybackRequestTest {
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
