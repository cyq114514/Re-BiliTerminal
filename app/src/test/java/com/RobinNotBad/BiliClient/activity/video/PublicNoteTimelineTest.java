package com.RobinNotBad.BiliClient.activity.video;

import android.content.Intent;
import com.RobinNotBad.BiliClient.model.VideoInfo;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.annotation.Config;
import java.util.Arrays;
import static org.junit.Assert.*;

@RunWith(RobolectricTestRunner.class)
@Config(sdk = 33)
public class PublicNoteTimelineTest {
    @Test public void keepsOnlyLocalPlaybackMappingForTheSameVideo() {
        VideoInfo input = new VideoInfo();
        input.aid = 42;
        input.title = "投稿";
        input.cids.addAll(Arrays.asList(10L, 11L));
        input.pagenames.addAll(Arrays.asList("第一P", "第二P"));
        Intent intent = new Intent();
        PublicNoteTimeline.put(intent, input);
        VideoInfo view = PublicNoteTimeline.read(intent, 42);
        assertNotNull(view);
        assertEquals(42, view.aid);
        assertEquals(Arrays.asList(10L, 11L), view.cids);
        assertEquals(Arrays.asList("第一P", "第二P"), view.pagenames);
        assertNull(PublicNoteTimeline.read(intent, 0));
    }

    @Test public void refusesIncompletePartMetadataInsteadOfGuessing() {
        VideoInfo input = new VideoInfo();
        input.cids.add(10L);
        Intent intent = new Intent();
        PublicNoteTimeline.put(intent, input);
        assertNull(PublicNoteTimeline.read(intent, 42));
    }
}
