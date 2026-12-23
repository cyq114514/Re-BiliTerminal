package com.RobinNotBad.BiliClient.ui.theme;

import android.graphics.Color;

import com.RobinNotBad.BiliClient.thirdparty.mcu.hct.Hct;

/**
 * HCT 色调板（Tonal Palette）：同一色相 / 彩度下的 0~100 明度色阶。
 *
 * <p>这是 MD3 配色体系的底座：MD3 的所有语义色（Primary / Secondary / Neutral …）都是
 * 从某个色调板上按固定明度取值得到的。本类只做"取值"，不决定语义。
 *
 * <p><b>为什么不直接用 Material Color Utilities 的 {@code TonalPalette}</b>：
 * {@code material:1.9.0} 里的 {@code Scheme} / {@code DynamicScheme} 引用
 * {@code java.util.function}（API 24+），本项目 minSdk 19，一旦调用就是
 * {@code NoClassDefFoundError}。{@code Hct} 本身不带这个引用（使用独立的 Java 实现），
 * 所以这里只用 {@code Hct} 自己实现色阶缓存，行为与 MD3 一致。
 *
 * <p><b>线程模型</b>：色调板创建后不可变，{@link #tone(int)} 首次取值时才计算并缓存。
 * 种子变化时整体换新对象，不做原地修改，因此可以安全跨线程读。
 */
public final class TonalPalette {

    /** MD3 标准明度档位：0 最暗、100 最亮 */
    public static final int[] TONES = {0, 10, 20, 30, 40, 50, 60, 70, 80, 90, 95, 99, 100};

    /** 兜底色阶的基准色：HCT 不可用时按它的 HSV 推明度 */
    private final int baseColor;
    private final double hue;
    private final double chroma;

    /** tone(0~100) → ARGB；0 表示"还没算过"（不透明色恒为非 0，可安全当哨兵） */
    private final int[] cache = new int[101];

    private TonalPalette(int baseColor, double hue, double chroma) {
        this.baseColor = baseColor;
        this.hue = hue;
        this.chroma = chroma;
    }

    /**
     * 取种子的 HCT 三分量建板。
     *
     * @param argb 不透明种子色
     * @param minChroma 彩度下限（MD3 的 primary 用 48，secondary 用 min(48, chroma/3)）
     */
    public static TonalPalette of(int argb, double minChroma) {
        int opaque = 0xFF000000 | (argb & 0x00FFFFFF);
        try {
            Hct hct = Hct.fromInt(opaque);
            double chroma = Math.max(hct.getChroma(), minChroma);
            return new TonalPalette(opaque, hct.getHue(), chroma);
        } catch (Throwable t) {
            return fallback(opaque, minChroma);
        }
    }

    /**
     * 直接按色相/彩度建板（从其它色调板派生时用）。
     *
     * @param baseColor 兜底用基准色（HCT 不可用时按它推明度）
     */
    public static TonalPalette ofChroma(int baseColor, double hue, double chroma) {
        int opaque = 0xFF000000 | (baseColor & 0x00FFFFFF);
        return new TonalPalette(opaque, hue, Math.max(0d, chroma));
    }

    /** 只换彩度，色相与基准色不变（MD3 的 neutral / neutral variant 就是这么来的） */
    public TonalPalette withChroma(double newChroma) {
        return new TonalPalette(baseColor, hue, Math.max(0d, newChroma));
    }

    /** 只换色相，彩度与基准色不变（MD3 的 tertiary = primary 色相 +60°，就是这么来的） */
    public TonalPalette withHue(double newHue) {
        double h = newHue % 360d;
        if (h < 0) h += 360d;
        return new TonalPalette(baseColor, h, chroma);
    }

    public double hue() {
        return hue;
    }

    public double chroma() {
        return chroma;
    }

    /**
     * 取指定明度的颜色。
     *
     * @param tone 0~100，越界会被夹到范围内
     * @return 不透明 ARGB
     */
    public int tone(int tone) {
        int index = Math.max(0, Math.min(100, tone));
        int cached = cache[index];
        if (cached != 0) return cached;

        int color;
        if (index == 0) {
            color = 0xFF000000;
        } else if (index == 100) {
            color = 0xFFFFFFFF;
        } else {
            try {
                color = Hct.from(hue, chroma, index).toInt() | 0xFF000000;
            } catch (Throwable t) {
                color = fallbackTone(index);
            }
        }
        cache[index] = color;
        return color;
    }

    /** MD3 常用组合：容器色的"柔和"版本（给玻璃卡片用的半透明层） */
    public int toneAlpha(int tone, int alpha) {
        return (tone(tone) & 0x00FFFFFF) | ((alpha & 0xFF) << 24);
    }

    // ------------------------------------------------------------------ 兜底

    private static TonalPalette fallback(int argb, double minChroma) {
        float[] hsv = new float[3];
        try {
            Color.colorToHSV(argb, hsv);
        } catch (Throwable ignored) {
            //纯 JVM 测试环境下 android.graphics 不可用时走到这里：用 RGB 近似
            hsv[0] = 0f;
            hsv[1] = 0.4f;
            hsv[2] = 0.6f;
        }
        TonalPalette palette = new TonalPalette(argb, hsv[0], Math.max(minChroma, hsv[1] * 100d));
        palette.fallbackHsv = hsv;
        return palette;
    }

    /** 仅兜底路径使用：基准色 HSV，tone 直接映射成 V */
    private float[] fallbackHsv;

    private int fallbackTone(int tone) {
        float[] hsv = fallbackHsv;
        if (hsv == null) {
            int r = (baseColor >> 16) & 0xFF;
            int g = (baseColor >> 8) & 0xFF;
            int b = baseColor & 0xFF;
            float max = Math.max(r, Math.max(g, b)) / 255f;
            float min = Math.min(r, Math.min(g, b)) / 255f;
            hsv = new float[]{hueFor(r, g, b, max, min), max <= 0 ? 0f : (max - min) / max, max};
        }
        float value = tone / 100f;
        float saturation = Math.min(1f, (float) (chroma / 100d));
        //tone 越低越暗：饱和太高时暗部会变成"死黑里的一点色"，统一压低
        if (tone < 30) saturation *= 0.85f;
        return Color.HSVToColor(new float[]{hsv[0], saturation, value}) | 0xFF000000;
    }

    private static float hueFor(int r, int g, int b, float max, float min) {
        float delta = max - min;
        if (delta <= 0) return 0f;
        float hue;
        if (max == r) hue = 60f * (((g - b) / 255f) / delta % 6f);
        else if (max == g) hue = 60f * (((b - r) / 255f) / delta + 2f);
        else hue = 60f * (((r - g) / 255f) / delta + 4f);
        return hue < 0 ? hue + 360f : hue;
    }
}
