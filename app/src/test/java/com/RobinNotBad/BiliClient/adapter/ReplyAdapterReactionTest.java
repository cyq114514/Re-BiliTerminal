package com.RobinNotBad.BiliClient.adapter;

import static com.RobinNotBad.BiliClient.model.ReplyReaction.*;
import static org.junit.Assert.*;

import androidx.recyclerview.widget.RecyclerView;
import com.RobinNotBad.BiliClient.model.Reply;
import com.RobinNotBad.BiliClient.model.ReplyReaction;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.RobolectricTestRunner;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;

@RunWith(RobolectricTestRunner.class)
public class ReplyAdapterReactionTest {
    private static final long ID = 42L;
    private final ArrayList<Reply> rows = new ArrayList<>();
    private final ArrayList<Integer> changes = new ArrayList<>();
    private final ReplyAdapter adapter = new ReplyAdapter(null, rows, 1L, 0L, 1, 0, 0L);

    public ReplyAdapterReactionTest() {
        adapter.registerAdapterDataObserver(new RecyclerView.AdapterDataObserver() {
            @Override
            public void onItemRangeChanged(int positionStart, int itemCount) {
                assertEquals(1, itemCount);
                changes.add(positionStart);
            }
        });
    }

    @Test public void successUpdatesRefreshedRowAtItsNewPosition() {
        Reply old = row(ID, LIKE, 5);
        rows.add(old);
        Reply refreshed = row(ID, LIKE, 11);
        rows.clear();
        rows.add(row(ID + 1, NONE, 3));
        rows.add(refreshed);
        adapter.onReactionResult(old.rpid, DISLIKE, 1, true, true);
        assertEquals(Collections.singletonList(2), changes);
        assertState(refreshed, DISLIKE, 10);
        assertState(old, LIKE, 5);
    }

    @Test public void refreshAlreadyIncludesActionSoCountDoesNotChangeAgain() {
        Reply refreshed = row(ID, LIKE, 12);
        rows.add(refreshed);
        adapter.onReactionResult(ID, LIKE, 1, true, true);
        adapter.onReactionResult(ID, DISLIKE, 0, true, true);
        assertEquals(Arrays.asList(1, 1), changes);
        assertState(refreshed, LIKE, 12);
    }

    @Test public void cancellationClearsRefreshedDislike() {
        Reply refreshed = row(ID, DISLIKE, 5);
        rows.add(refreshed);
        adapter.onReactionResult(ID, DISLIKE, 0, true, true);
        assertEquals(Collections.singletonList(1), changes);
        assertState(refreshed, NONE, 5);
    }

    @Test public void failedRequestRebindsWithoutChangingReaction() {
        Reply refreshed = row(ID, DISLIKE, 7);
        rows.add(refreshed);
        adapter.onReactionResult(ID, LIKE, 1, false, true);
        assertEquals(Collections.singletonList(1), changes);
        assertState(refreshed, DISLIKE, 7);
    }

    @Test public void switchedAccountRebindsDetailRootWithoutApplyingPreviousVote() {
        adapter.isDetail = true;
        Reply refreshed = row(ID, NONE, 7);
        rows.add(refreshed);
        adapter.onReactionResult(ID, LIKE, 1, true, false);
        assertEquals(Collections.singletonList(0), changes);
        assertState(refreshed, NONE, 7);
    }

    @Test public void removedTargetDoesNotTouchAnotherComment() {
        Reply another = row(ID + 1, LIKE, 7);
        rows.add(another);
        adapter.onReactionResult(ID, DISLIKE, 1, true, true);
        assertTrue(changes.isEmpty());
        assertState(another, LIKE, 7);
    }

    private static Reply row(long id, ReplyReaction reaction, int likeCount) {
        Reply reply = new Reply();
        reply.rpid = id;
        reply.liked = reaction == LIKE;
        reply.disliked = reaction == DISLIKE;
        reply.likeCount = likeCount;
        return reply;
    }

    private static void assertState(Reply reply, ReplyReaction expected, int likes) {
        assertEquals(expected == LIKE, reply.liked);
        assertEquals(expected == DISLIKE, reply.disliked);
        assertEquals(likes, reply.likeCount);
    }
}
