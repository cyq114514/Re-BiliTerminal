package com.RobinNotBad.BiliClient.util;

import android.content.Context;
import android.media.AudioManager;

/**
 * 静音起播的「系统媒体音量」还原兜底。
 *
 * <p>背景：{@code player_mute_mode=1} 时播放页会把系统媒体音量置 0，退出时还原。
 * 原先只在 {@code PlayerActivity.onDestroy()} 里还原，但有三条退出路径根本走不到它：
 * 崩溃、被系统回收，以及「退出软件」那条 {@code finishAffinity() + killProcess}——
 * 后者执行完立即 SIGKILL，onDestroy 未必来得及跑。结果就是用户整机媒体音量停在 0，
 * 还以为手机扬声器坏了。
 *
 * <p>做法：把「待还原的音量」同步落盘（{@link SharedPreferencesUtil#putIntSync}，
 * commit 完才返回，不怕紧跟着的 killProcess），然后在两处兜底执行：
 * 1. 进程每次启动（{@code BiliTerminal.onCreate} 主进程）——无论上次怎么死的，都补还原；
 * 2. 主动退出前（菜单退出 / 联动按键退出）——先还原再杀进程。
 *
 * <p>持久化的值只表示「有一条待还原记录」，还原成功后立即清除；值为 -1 表示没有待还原项。
 * 用户中途主动调过音量时由调用方清除记录，尊重用户当前的调整。
 */
public class MediaVolumeRestorer {

    /** 待还原的系统媒体音量；-1 = 无待还原记录（正常态） */
    private static final String KEY_PENDING_VOLUME = "player_mute_pending_volume";

    /**
     * 记录一条待还原音量。用同步写：调用方紧接着可能杀进程。
     *
     * @param volume 静音前的系统媒体音量（>= 0）
     */
    public static void remember(int volume) {
        if (volume < 0) return;
        SharedPreferencesUtil.putIntSync(KEY_PENDING_VOLUME, volume);
    }

    /** 用户已主动接管音量 / 已正常还原：清除待还原记录。 */
    public static void clear() {
        SharedPreferencesUtil.putIntSync(KEY_PENDING_VOLUME, -1);
    }

    /**
     * 若存在待还原记录则还原并清除。可在任意进程启动或退出前调用，重复调用安全。
     *
     * @return 实际还原到的音量；没有待还原记录或还原失败返回 -1
     */
    public static int restoreIfPending(Context context) {
        int pending = SharedPreferencesUtil.getInt(KEY_PENDING_VOLUME, -1);
        if (pending < 0) return -1;
        //先清记录再改音量：即便下面 setStreamVolume 抛异常，也不会在下次启动时反复重试同一笔
        clear();
        if (context == null) return -1;
        try {
            AudioManager am = (AudioManager) context.getSystemService(Context.AUDIO_SERVICE);
            if (am == null) return -1;
            int max = am.getStreamMaxVolume(AudioManager.STREAM_MUSIC);
            int target = Math.max(0, Math.min(pending, max));
            am.setStreamVolume(AudioManager.STREAM_MUSIC, target, 0);
            return target;
        } catch (Throwable t) {
            Logu.e("volume", "兜底还原媒体音量失败：" + t);
            return -1;
        }
    }
}
