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
        int style = prefs.getInt(SharedPreferencesUtil.PLAYER_UI_STYLE,
                prefs.getBoolean(SharedPreferencesUtil.PLAYER_UI_LEGACY_CONTROL, false) ? 1 : 0);
        if (style != 0) return false;
        setStyle(prefs, 2);
        return true;
    }

    public static void setStyle(SharedPreferences prefs, int style) {
        android.content.SharedPreferences.Editor editor = prefs.edit()
                .putInt(SharedPreferencesUtil.PLAYER_UI_STYLE, style)
                .putBoolean(SharedPreferencesUtil.PLAYER_QOOKIE_GLOBAL_ENABLE, style == 2);
        if (style == 2) {
            //开启 qookie 主题时给 qookie 菜单样式与私信样式补默认值（两者原本各自默认关），
            //否则开了主题却仍是原版菜单/私信，观感割裂。只在用户从未设置过时补默认，
            //显式关掉过的选择保持关闭，避免每次切主题都覆盖用户决定。
            if (!prefs.contains(SharedPreferencesUtil.QOOKIE_MENU_ENABLE)) {
                editor.putBoolean(SharedPreferencesUtil.QOOKIE_MENU_ENABLE, true);
            }
            if (!prefs.contains(SharedPreferencesUtil.QOOKIE_PM_COMPOSE_ENABLE)) {
                editor.putBoolean(SharedPreferencesUtil.QOOKIE_PM_COMPOSE_ENABLE, true);
            }
        }
        editor.apply();
    }

    public static void onRoundDetected(Activity activity) {
        if (activity.isFinishing() || activity.isDestroyed()) return;
        SharedPreferences prefs = SharedPreferencesUtil.getSharedPreferences();
        if (!enableIfNeeded(prefs, ScreenProfile.current(activity))) return;
        new AdaptiveDialog.Builder(activity)
                .setTitle(R.string.round_qookie_title)
                .setMessage(R.string.round_qookie_intro)
                .setPositiveButton("知道了", null)
                .setNegativeButton("恢复默认", (dialog, which) -> setStyle(prefs, 0))
                .show();
    }
}
