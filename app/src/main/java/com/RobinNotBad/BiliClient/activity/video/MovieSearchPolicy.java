package com.RobinNotBad.BiliClient.activity.video;

public final class MovieSearchPolicy {
    private MovieSearchPolicy() {}

    public static boolean isMovie(Integer seasonType, String fallbackLabel) {
        // Only use the fallback when the season type is absent, not when it is non-movie.
        return seasonType != null ? seasonType == 2 : "电影".equals(fallbackLabel);
    }
}
