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
        return sdk >= Build.VERSION_CODES.KITKAT;
    }

    public static final String DASH_KEY = "player_dash";

    public static boolean dashEnabled() {
        return supportsDash() && SharedPreferencesUtil.getBoolean(DASH_KEY, dashDefault());
    }

    public static boolean dashDefault() {
        return dashDefault(Build.VERSION.SDK_INT);
    }

    static boolean dashDefault(int sdk) {
        return sdk >= Build.VERSION_CODES.M;
    }

    // 旧系统的单文件播放继续由 IJK 直连，DASH 失败后也能避开代理。
    public static boolean proxySingleFile() {
        return Build.VERSION.SDK_INT >= Build.VERSION_CODES.M;
    }

    public static void loadLibraries() {
        IjkMediaPlayer.loadLibrariesOnce(null);
    }

    public static IjkMediaPlayer createPlayer() {
        return new IjkMediaPlayer();
    }
}
