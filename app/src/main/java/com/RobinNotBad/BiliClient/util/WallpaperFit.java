package com.RobinNotBad.BiliClient.util;

/** Stable preference indexes. Unknown values keep the original fill-and-crop behavior. */
public enum WallpaperFit {
    COVER(0), CONTAIN(1);

    public final int id;

    WallpaperFit(int id) {
        this.id = id;
    }

    public static WallpaperFit fromId(int id) {
        return id == CONTAIN.id ? CONTAIN : COVER;
    }
}
