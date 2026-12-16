package com.RobinNotBad.BiliClient.activity.video.shortvideo;

import com.RobinNotBad.BiliClient.model.ShortVideoItem;
import com.RobinNotBad.BiliClient.model.VideoCard;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

/** 首页推荐接入短视频：沿用调用方的推荐源/屏蔽设置，不另维护一套网络接口。 */
final class ShortVideoRecommendFeed {
    private static final int MAX_EMPTY_PAGES = 3;

    interface PageFetcher {
        void fetch(List<VideoCard> cards, int page) throws Exception;
    }

    private final PageFetcher fetcher;
    private final Set<Long> seen = new HashSet<>();
    private int nextPage = 1;

    ShortVideoRecommendFeed(PageFetcher fetcher) {
        this.fetcher = fetcher;
    }

    /** 单个会话的后台分页；请求失败保留页号，合法空页和去重空页继续向下翻。 */
    synchronized List<ShortVideoItem> fetchPage() throws Exception {
        List<ShortVideoItem> result = new ArrayList<>();
        for (int i = 0; i < MAX_EMPTY_PAGES && result.isEmpty(); i++) {
            List<VideoCard> cards = new ArrayList<>();
            fetcher.fetch(cards, nextPage);
            nextPage++;
            for (VideoCard card : cards) {
                if (card == null || !"video".equals(card.type) || card.aid <= 0 || !seen.add(card.aid)) continue;
                ShortVideoItem item = new ShortVideoItem();
                item.aid = card.aid;
                item.cid = card.cid;
                item.bvid = safe(card.bvid);
                item.title = safe(card.title);
                item.cover = safe(card.cover);
                item.authorName = safe(card.upName);
                item.authorMid = card.upMid;
                item.viewCount = safe(card.view);
                item.duration = card.duration;
                result.add(item);
            }
        }
        return result;
    }

    private static String safe(String value) {
        return value == null ? "" : value;
    }
}
