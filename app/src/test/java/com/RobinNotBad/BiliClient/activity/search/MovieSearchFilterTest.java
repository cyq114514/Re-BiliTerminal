package com.RobinNotBad.BiliClient.activity.search;

import org.json.JSONArray;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.RobolectricTestRunner;

import static org.junit.Assert.assertEquals;

@RunWith(RobolectricTestRunner.class)
public class MovieSearchFilterTest {
    @Test
    public void acceptsOnlyMoviesAndPreservesTheirOrderAndIds() throws Exception {
        JSONArray mixed = new JSONArray("["
                + "{\"title\":\"剧集\",\"season_type\":5,\"season_type_name\":\"电影\"},"
                + "{\"title\":\"影片\",\"season_type\":2,\"media_id\":23},"
                + "{\"title\":\"纪录片\",\"season_type_name\":\"纪录片\"},"
                + "{\"title\":\"老电影\",\"season_type_name\":\"电影\",\"media_id\":45},"
                + "{\"title\":null,\"season_type\":2},null]");
        JSONArray movies = SearchMovieFragment.onlyMovies(mixed);
        assertEquals(2, movies.length());
        assertEquals(23, movies.getJSONObject(0).getInt("media_id"));
        assertEquals(45, movies.getJSONObject(1).getInt("media_id"));
        assertEquals(0, SearchMovieFragment.onlyMovies(new JSONArray()).length());
    }
}
