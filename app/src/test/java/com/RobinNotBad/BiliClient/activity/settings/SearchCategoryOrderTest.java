package com.RobinNotBad.BiliClient.activity.settings;

import org.junit.Test;

import java.util.Arrays;

import static org.junit.Assert.assertEquals;

public class SearchCategoryOrderTest {
    @Test
    public void defaultOrderPlacesMovieAfterBangumi() {
        assertEquals(Arrays.asList("video", "bangumi", "movie", "article", "user", "live"),
                SearchSortActivity.parseOrder(""));
    }

    @Test
    public void oldOrderGetsMovieAfterBangumiWithoutReorderingOtherTabs() {
        assertEquals(Arrays.asList("video", "live", "user", "bangumi", "movie", "article"),
                SearchSortActivity.parseOrder("live;user;invalid;bangumi;video;article;user"));
    }

    @Test
    public void explicitNewOrderStillWorks() {
        assertEquals(Arrays.asList("video", "movie", "live", "bangumi", "article", "user"),
                SearchSortActivity.parseOrder("movie;live;bangumi;article;user"));
    }
}
