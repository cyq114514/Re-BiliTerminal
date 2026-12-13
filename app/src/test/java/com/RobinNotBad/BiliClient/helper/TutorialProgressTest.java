package com.RobinNotBad.BiliClient.helper;

import org.junit.Test;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNotEquals;

public class TutorialProgressTest {
    @Test public void existingGuideAndSwipeHintKeysStayCompatible() {
        assertEquals("tutorial_ver_video", TutorialProgress.guideKey("video"));
        assertEquals("tutorial_ver_dynamic", TutorialProgress.guideKey("dynamic"));
        assertEquals("tutorial_pager_VideoInfoActivity", TutorialProgress.hintKey("VideoInfoActivity"));
        assertNotEquals(TutorialProgress.guideKey("video"), TutorialProgress.hintKey("VideoInfoActivity"));
    }

    @Test public void acknowledgingOlderQueuedChapterCannotRollBackProgress() {
        assertEquals(2, TutorialProgress.acknowledgedVersion(2, 1));
        assertEquals(3, TutorialProgress.acknowledgedVersion(3, 3));
    }

    @Test public void newOrResetProgressCanAdvance() {
        assertEquals(1, TutorialProgress.acknowledgedVersion(-1, 1));
        assertEquals(2, TutorialProgress.acknowledgedVersion(1, 2));
    }
}
