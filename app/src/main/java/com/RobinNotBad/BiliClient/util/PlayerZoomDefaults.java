package com.RobinNotBad.BiliClient.util;

/**
 * 进入视频时的默认缩放倍率判定（纯逻辑，供单测钉死语义）。
 *
 * <p>用户设置「进入视频默认缩放倍率」后，播放器在视频首次就绪时应用一次：
 * 只影响初始画面大小，之后用户的手动缩放/双指复位不受影响，换 P 或重进再按此值重来。
 *
 * <p>倍率范围与表冠缩放/手势缩放保持一致（1.0~5.0）。非法值（NaN、&lt;1、&gt;5、
 * 未设置时的 0）统一回落到 1.0=不缩放，避免误写脏值导致画面被放大到看不见。
 */
public final class PlayerZoomDefaults {

    /** 未设置/非法时的缺省倍率：1.0 = 原尺寸不缩放。 */
    public static final float DEFAULT_ZOOM = 1.0f;
    /** 与播放器手势/表冠缩放上限一致。 */
    public static final float MIN_ZOOM = 1.0f;
    public static final float MAX_ZOOM = 5.0f;

    private PlayerZoomDefaults() {
    }

    /**
     * 把用户配置值钳制到合法倍率区间；非法值回落 {@link #DEFAULT_ZOOM}。
     *
     * @param configured 配置值（可能未设置=0、NaN、越界）
     * @return 实际应应用的倍率，恒在 [1.0, 5.0]
     */
    public static float clamp(float configured) {
        if (Float.isNaN(configured) || Float.isInfinite(configured)) return DEFAULT_ZOOM;
        if (configured < MIN_ZOOM) return DEFAULT_ZOOM;
        if (configured > MAX_ZOOM) return MAX_ZOOM;
        return configured;
    }

    /**
     * 是否需要把默认倍率应用到画面（{@code clamp} 后 !=1 才真正动手）。
     * 抽成纯函数便于单测钉死「1.0 等于不缩放、不必写 scale」。
     */
    public static boolean shouldApply(float configured) {
        return clamp(configured) != DEFAULT_ZOOM;
    }
}
