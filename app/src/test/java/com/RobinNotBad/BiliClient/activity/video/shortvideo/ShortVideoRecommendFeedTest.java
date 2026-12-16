package com.RobinNotBad.BiliClient.activity.video.shortvideo;

import com.RobinNotBad.BiliClient.model.ShortVideoItem;
import com.RobinNotBad.BiliClient.model.VideoCard;

import org.junit.Test;

import java.io.IOException;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.concurrent.atomic.AtomicBoolean;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertTrue;
import static org.junit.Assert.fail;

public class ShortVideoRecommendFeedTest {

    @Test public void usesNormalVideosOnlyAndPreservesPlaybackIdentity() throws Exception {
        ShortVideoRecommendFeed session = new ShortVideoRecommendFeed((cards, page) -> {
            VideoCard post = card(17, "video");
            post.cid = 991;
            post.upMid = 8;
            post.upName = "author";
            post.bvid = "BV-example";
            post.duration = 110;
            cards.addAll(Arrays.asList(null, card(0, "video"), card(17, "media_bangumi"),
                    post, card(17, "video"), card(19, "video")));
        });
        List<ShortVideoItem> items = session.fetchPage();
        assertEquals(2, items.size());
        ShortVideoItem item = items.get(0);
        assertEquals(17, item.aid);
        assertEquals(991, item.cid);
        assertEquals("BV-example", item.bvid);
        assertEquals(8, item.authorMid);
        assertEquals(110, item.duration);
        assertEquals(19, items.get(1).aid);
        assertEquals("", items.get(1).authorName);
    }

    @Test public void skipsFilteredAndRepeatedPagesWithBoundedWork() throws Exception {
        List<Integer> visited = new ArrayList<>();
        ShortVideoRecommendFeed session = new ShortVideoRecommendFeed((cards, page) -> {
            visited.add(page);
            if (page == 1 || page == 3) cards.add(card(12, "video"));
            if (page == 7) cards.add(card(13, "video"));
        });
        assertEquals(12, session.fetchPage().get(0).aid);
        assertTrue(session.fetchPage().isEmpty());
        assertEquals(Arrays.asList(1, 2, 3, 4), visited);
        assertEquals(13, session.fetchPage().get(0).aid);
        assertEquals(Arrays.asList(1, 2, 3, 4, 5, 6, 7), visited);
    }

    @Test public void retriesFailedPageAndDoesNotReuseAnotherSession() throws Exception {
        List<Integer> visited = new ArrayList<>();
        AtomicBoolean failOnce = new AtomicBoolean(true);
        ShortVideoRecommendFeed.PageFetcher fetcher = (cards, page) -> {
            visited.add(page);
            if (failOnce.getAndSet(false)) throw new IOException("offline");
            cards.add(card(7, "video"));
        };
        ShortVideoRecommendFeed first = new ShortVideoRecommendFeed(fetcher);
        try {
            first.fetchPage();
            fail("请求失败不应伪装为空列表");
        } catch (IOException expected) {
            assertEquals("offline", expected.getMessage());
        }
        assertEquals(7, first.fetchPage().get(0).aid);
        assertEquals(7, new ShortVideoRecommendFeed(fetcher).fetchPage().get(0).aid);
        assertEquals(Arrays.asList(1, 1, 1), visited);
    }

    private static VideoCard card(long aid, String type) {
        VideoCard card = new VideoCard();
        card.aid = aid;
        card.type = type;
        return card;
    }
}
