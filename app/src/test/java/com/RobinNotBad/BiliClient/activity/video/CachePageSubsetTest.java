package com.RobinNotBad.BiliClient.activity.video;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertTrue;

import java.util.Arrays;
import org.junit.Test;

public class CachePageSubsetTest {
    @Test public void onlySelectedCidsSurviveInServerOrderWithMatchingTitles() {
        CachePageSubset s = CachePageSubset.select(Arrays.asList("A", "B", "C", "D"),
                Arrays.asList(11L, 22L, 33L, 44L), new long[]{44, 22});
        assertEquals(Arrays.asList(22L, 44L), s.cids);
        assertEquals(Arrays.asList("B", "D"), s.titles);
        assertEquals(1, s.firstPage);
    }

    @Test public void cidsSurviveReorderedPagesAndDuplicateSelectionsAreRemoved() {
        CachePageSubset s = CachePageSubset.select(Arrays.asList("C", "A", "C second", "B"),
                Arrays.asList(33L, 11L, 33L, 22L), new long[]{22, 33, 33, 999});
        assertEquals(Arrays.asList(33L, 22L), s.cids);
        assertEquals(Arrays.asList("C", "B"), s.titles);
        assertEquals(0, s.firstPage);
    }

    @Test public void missingAndInvalidCidsNeverFallBackToAll() {
        CachePageSubset s = CachePageSubset.select(Arrays.asList("A"),
                Arrays.asList(11L, 22L), new long[]{22, 999, -1, 0});
        assertTrue(s.cids.isEmpty());
        assertEquals(-1, s.firstPage);
        assertEquals(-1, CachePageSubset.firstPage(Arrays.asList("A"), Arrays.asList(11L), new long[0]));
    }

    @Test public void missingTitleDoesNotShiftTheOtherMediaId() {
        CachePageSubset s = CachePageSubset.select(Arrays.asList(null, "B"),
                Arrays.asList(11L, 22L), new long[]{11, 22});
        assertEquals(Arrays.asList(22L), s.cids);
        assertEquals(Arrays.asList("B"), s.titles);
    }
}
