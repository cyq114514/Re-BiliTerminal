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

    // 保留此开关和实现选择的显式保存值；更早的 player_dash 不迁移。
    public static final String DASH_KEY = "player_dash_manual_v2";
    public static final String DASH_ENGINE_KEY = "player_dash_core";
    public static final int DASH_ENGINE_INDEXED = 1;
    public static final int DASH_ENGINE_DEFAULT = DASH_ENGINE_INDEXED;

    public static boolean dashEnabled() {
        return supportsDash() && SharedPreferencesUtil.getBoolean(DASH_KEY, dashDefault());
    }

    public static boolean dashDefault() {
        return dashDefault(Build.VERSION.SDK_INT);
    }

    static boolean dashDefault(int sdk) {
        return false;
    }

    public static boolean useIndexedDash() {
        return dashEnabled() && SharedPreferencesUtil.getInt(DASH_ENGINE_KEY, DASH_ENGINE_DEFAULT) == DASH_ENGINE_INDEXED;
    }

    // 旧系统的单文件播放继续由 IJK 直连，DASH 失败后也能避开代理。
    public static boolean proxySingleFile() {
        return Build.VERSION.SDK_INT >= Build.VERSION_CODES.M;
    }

    /**
     * 短视频单文件是否走 OkHttp 本地代理。
     *
     * <p>与 {@link #proxySingleFile()} 不同：短视频的官方 CDN（upos-sz-*.bilivideo.com）
     * 在老系统（实测 Android 5.0 / API21）上由 IJK native 直连会全部 open 失败（-10000），
     * 而工程网络层本就为 minSdk19 做了 OkHttp + TLS 兼容（见 NetWorkUtil.setOkHttpSsl），
     * 代理链路在这些老设备上可用。因此短视频一律走代理，让 IJK 只连 127.0.0.1，
     * 由 OkHttp 承担 https 取流与跨 CDN 重试，绕开 native 栈对老设备 CDN 的不兼容。
     */
    public static boolean proxyForShorts() {
        return true;
    }

    /** Coordinate the first decoded audio/video samples after a video seek, not live/audio playback. */
    public static void configureVideoSeek(IjkMediaPlayer player) {
        player.setOption(IjkMediaPlayer.OPT_CATEGORY_PLAYER, "enable-accurate-seek", 1);
        // Do not use IJK's 5 s default: slow devices or distant keyframes must be allowed to recover.
        player.setOption(IjkMediaPlayer.OPT_CATEGORY_PLAYER, "accurate-seek-timeout", 750);
    }

    public static void loadLibraries() {
        IjkMediaPlayer.loadLibrariesOnce(null);
    }

    public static IjkMediaPlayer createPlayer() {
        return new IjkMediaPlayer();
    }
}
