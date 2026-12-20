package com.RobinNotBad.BiliClient.util.audio;

/**
 * 听歌响度增强策略（纯计算，零 Android 依赖）。
 *
 * <p>ijk 的 setVolume(left,right) 只接受 0.0~1.0（现有 player_volume_gain 保持不变），
 * 超过 100% 的响度增强交给系统 {@code LoudnessEnhancer}（API 19 起可用）抬高整个音频会话：
 * 125% ≈ +1.75 dB，150% = +3.5 dB（再高小扬声器削波明显）。
 * 设备不支持 LoudnessEnhancer 时上层按 100%（不放大）处理并安全降级，不影响正常播放。
 */
public final class AudioLoudnessPolicy {

    public static final int BASE_PERCENT = 100;
    public static final int MAX_PERCENT = 150;
    /** 150% 对应的目标增益：+3.5 dB（毫贝）。 */
    public static final int MAX_BOOST_MILLIBELS = 350; // 1 dB = 100 mB

    /** 界面提供的三档（100% = 关闭响度增强）。 */
    public static final int[] PRESET_PERCENTS = {100, 125, 150};

    private AudioLoudnessPolicy() {
    }

    public static int clampPercent(int percent) {
        if (percent < 0) return 0;
        if (percent > MAX_PERCENT) return MAX_PERCENT;
        return percent;
    }

    /** 恢复/持久化时把任意值收敛到三档之一（不支持的档位按 100% 处理）。 */
    public static int normalizePercent(int percent) {
        int clamped = clampPercent(percent);
        for (int preset : PRESET_PERCENTS) {
            if (clamped == preset) return preset;
        }
        return BASE_PERCENT;
    }

    /** 超过 100 的部分换算成 LoudnessEnhancer 目标增益（毫贝）；<=100 返回 0。 */
    public static int boostMillibels(int percent) {
        int clamped = clampPercent(percent);
        if (clamped <= BASE_PERCENT) return 0;
        float over = (clamped - BASE_PERCENT) / (float) (MAX_PERCENT - BASE_PERCENT);
        return Math.round(over * MAX_BOOST_MILLIBELS);
    }
}