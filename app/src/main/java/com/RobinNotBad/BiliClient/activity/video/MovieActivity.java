package com.RobinNotBad.BiliClient.activity.video;

import com.RobinNotBad.BiliClient.api.BangumiIndexApi;

/** Optional movie menu entry; uses the same watch layouts as the Bangumi directory. */
public final class MovieActivity extends BangumiActivity {
    @Override
    protected int seasonType() {
        return BangumiIndexApi.SEASON_MOVIE;
    }
}
