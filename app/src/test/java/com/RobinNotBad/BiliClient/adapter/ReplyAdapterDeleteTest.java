package com.RobinNotBad.BiliClient.adapter;

import static org.junit.Assert.assertEquals;

import androidx.recyclerview.widget.RecyclerView;

import com.RobinNotBad.BiliClient.model.Reply;

import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.RobolectricTestRunner;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.List;

@RunWith(RobolectricTestRunner.class)
public class ReplyAdapterDeleteTest {
    @Test
    public void completedDeletionsUseCurrentPositionsAndIgnoreAlreadyRemovedItems() {
        Reply first = new Reply();
        first.rpid = 10L;
        Reply second = new Reply();
        second.rpid = 20L;
        Reply remaining = new Reply();
        remaining.rpid = 30L;
        ArrayList<Reply> replies = new ArrayList<>(Arrays.asList(first, second, remaining));
        ReplyAdapter adapter = new ReplyAdapter(null, replies, 1L, 0L, 1, 0, 0L);
        List<Integer> removedPositions = new ArrayList<>();
        adapter.registerAdapterDataObserver(new RecyclerView.AdapterDataObserver() {
            @Override
            public void onItemRangeRemoved(int positionStart, int itemCount) {
                assertEquals(1, itemCount);
                removedPositions.add(positionStart);
            }
        });

        adapter.removeDeletedReply(first.rpid);
        adapter.removeDeletedReply(second.rpid);
        adapter.removeDeletedReply(second.rpid);

        assertEquals(Collections.singletonList(remaining), replies);
        assertEquals(Arrays.asList(1, 1), removedPositions);
    }
}
