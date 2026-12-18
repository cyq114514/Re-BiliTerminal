package com.RobinNotBad.BiliClient.util.audio;

/**
 * 均衡器纯策略：频段划分、自定义增益序列化、预设/自定义到设备 bandLevel 的映射。
 *
 * <p>不依赖 Android：设备侧由 {@link AudioEqController} 负责系统 Equalizer 调用与异常兜底。
 * 自定义增益固定 5 段（低音/中低/中频/中高/高频），存 -100..100（百分比），
 * 与设备实际频段数解耦：设备频段按中心频率映射到最近的 5 段桶，避免手表 ROM 频段数不同时失配。
 */
public final class AudioEqPolicy {

    /** 自定义频段数量：低音 / 中低 / 中频 / 中高 / 高频 */
    public static final int BAND_COUNT = 5;
    /** 自定义增益的上下限（百分比，100 ≈ 设备最大增益档） */
    public static final int CUSTOM_MIN = -100;
    public static final int CUSTOM_MAX = 100;
    public static final String DEFAULT_CUSTOM = "0,0,0,0,0";
    /**
     * 最大增益系数：不把设备 bandLevelRange 拉满（常见 ±1500mB = ±15dB，拉满必削波）。
     * 预设/自定义统一留 40% 余量（最多 ±0.6 × 满档 ≈ ±9dB），降低小扬声器削波风险。
     */
    public static final float MAX_GAIN_FACTOR = 0.6f;

    private AudioEqPolicy() {
    }

    /** 频率（Hz）→ 5 段桶下标（与预设曲线分段一致，保证 UI 与设备频段对应）。 */
    public static int bandIndexForHz(int centerHz) {
        if (centerHz <= 120) return 0;
        if (centerHz <= 350) return 1;
        if (centerHz <= 1200) return 2;
        if (centerHz <= 4500) return 3;
        return 4;
    }

    /** 归一化增益 [-1, 1]：固定预设走曲线，自定义走 5 段百分比。 */
    public static float normalizedGainForHz(AudioEqPreset preset, int[] customPercent, int centerHz) {
        if (preset == null || preset == AudioEqPreset.ORIGINAL) return 0f;
        if (preset == AudioEqPreset.CUSTOM) {
            if (customPercent == null || customPercent.length == 0) return 0f;
            int idx = bandIndexForHz(centerHz);
            int value = idx < customPercent.length ? customPercent[idx] : 0;
            return clampNormalized((clampPercent(value) / 100f) * MAX_GAIN_FACTOR);
        }
        return clampNormalized(preset.normalizedGainForHz(centerHz) * MAX_GAIN_FACTOR);
    }

    /**
     * 把归一化增益映射到设备 Equalizer 支持的 [minLevel, maxLevel] 毫分贝档位并限幅。
     *
     * <p>映射刻意按「正负各自的最大档位」缩放：设备 range 常为 [-1500, 1500]，
     * 极端增益会被夹在设备边界内，不会出现越界 setBandLevel 异常。
     */
    public static short bandLevelForHz(AudioEqPreset preset, int[] customPercent, int centerHz,
                                       short minLevel, short maxLevel) {
        if (minLevel > maxLevel) {
            short tmp = minLevel;
            minLevel = maxLevel;
            maxLevel = tmp;
        }
        float factor = normalizedGainForHz(preset, customPercent, centerHz);
        int raw;
        if (factor >= 0f) {
            raw = Math.round(maxLevel * factor);
        } else {
            raw = Math.round(minLevel * (-factor));
        }
        if (raw < minLevel) raw = minLevel;
        if (raw > maxLevel) raw = maxLevel;
        return (short) raw;
    }

    /** 解析持久化的自定义增益；格式非法/越界/缺段时回退默认 0，永不抛异常。 */
    public static int[] parseCustomBands(String raw) {
        int[] result = new int[BAND_COUNT];
        if (raw == null || raw.trim().isEmpty()) return result;
        String[] parts = raw.split(",");
        for (int i = 0; i < BAND_COUNT && i < parts.length; i++) {
            try {
                result[i] = clampPercent(Integer.parseInt(parts[i].trim()));
            } catch (NumberFormatException ignored) {
                result[i] = 0;
            }
        }
        return result;
    }

    /** 序列化自定义增益（固定 5 段，越界先夹取）。 */
    public static String serializeCustomBands(int[] gains) {
        StringBuilder sb = new StringBuilder(24);
        for (int i = 0; i < BAND_COUNT; i++) {
            if (i > 0) sb.append(',');
            int value = gains != null && i < gains.length ? clampPercent(gains[i]) : 0;
            sb.append(value);
        }
        return sb.toString();
    }

    public static int clampPercent(int value) {
        if (value < CUSTOM_MIN) return CUSTOM_MIN;
        if (value > CUSTOM_MAX) return CUSTOM_MAX;
        return value;
    }

    private static float clampNormalized(float value) {
        if (value < -1f) return -1f;
        if (value > 1f) return 1f;
        return value;
    }
}