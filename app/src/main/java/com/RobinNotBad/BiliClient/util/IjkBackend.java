package com.RobinNotBad.BiliClient.util;

import android.os.Build;

import tv.danmaku.ijk.media.player.IjkMediaPlayer;

/** Video, shorts and audio all load the same packaged IJK native libraries. */
public final class IjkBackend {
    private IjkBackend() {}

    public static boolean supportsDash() {
        return supportsDash(Build.VERSION.SDK_INT);
    }

    static boolean supportsDash(int sdk) {
        // Keep the single-file request path on KitKat/Lollipop.
        return sdk >= Build.VERSION_CODES.M;
    }

    public static void loadLibraries() {
        IjkMediaPlayer.loadLibrariesOnce(null);
    }

    public static IjkMediaPlayer createPlayer() {
        return new IjkMediaPlayer();
    }
}
