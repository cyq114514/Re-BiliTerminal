package com.RobinNotBad.BiliClient.util;

import android.app.Activity;
import android.content.SharedPreferences;

import com.RobinNotBad.BiliClient.R;

/**
 * 圆屏设备「是否启用 qookie 主题」的首次询问。
 *
 * <p>触发条件：被识别为圆屏（设备圆屏，或用户打开了「圆屏适配」）、qookie 主题尚未启用，
 * 且还没问过。问一次即写 {@link SharedPreferencesUtil#QOOKIE_ROUND_PROMPT_SHOWN}，之后不再打扰。
 *
 * <p>此前这里是「检测到圆屏就把播放器样式直接改成 qookie，再弹窗告知」，等于替用户做了选择；
 * 现在改成先问，点「启用」才写 {@link SharedPreferencesUtil#PLAYER_QOOKIE_GLOBAL_ENABLE}。
 */
public final class RoundQookie {
    private RoundQookie() { }

    /**
     * 纯逻辑：该不该问。
     *
     * @param roundScreen   是否圆屏（设备圆屏，或已开圆屏适配）
     * @param qookieEnabled qookie 主题是否已启用
     * @param alreadyAsked  是否已经问过
     */
    public static boolean shouldAsk(boolean roundScreen, boolean qookieEnabled, boolean alreadyAsked) {
        return roundScreen && !qookieEnabled && !alreadyAsked;
    }

    /** 屏幕形态是否算圆屏：用户显式选了「方屏」一律不算，其余看设备圆屏标记或圆屏适配开关。 */
    public static boolean isRoundScreen(ScreenProfile.Profile screen) {
        if (screen == null || screen.mode == ScreenProfile.MODE_SQUARE) return false;
        return screen.deviceRound || screen.roundUi;
    }

    /** 按当前 SP 与屏幕形态判断这次要不要问（纯读取，便于单测与重复调用）。 */
    public static boolean shouldAskNow(SharedPreferences prefs, ScreenProfile.Profile screen) {
        if (prefs == null) return false;
        return shouldAsk(isRoundScreen(screen),
                prefs.getBoolean(SharedPreferencesUtil.PLAYER_QOOKIE_GLOBAL_ENABLE, false),
                prefs.getBoolean(SharedPreferencesUtil.QOOKIE_ROUND_PROMPT_SHOWN, false));
    }

    /** 联动播放器样式与 qookie 全局开关：2=qookie，0=新版。 */
    public static void setStyle(SharedPreferences prefs, int style) {
        prefs.edit().putInt(SharedPreferencesUtil.PLAYER_UI_STYLE, style)
                .putBoolean(SharedPreferencesUtil.PLAYER_QOOKIE_GLOBAL_ENABLE, style == 2).apply();
    }

    /**
     * 识别到圆屏时调用（启动首屏、设置页「圆屏适配」开关、引导页勾选）。
     * 内部自带条件判断与幂等，可安全重复调用。
     */
    public static void onRoundDetected(Activity activity) {
        if (activity == null || activity.isFinishing() || activity.isDestroyed()) return;
        SharedPreferences prefs = SharedPreferencesUtil.getSharedPreferences();
        if (!shouldAskNow(prefs, ScreenProfile.current(activity))) return;
        //先占标志再弹：转场期间连续调用不会重复弹；无论用户选「启用」还是「暂不」都只问一次
        prefs.edit().putBoolean(SharedPreferencesUtil.QOOKIE_ROUND_PROMPT_SHOWN, true).apply();

        new AdaptiveDialog.Builder(activity)
                .setTitle(R.string.round_qookie_title)
                .setMessage(R.string.round_qookie_intro)
                .setPositiveButton("启用", (dialog, which) -> {
                    setStyle(prefs, 2);
                    MsgUtil.showMsg("已启用 qookie 主题\n重新进入播放页生效");
                })
                .setNegativeButton("暂不", null)
                .show();
    }
}
