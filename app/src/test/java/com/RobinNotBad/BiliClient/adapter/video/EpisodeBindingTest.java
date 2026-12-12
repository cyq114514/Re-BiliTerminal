package com.RobinNotBad.BiliClient.adapter.video;

import com.RobinNotBad.BiliClient.model.Bangumi;
import org.junit.Test;
import java.util.Arrays;
import java.util.Collections;
import static org.junit.Assert.*;

public class EpisodeBindingTest {
    @Test public void reorderingKeepsClickOnBoundEpisodeAtItsNewPosition() {
        Bangumi.Episode shown = new Bangumi.Episode();
        Bangumi.Episode other = new Bangumi.Episode();
        assertTrue(EpisodeCardAdapter.matchesBinding(Arrays.asList(other, shown), 1, shown));
        assertFalse(EpisodeCardAdapter.matchesBinding(Arrays.asList(other, shown), 0, shown));
    }

    @Test public void recycledOrReplacedCardIsIgnored() {
        Bangumi.Episode shown = new Bangumi.Episode();
        assertFalse(EpisodeCardAdapter.matchesBinding(Collections.singletonList(shown), -1, shown));
        assertFalse(EpisodeCardAdapter.matchesBinding(Collections.emptyList(), 0, shown));
        assertFalse(EpisodeCardAdapter.matchesBinding(Collections.singletonList(new Bangumi.Episode()), 0, shown));
    }
}
