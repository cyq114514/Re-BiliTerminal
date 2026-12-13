package com.RobinNotBad.BiliClient.util;

import android.app.Activity;
import android.app.AlertDialog;
import android.content.Intent;
import android.os.Handler;
import android.os.Looper;

import com.RobinNotBad.BiliClient.activity.settings.SettingQookieThemeActivity;
import com.RobinNotBad.BiliClient.activity.SplashActivity;

/**
 * 圆屏用户「首次」询问是否启用 qookie 主题。
 *
 * <p>触发条件（满足其一即可）：用户开启了「圆屏适配」({@link ScreenProfile#KEY_ROUND_ENABLED})，
 * 或设备被自动识别为圆屏 ({@link ScreenProfile#isRoundScreen(android.content.Context)})；
 * 同时 qookie 主题尚未开启。任一情况下弹一次即写 {@link SharedPreferencesUtil#QOOKIE_ROUND_PROMPT_SHOWN}，
 * 之后不再弹出（即使条件仍满足）。
 *
 * <p>调用点：{@code BiliTerminal} 的 Activity resume 回调，跳过启动页，延迟少量时间让首屏先稳定。
 * 进程内 {@code sShown} 做幂等，避免转场期间连续 resume 重复弹窗。
 */
public final class QookieRoundPrompt {

    /** 进程内幂等标志：SP 落盘前的转场窗口内防止重复弹。 */
    private static boolean sShown = false;

    private QookieRoundPrompt() { }

    /**
     * 是否应当弹出——纯逻辑，便于 JVM 单测（不碰 Android 框架）。
     *
     * @param roundAdaptEnabled 是否开启圆屏适配
     * @param deviceRound       设备是否被识别为圆屏
     * @param qookieEnabled     qookie 主题是否已开启
     * @param alreadyShown       本次提示是否已展示过（持久化标志）
     */
    public static boolean shouldShow(boolean roundAdaptEnabled, boolean deviceRound,
                                     boolean qookieEnabled, boolean alreadyShown) {
        if (qookieEnabled || alreadyShown) return false;
        return roundAdaptEnabled || deviceRound;
    }

    /** 文案：按用户给定内容原样展示。 */
    public static final String MESSAGE =
            "这是专为圆屏打造的新UI，目前仍然处于施工阶段，具体设置可以转到qookie主题设置";

    /**
     * 在任意前台页面 resume 时调用。内部自带条件判断、幂等与延迟，可安全重复调用。
     */
    public static void maybeShow(Activity host) {
        if (host == null || sShown) return;
        if (host instanceof SplashActivity) return;
        if (host.isFinishing() || host.isDestroyed()) return;

        boolean roundAdapt = SharedPreferencesUtil.getBoolean(ScreenProfile.KEY_ROUND_ENABLED, false);
        boolean deviceRound = ScreenProfile.isRoundScreen(host);
        boolean qookieEnabled = SharedPreferencesUtil.getBoolean(
                SharedPreferencesUtil.PLAYER_QOOKIE_GLOBAL_ENABLE, false);
        boolean alreadyShown = SharedPreferencesUtil.getBoolean(
                SharedPreferencesUtil.QOOKIE_ROUND_PROMPT_SHOWN, false);
        if (!shouldShow(roundAdapt, deviceRound, qookieEnabled, alreadyShown)) return;

        //先占住标志再弹：转场期间连续 resume 不会重复弹；无论用户选「去设置」还是取消，都只弹一次
        sShown = true;
        SharedPreferencesUtil.putBoolean(SharedPreferencesUtil.QOOKIE_ROUND_PROMPT_SHOWN, true);

        new Handler(Looper.getMainLooper()).postDelayed(() -> {
            if (host.isFinishing() || host.isDestroyed()) return;
            try {
                new AlertDialog.Builder(host)
                        .setTitle("启用 qookie 主题？")
                        .setMessage(MESSAGE)
                        .setNegativeButton("暂不", null)
                        .setPositiveButton("去设置", (dialog, which) -> {
                            try {
                                host.startActivity(new Intent(host, SettingQookieThemeActivity.class));
                            } catch (Throwable ignored) { }
                        })
                        .setOnCancelListener(dialog -> { })
                        .show();
            } catch (Throwable t) {
                Logu.e("qookie", "圆屏首次提示弹窗失败：" + t);
            }
        }, 400);
    }
}
