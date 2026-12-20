package com.RobinNotBad.BiliClient.util.audio;

import java.util.Locale;

/**
 * 听歌模式均衡器预设（纯枚举，零 Android 依赖，便于 JVM 单测）。
 *
 * <p>参考 BiliTerminal-RE（GPL-3.0）的 {@code AudioEqPreset.kt} 的四档曲线，
 * 并按本项目需求增加 CUSTOM 自定义五段增益档。
 */
public enum AudioEqPreset {
    /** 原声直出（不启用 Equalizer） */
    ORIGINAL("original", "原声"),
    /** 重低音 */
    BASS_BOOST("bass_boost", "重低音"),
    /** 人声清澈 */
    VOCAL_CLEAR("vocal_clear", "人声清澈"),
    /** 夜间柔和 */
    NIGHT_SOFT("night_soft", "夜间柔和"),
    /** 自定义五段增益 */
    CUSTOM("custom", "自定义");

    public final String storageValue;
    public final String displayName;

    AudioEqPreset(String storageValue, String displayName) {
        this.storageValue = storageValue;
        this.displayName = displayName;
    }

    /** 按中心频率（Hz）给出固定预设的归一化增益 [-1, 1]；CUSTOM/ORIGINAL 返回 0。 */
    public float normalizedGainForHz(int centerHz) {
        switch (this) {
            case BASS_BOOST:
                if (centerHz <= 120) return 0.72f;
                if (centerHz <= 350) return 0.42f;
                if (centerHz <= 1200) return 0.0f;
                if (centerHz <= 4000) return 0.12f;
                return 0.22f;
            case VOCAL_CLEAR:
                if (centerHz <= 120) return -0.22f;
                if (centerHz <= 350) return -0.05f;
                if (centerHz <= 1500) return 0.48f;
                if (centerHz <= 4500) return 0.62f;
                return 0.10f;
            case NIGHT_SOFT:
                if (centerHz <= 120) return 0.25f;
                if (centerHz <= 350) return 0.15f;
                if (centerHz <= 1500) return -0.05f;
                if (centerHz <= 4500) return -0.35f;
                return -0.58f;
            default:
                return 0f;
        }
    }

    public static AudioEqPreset fromStorage(String raw) {
        if (raw == null) return ORIGINAL;
        String value = raw.trim().toLowerCase(Locale.ROOT);
        for (AudioEqPreset preset : values()) {
            if (preset.storageValue.equals(value)) return preset;
        }
        return ORIGINAL;
    }
}