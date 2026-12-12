package com.RobinNotBad.BiliClient.util;

import android.os.Build;

import com.RobinNotBad.BiliClient.BuildConfig;

import tv.danmaku.ijk.media.player.IjkLibLoader;
import tv.danmaku.ijk.media.player.IjkMediaPlayer;

/**
 * The first IJK user selects one native set for this process. Video, shorts and audio
 * must use the same factory because IjkMediaPlayer initializes JNI only once.
 */
public final class IjkBackend {
    private static final IjkLibLoader DASH_LIBRARIES = name -> {
        switch (name) {
            case "ijkffmpeg": System.loadLibrary("rbdffmpeg"); break;
            case "ijksdl": System.loadLibrary("rbdsdl"); break;
            case "ijkplayer": System.loadLibrary("rbdplayer"); break;
            default: throw new UnsatisfiedLinkError("Unexpected IJK library: " + name);
        }
    };

    private IjkBackend() {}

    public static boolean supportsDash() {
        return supportsDash(BuildConfig.IJK_DASH,
                BuildConfig.IJK_DASH_DUAL || BuildConfig.IJK_API19_CANDIDATE, Build.VERSION.SDK_INT);
    }

    static boolean supportsDash(boolean enabled, boolean requiresModernDash, int sdk) {
        // Keep the single-file request path on KitKat/Lollipop while verifying DASH on newer devices.
        return enabled && (!requiresModernDash || sdk >= Build.VERSION_CODES.M);
    }

    private static IjkLibLoader loader() {
        return BuildConfig.IJK_DASH_DUAL && supportsDash() ? DASH_LIBRARIES : null;
    }

    public static void loadLibraries() {
        IjkMediaPlayer.loadLibrariesOnce(loader());
    }

    public static IjkMediaPlayer createPlayer() {
        IjkLibLoader choice = loader();
        return choice == null ? new IjkMediaPlayer() : new IjkMediaPlayer(choice);
    }
}
