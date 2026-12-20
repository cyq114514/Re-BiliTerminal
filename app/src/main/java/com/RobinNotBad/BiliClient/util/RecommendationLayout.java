package com.RobinNotBad.BiliClient.util;

/** Independent presentation preference for the home recommendation feed. */
public final class RecommendationLayout {
    public static final String KEY = "recommend_card_layout";
    public static final int FOLLOW = 0, LARGE = 1, TWO_COLUMNS = 2;

    private RecommendationLayout() {}

    public static int current() {
        return SharedPreferencesUtil.getInt(KEY, FOLLOW);
    }
}
