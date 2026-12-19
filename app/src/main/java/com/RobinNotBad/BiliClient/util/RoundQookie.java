package com.RobinNotBad.BiliClient.util;

import android.app.Activity;
import android.content.SharedPreferences;

import com.RobinNotBad.BiliClient.R;

/** 只在首次识别圆屏时给默认播放器选用 Qookie，手动关闭后不再接管。 */
public final class RoundQookie {
    private RoundQookie() {}

    static boolean enableIfNeeded(SharedPreferences prefs, ScreenProfile.Profile screen) {
        if (screen.mode == ScreenProfile.MODE_SQUARE || !(screen.deviceRound || screen.roundUi)) return false;
        // 显式关闭也会保留 false。播放器首次使用会把默认样式 0 写入，不能以该键存在判断手动选择。
        if (prefs.contains(SharedPreferencesUtil.PLAYER_QOOKIE_GLOBAL_ENABLE)) return false;
        try {
            if (prefs.contains(SharedPreferencesUtil.PLAYER_UI_STYLE)) {
                if (prefs.getInt(SharedPreferencesUtil.PLAYER_UI_STYLE, 0) != 0) return false;
            } else if (prefs.getBoolean(SharedPreferencesUtil.PLAYER_UI_LEGACY_CONTROL, false)) {
                return false;
            }
        } catch (ClassCastException malformed) {
            // Never assume a broken legacy preference means permission to switch styles.
            return false;
        }
        //圆屏首次识别：写播放器样式 qookie + 打开主题总许可。
        //写入总许可这个键本身也作为「用户已决策」哨兵，避免下次启动再次弹窗。
        prefs.edit()
                .putInt(SharedPreferencesUtil.PLAYER_UI_STYLE, 2)
                .putBoolean(SharedPreferencesUtil.PLAYER_QOOKIE_GLOBAL_ENABLE, true)
                .apply();
        return true;
    }

    /**
     * 只设置播放器控制栏样式（0=新版 / 1=旧版 / 2=qookie），不触碰主题总许可位。
     * 主题总许可由 qookie 主题设置页开关与圆屏首次识别各自负责；播放器样式页切换样式
     * 只影响播放器本身，避免把已开启的 qookie 菜单/私信/边距豁免连带关掉。
     */
    public static void setStyle(SharedPreferences prefs, int style) {
        prefs.edit().putInt(SharedPreferencesUtil.PLAYER_UI_STYLE, style).apply();
    }

    /** 总许可只影响本次布局，保留样式偏好供重新开启。 */
    public static int effectivePlayerStyle(SharedPreferences prefs, int style) {
        if (style != 2) return style;
        try {
            return prefs.getBoolean(SharedPreferencesUtil.PLAYER_QOOKIE_GLOBAL_ENABLE, false) ? 2 : 0;
        } catch (ClassCastException malformed) {
            return 0;
        }
    }

    public static void onRoundDetected(Activity activity) {
        if (activity.isFinishing() || activity.isDestroyed()) return;
        SharedPreferences prefs = SharedPreferencesUtil.getSharedPreferences();
        if (!enableIfNeeded(prefs, ScreenProfile.current(activity))) return;
        new AdaptiveDialog.Builder(activity)
                .setTitle(R.string.round_qookie_title)
                .setMessage(R.string.round_qookie_intro)
                .setPositiveButton("知道了", null)
                //「恢复默认」需同时清掉样式与主题总许可（setStyle 只管样式，不碰许可位）。
                .setNegativeButton("恢复默认", (dialog, which) -> prefs.edit()
                        .putInt(SharedPreferencesUtil.PLAYER_UI_STYLE, 0)
                        .putBoolean(SharedPreferencesUtil.PLAYER_QOOKIE_GLOBAL_ENABLE, false)
                        .apply())
                .show();
    }
}
