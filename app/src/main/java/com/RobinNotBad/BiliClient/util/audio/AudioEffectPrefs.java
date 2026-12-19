package com.RobinNotBad.BiliClient.util.audio;

import com.RobinNotBad.BiliClient.util.SharedPreferencesUtil;

/**
 * 听歌音效参数持久化：均衡器开关 / 预设 / 自定义五段增益 / 响度增强百分比。
 *
 * <p>读取端全部做了类型/范围/脏数据兜底（SP 被旧版本或导入备份破坏也不会让播放崩）；
 * 每次变更即时落盘，切歌/重建播放器/重进页面按偏好恢复。
 */
public final class AudioEffectPrefs {

    public static final boolean DEFAULT_EQ_ENABLED = false;
    public static final int DEFAULT_LOUDNESS_PERCENT = AudioLoudnessPolicy.BASE_PERCENT;

    private AudioEffectPrefs() {
    }

    public static boolean isEqEnabled() {
        return SharedPreferencesUtil.getBoolean(SharedPreferencesUtil.AUDIO_EQ_ENABLED, DEFAULT_EQ_ENABLED);
    }

    public static void setEqEnabled(boolean enabled) {
        SharedPreferencesUtil.putBoolean(SharedPreferencesUtil.AUDIO_EQ_ENABLED, enabled);
    }

    public static AudioEqPreset getPreset() {
        return AudioEqPreset.fromStorage(
                SharedPreferencesUtil.getString(SharedPreferencesUtil.AUDIO_EQ_PRESET,
                        AudioEqPreset.ORIGINAL.storageValue));
    }

    public static void setPreset(AudioEqPreset preset) {
        if (preset == null) preset = AudioEqPreset.ORIGINAL;
        SharedPreferencesUtil.putString(SharedPreferencesUtil.AUDIO_EQ_PRESET, preset.storageValue);
    }

    public static int[] getCustomBands() {
        return AudioEqPolicy.parseCustomBands(
                SharedPreferencesUtil.getString(SharedPreferencesUtil.AUDIO_EQ_CUSTOM_BANDS,
                        AudioEqPolicy.DEFAULT_CUSTOM));
    }

    public static void setCustomBands(int[] gains) {
        SharedPreferencesUtil.putString(SharedPreferencesUtil.AUDIO_EQ_CUSTOM_BANDS,
                AudioEqPolicy.serializeCustomBands(gains));
    }

    public static int getLoudnessBoostPercent() {
        int raw = SharedPreferencesUtil.getInt(SharedPreferencesUtil.AUDIO_LOUDNESS_BOOST,
                DEFAULT_LOUDNESS_PERCENT);
        return AudioLoudnessPolicy.normalizePercent(raw);
    }

    /** 仅接受三档之一；非法值不落盘，返回实际保存后的值。 */
    public static int setLoudnessBoostPercent(int percent) {
        int normalized = AudioLoudnessPolicy.normalizePercent(percent);
        SharedPreferencesUtil.putInt(SharedPreferencesUtil.AUDIO_LOUDNESS_BOOST, normalized);
        return normalized;
    }

    /** 恢复默认设置：关闭均衡器、原声、自定义归零、响度增强 100%。 */
    public static void resetDefaults() {
        setEqEnabled(DEFAULT_EQ_ENABLED);
        setPreset(AudioEqPreset.ORIGINAL);
        setCustomBands(new int[AudioEqPolicy.BAND_COUNT]);
        setLoudnessBoostPercent(DEFAULT_LOUDNESS_PERCENT);
    }
}