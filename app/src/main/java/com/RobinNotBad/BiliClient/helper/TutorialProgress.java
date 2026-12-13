package com.RobinNotBad.BiliClient.helper;

/** Existing on-disk keys and monotonic tutorial completion, shared by both entry paths. */
public final class TutorialProgress {
    private TutorialProgress() {}

    public static String guideKey(String tag) {
        return "tutorial_ver_" + tag;
    }

    public static String hintKey(String pageName) {
        return "tutorial_pager_" + pageName;
    }

    public static int acknowledgedVersion(int saved, int shown) {
        return Math.max(saved, shown);
    }

}
