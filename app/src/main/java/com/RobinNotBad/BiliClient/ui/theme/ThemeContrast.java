package com.RobinNotBad.BiliClient.ui.theme;

import com.RobinNotBad.BiliClient.util.BackgroundManager;
import com.google.android.material.color.utilities.Hct;

/**
 * 配色可读性评估：把「玻璃卡片 + 半透明 + 壁纸」合成之后再做对比度判断。
 *
 * <p><b>为什么不能直接比较 token</b>：卡片是 {@code #262626 @ 30%}，压在用户壁纸上之后的
 * 实际底色可能从近黑一路亮到浅灰。只看 token 会给出"白字对比度 12:1"这种假结论。
 *
 * <p><b>估算口径</b>（刻意保守，只回答"读不读得清"这一档）：
 * <ol>
 *   <li>卡片合成亮度 = {@code 0.30 × L(#262626) + 0.70 × L(壁纸)}，
 *       0.30 来自 {@code card_bg_new} 的 alpha {@code 0x4D/255}；</li>
 *   <li>壁纸亮度来自 {@link BackgroundManager#getEffectiveLuminance()}，已按「暗度」折算；</li>
 *   <li>对比度用 WCAG 公式，阈值取 4.5（正文）/ 3.0（图标、大字号、次要文字）。</li>
 * </ol>
 *
 * <p><b>已知偏差</b>：亮度线性混合对 sRGB 只是近似（真实合成应逐通道后再线性化），
 * 误差在 ±0.5 个对比度单位量级；作为"是否及格"的判断足够，不能当精确无障碍报告用。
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

    /** 卡片底 alpha（与 {@code @color/card_bg_new} 保持一致） */
    private static final double CARD_ALPHA = 0x4D / 255d;
    /** 卡片本色 #262626 的相对亮度（常量，避免每次重算） */
    private static final double CARD_TONE_LUMINANCE = ReColorScheme.relativeLuminance(0xFF262626);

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
        /** 整体等级：GOOD / FAIR / POOR（以正文为准） */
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
        return evaluate(scheme, luma);
    }

    /**
     * 纯计算入口（便于单元测试）。
     *
     * @param scheme         当前语义色板
     * @param wallpaperLuma  壁纸平均亮度 0~1；负数表示没有壁纸，按纯黑底算
     */
    public static Report evaluate(ReColorScheme scheme, float wallpaperLuma) {
        boolean overWallpaper = wallpaperLuma >= 0f;
        double bgLuminance = overWallpaper
                ? CARD_ALPHA * CARD_TONE_LUMINANCE + (1 - CARD_ALPHA) * wallpaperLuma
                : CARD_ALPHA * CARD_TONE_LUMINANCE;

        double text = ratio(scheme.onSurface, bgLuminance);
        double secondary = ratio(scheme.onSurfaceVariant, bgLuminance);
        double accent = ratio(scheme.primary, bgLuminance);

        int level;
        if (text >= TEXT_MIN) level = LEVEL_GOOD;
        else if (text >= ICON_MIN) level = LEVEL_FAIR;
        else level = LEVEL_POOR;

        double chroma = chromaOf(scheme.primary);
        StringBuilder summary = new StringBuilder();
        summary.append("正文 ").append(fmt(text))
                .append(":1，次要 ").append(fmt(secondary))
                .append(":1，强调色 ").append(fmt(accent)).append(":1");
        if (level == LEVEL_POOR) {
            summary.append("\n亮底壁纸把玻璃卡片顶得偏亮，白字可读性不足；建议调高「背景暗度」或换一张暗一些的图。");
        } else if (level == LEVEL_FAIR) {
            summary.append("\n可读性一般：长正文可能吃力，可适当调高背景暗度。");
        }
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

    private static double ratio(int foreground, double backgroundLuminance) {
        double fg = ReColorScheme.relativeLuminance(foreground);
        double lighter = Math.max(fg, backgroundLuminance);
        double darker = Math.min(fg, backgroundLuminance);
        return (lighter + 0.05d) / (darker + 0.05d);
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
