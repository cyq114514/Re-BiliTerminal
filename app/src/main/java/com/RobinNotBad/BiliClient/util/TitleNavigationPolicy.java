package com.RobinNotBad.BiliClient.util;

/** Stored choice indices; unrecognized values keep the legacy title-bar behavior. */
public final class TitleNavigationPolicy {
    public static final int DETAILS_ONLY = 1;
    public static final int DETAILS_AND_BROWSE = 2;

    private TitleNavigationPolicy() {}

    public static boolean closesDetails(int mode) {
        return mode == DETAILS_ONLY || mode == DETAILS_AND_BROWSE;
    }

    public static boolean opensMenu(int mode) {
        return mode == DETAILS_AND_BROWSE;
    }
}
