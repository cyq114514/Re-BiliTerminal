package com.RobinNotBad.BiliClient.ui.theme;

import com.RobinNotBad.BiliClient.util.BackgroundManager;
import com.RobinNotBad.BiliClient.thirdparty.mcu.hct.Hct;

/**
 * 配色可读性评估：把「玻璃卡片 + 半透明 + 壁纸」合成之后再做对比度判断。
 *
 * <p><b>为什么不能直接比较 token</b>：卡片是 {@code #262626 @ 30%}，压在用户壁纸上之后的
 * 实际底色可能从近黑一路亮到浅灰。只看 token 会给出"白字对比度 12:1"这种假结论。
 *
 * <p>用与实际卡片共用的配色规则计算底色与不透明度。壁纸仅有平均亮度，
 * 所以用等亮灰近似、逐通道合成；这不是局部亮区或无障碍合规的保证。
 *
 * <p>本类**只评估、不改色**：玻璃透明度、圆角、描边都不允许因为对比度自动变化
 * （见 DESIGN.md「不得统一改变透明度」）。评估结果给出提示，取舍交给用户。
 */
public final class ThemeContrast {

    /** 正文及格线（WCAG AA 大字号/中文正文按 4.5 处理） */
    public static final double TEXT_MIN = 4.5d;
    /** 图标 / 次要文字 / 大字号及格线 */
    public static final double ICON_MIN = 3.0d;

    public static final int LEVEL_GOOD = 0;
    public static final int LEVEL_FAIR = 1;
    public static final int LEVEL_POOR = 2;

    private ThemeContrast() {
    }

    /** 评估结果：只读数据 + 一句中文结论 */
    public static final class Report {
        /** 主要文字与卡片合成底的对比度 */
        public final double textContrast;
        /** 次要文字与卡片合成底的对比度 */
        public final double secondaryTextContrast;
        /** 强调色与卡片合成底的对比度 */
        public final double accentContrast;
        /** 是否有背景图参与合成（false 时按纯黑底计算） */
        public final boolean overWallpaper;
        /** 整体等级：GOOD / FAIR / POOR（正文 / 次要文字 / 强调色） */
        public final int level;
        /** 强调色彩度（HCT），用于判断是否刺眼 */
        public final double accentChroma;
        public final String summary;

        Report(double textContrast, double secondaryTextContrast, double accentContrast,
               boolean overWallpaper, int level, double accentChroma, String summary) {
            this.textContrast = textContrast;
            this.secondaryTextContrast = secondaryTextContrast;
            this.accentContrast = accentContrast;
            this.overWallpaper = overWallpaper;
            this.level = level;
            this.accentChroma = accentChroma;
            this.summary = summary;
        }

        public boolean isTextReadable() {
            return textContrast >= TEXT_MIN;
        }

        public boolean isAccentVisible() {
            return accentContrast >= ICON_MIN;
        }
    }

    /**
     * 按当前主题 + 当前壁纸做一次评估（主线程可调用：只读 SP，无 IO）。
     */
    public static Report evaluate() {
        ReColorScheme scheme = ThemeManager.getScheme();
        float luma = BackgroundManager.getEffectiveLuminance();
        return evaluate(scheme, luma, UiAlpha.effectiveCardFill(scheme.surfaceContainer));
    }

    /**
     * 纯计算入口（便于单元测试）。
     *
     * @param scheme         当前语义色板
     * @param wallpaperLuma  壁纸平均亮度 0~1；负数表示没有壁纸，按纯黑底算
     */
    public static Report evaluate(ReColorScheme scheme, float wallpaperLuma) {
        return evaluate(scheme, wallpaperLuma, scheme.surfaceContainer);
    }

    static Report evaluate(ReColorScheme scheme, float wallpaperLuma, int cardFill) {
        boolean overWallpaper = wallpaperLuma >= 0f;
        int channel = overWallpaper ? grayForLuminance(wallpaperLuma) : 0;
        int background = ReColorScheme.composite(cardFill, 0xFF000000 | (channel * 0x010101));
        double text = on(scheme.onSurface, background);
        double secondary = on(scheme.onSurfaceVariant, background);
        double accent = on(scheme.primary, background);

        int level = text < ICON_MIN ? LEVEL_POOR
                : text < TEXT_MIN || secondary < TEXT_MIN || accent < ICON_MIN
                        ? LEVEL_FAIR : LEVEL_GOOD;

        double chroma = chromaOf(scheme.primary);
        StringBuilder summary = new StringBuilder();
        summary.append("正文 ").append(fmt(text))
                .append(":1，次要 ").append(fmt(secondary))
                .append(":1，强调色 ").append(fmt(accent)).append(":1");
        if (level == LEVEL_POOR) {
            summary.append("\n正文对比不足；试试调暗卡片或背景，降低透明度。");
        } else if (level == LEVEL_FAIR) {
            summary.append("\n至少一类文字或强调色对比不足；可调整卡片、背景或强调色。");
        }
        if (overWallpaper) summary.append("\n按壁纸平均亮度估算，局部亮区可能更难读。");
        if (chroma > 80d) {
            summary.append("\n当前强调色彩度较高（").append(Math.round(chroma))
                    .append("），大面积使用可能刺眼。");
        }
        return new Report(text, secondary, accent, overWallpaper, level, chroma, summary.toString());
    }

    /** 文字色对**给定不透明背景色**的对比度（逐像素精确，不含半透明估算） */
    public static double on(int foreground, int background) {
        return ReColorScheme.contrastRatio(foreground, background);
    }

    private static int grayForLuminance(double value) {
        double linear = Math.max(0d, Math.min(1d, value));
        double encoded = linear <= 0.0031308d
                ? 12.92d * linear : 1.055d * Math.pow(linear, 1d / 2.4d) - 0.055d;
        return (int) Math.round(encoded * 255d);
    }

    private static double chromaOf(int color) {
        try {
            return Hct.fromInt(0xFF000000 | (color & 0x00FFFFFF)).getChroma();
        } catch (Throwable t) {
            return 0d;
        }
    }

    private static String fmt(double value) {
        return String.format(java.util.Locale.US, "%.1f", value);
    }
}
