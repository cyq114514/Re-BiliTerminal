package com.RobinNotBad.BiliClient.model;

import org.junit.Test;
import static com.RobinNotBad.BiliClient.model.ReplyReaction.*;
import static org.junit.Assert.*;

public class ReplyReactionTest {
    @Test public void decodesServerReactionAndHandlesUnknown() {
        assertEquals(NONE, ReplyReaction.fromServerAction(0));
        assertEquals(LIKE, ReplyReaction.fromServerAction(1));
        assertEquals(DISLIKE, ReplyReaction.fromServerAction(2));
        assertEquals(NONE, ReplyReaction.fromServerAction(99));
    }

    @Test public void addsAndCancelsDislikeWithoutChangingLikeCount() {
        assertEquals(1, NONE.actionFor(DISLIKE));
        assertEquals(DISLIKE, NONE.afterSuccess(DISLIKE, 1));
        assertEquals(0, DISLIKE.actionFor(DISLIKE));
        assertEquals(NONE, DISLIKE.afterSuccess(DISLIKE, 0));
        assertEquals(12, NONE.likeCountAfter(DISLIKE, 12));
        assertEquals(12, DISLIKE.likeCountAfter(NONE, 12));
    }

    @Test public void switchesBetweenLikeAndDislikeAndAdjustsOnlyLikeCount() {
        assertEquals(1, LIKE.actionFor(DISLIKE));
        assertEquals(DISLIKE, LIKE.afterSuccess(DISLIKE, 1));
        assertEquals(11, LIKE.likeCountAfter(DISLIKE, 12));
        assertEquals(1, DISLIKE.actionFor(LIKE));
        assertEquals(LIKE, DISLIKE.afterSuccess(LIKE, 1));
        assertEquals(13, DISLIKE.likeCountAfter(LIKE, 12));
    }

    @Test public void honorsOriginalLikeAndCancelAndClampsCounter() {
        assertEquals(0, LIKE.actionFor(LIKE));
        assertEquals(NONE, LIKE.afterSuccess(LIKE, 0));
        assertEquals(0, LIKE.likeCountAfter(NONE, 0));
        assertEquals(Integer.MAX_VALUE, NONE.likeCountAfter(LIKE, Integer.MAX_VALUE));
        assertEquals("/x/v2/reply/action", LIKE.endpointPath());
        assertEquals("/x/v2/reply/hate", DISLIKE.endpointPath());
    }
}
