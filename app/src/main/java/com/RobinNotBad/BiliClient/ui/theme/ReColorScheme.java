package com.RobinNotBad.BiliClient.ui.theme;

/**
 * Re Glass × MD3 语义色板：把 MD3 的颜色角色映射到 Re 现有玻璃材质上。
 *
 * <p><b>核心约束</b>：玻璃材质（{@code surfaceContainer} / {@code surfaceContainerHigh} /
 * {@code outlineVariant}）在任何主题下都是**固定结构色**，不参与动态派生。
 * MD3 在这里只负责"给颜色起名字"，不代表把半透明卡片换成不透明 MD3 Surface。
 *
 * <p>角色映射（与 DESIGN.md 一致）：
 * <pre>
 * surface                 → 页面黑底
 * surfaceContainer        → Re 玻璃卡片（card_bg_new #4D262626）
 * surfaceContainerHigh    → 较高层级玻璃浮层（card_bg_nested #66262626）
 * primary                 → 主题强调色
 * primaryContainer        → 半透明强调色容器（card_bg_highlight #1AE75688）
 * outline                 → 强调描边（高亮卡片 2dp 描边；默认态为中性描边）
 * outlineVariant          → 原有卡片发丝描边（card_border_new #363636）
 * onSurface               → 主要文字（textwhite）
 * onSurfaceVariant        → 次要文字（text_gray）
 * </pre>
 *
 * <p><b>默认主题必须逐像素不变</b>：{@link #DEFAULT} 全部是改造前的真实常量，
 * 不经过任何 HCT 计算，也不做对比度自适应。
 *
 * <p>线程模型：不可变对象，创建后可跨线程读；自定义方案在种子变化时整体替换。
 */
public final class ReColorScheme {

    // ---------------------------------------------------------------- 结构色（恒定）
    /** 页面黑底（原 {@code @color/bgblack}） */
    public static final int SURFACE = 0xFF000000;
    /** 主要文字（原 {@code @color/textwhite}） */
    public static final int ON_SURFACE = 0xFFEBE0E2;
    /** 次要文字（原 {@code @color/text_gray}） */
    public static final int ON_SURFACE_VARIANT = 0xFF999999;
    /** 玻璃卡片底（原 {@code @color/card_bg_new}，30% 灰） */
    public static final int SURFACE_CONTAINER = 0x4D262626;
    /** 较高层级玻璃底（原 {@code @color/card_bg_nested}） */
    public static final int SURFACE_CONTAINER_HIGH = 0x66262626;
    /** 卡片发丝描边（原 {@code @color/card_border_new}） */
    public static final int OUTLINE_VARIANT = 0xFF363636;
    /** 页面内二级底（原 {@code @color/surface_variant} 语义，取卡片同族浅一档） */
    public static final int SURFACE_VARIANT = 0xFF262626;
    /** 危险/错误（原 {@code @color/color_danger}） */
    public static final int ERROR_FIXED = 0xFFFF5722;
    /** 成功 */
    public static final int SUCCESS_FIXED = 0xFF7BC86C;
    /** 警告 */
    public static final int WARNING_FIXED = 0xFFFFB74D;
    /** 默认主题的中性 outline（比描边亮一档，用于焦点框） */
    public static final int OUTLINE_NEUTRAL = 0xFF4A4A4A;

    /** 默认主题（B 站粉）的完整方案：全部是改造前常量 */
    public static final ReColorScheme DEFAULT = new ReColorScheme();

    /** 主强调色 */
    public final int primary;
    /** 强调色实底上的文字/图标色 */
    public final int onPrimary;
    /** 半透明强调色容器（玻璃卡片高亮底） */
    public final int primaryContainer;
    /** 强调色容器上的文字/图标色 */
    public final int onPrimaryContainer;

    public final int secondary;
    public final int onSecondary;
    /** 半透明次级容器（chip 的次级选中态、Segmented 选中槽） */
    public final int secondaryContainer;
    public final int onSecondaryContainer;

    /** 三级强调：与强调色有可区分差异的补充色（主色相 +60°、低彩度），供"第二类强调"场景 */
    public final int tertiary;
    public final int onTertiary;
    /** 半透明三级容器 */
    public final int tertiaryContainer;
    public final int onTertiaryContainer;

    public final int surface;
    public final int onSurface;
    public final int surfaceVariant;
    public final int onSurfaceVariant;
    public final int surfaceContainer;
    public final int surfaceContainerHigh;

    /** 强调/焦点描边；默认主题为中性亮灰，自定义主题跟随强调色 */
    public final int outline;
    public final int outlineVariant;

    public final int error;
    public final int onError;
    public final int success;
    public final int warning;

    /** 氛围光晕本色（不透明），绘制时由 AmbientBackground 套 0x59 alpha */
    public final int ambient;

    public final TonalPalette primaryPalette;
    public final TonalPalette secondaryPalette;
    public final TonalPalette tertiaryPalette;
    public final TonalPalette neutralPalette;
    public final TonalPalette neutralVariantPalette;
    public final TonalPalette errorPalette;

    private ReColorScheme() {
        primary = ThemeManager.DEFAULT_SEED;
        onPrimary = ON_SURFACE;
        primaryContainer = 0x1AE75688;
        onPrimaryContainer = ON_SURFACE;

        secondary = 0xFFF0B7C5;
        onSecondary = 0xFF3A1620;
        secondaryContainer = 0x24E75688;
        onSecondaryContainer = ON_SURFACE;

        surface = SURFACE;
        onSurface = ON_SURFACE;
        surfaceVariant = SURFACE_VARIANT;
        onSurfaceVariant = ON_SURFACE_VARIANT;
        surfaceContainer = SURFACE_CONTAINER;
        surfaceContainerHigh = SURFACE_CONTAINER_HIGH;

        outline = OUTLINE_NEUTRAL;
        outlineVariant = OUTLINE_VARIANT;

        error = ERROR_FIXED;
        onError = 0xFFFFFFFF;
        success = SUCCESS_FIXED;
        warning = WARNING_FIXED;

        ambient = 0xFFFE679A;

        // 默认主题也建一套色阶（不参与渲染），供预览页/调试展示；彩度按 MD3 口径
        primaryPalette = buildPrimaryPalette(ThemeManager.DEFAULT_SEED);
        secondaryPalette = primaryPalette.withChroma(Math.max(16d, primaryPalette.chroma() / 3d));
        neutralPalette = primaryPalette.withChroma(4d);
        neutralVariantPalette = primaryPalette.withChroma(8d);
        errorPalette = errorPalette();

        // tertiary 是新增角色，没有"改造前常量"可保：与自定义主题走同一派生算法，
        // 保证默认主题和自定义主题的三级强调语义一致（主色相 +60°、tone 80）
        tertiaryPalette = buildTertiaryPalette(primaryPalette);
        tertiary = tertiaryPalette.tone(80);
        onTertiary = pickOnColor(tertiary);
        tertiaryContainer = tertiaryPalette.toneAlpha(80, 0x24);
        onTertiaryContainer = ON_SURFACE;
    }

    private ReColorScheme(int seed, int primary, int primarySoft, int ambient) {
        TonalPalette primaryPalette = buildPrimaryPalette(seed);
        TonalPalette secondaryPalette = primaryPalette.withChroma(
                Math.max(16d, primaryPalette.chroma() / 3d));

        this.primaryPalette = primaryPalette;
        this.secondaryPalette = secondaryPalette;
        this.neutralPalette = primaryPalette.withChroma(4d);
        this.neutralVariantPalette = primaryPalette.withChroma(8d);
        this.errorPalette = errorPalette();

        this.primary = primary;
        // 强调色实底上的文字：优先白字，白字对比度不足时改用同色系暗字
        this.onPrimary = pickOnColor(primary);
        this.primaryContainer = primarySoft;
        this.onPrimaryContainer = ON_SURFACE;

        this.secondary = secondaryPalette.tone(80);
        this.onSecondary = pickOnColor(secondary);
        // 次级容器保持半透明：新组件压在玻璃卡片上时不能变成一块实心色
        this.secondaryContainer = secondaryPalette.toneAlpha(80, 0x24);
        this.onSecondaryContainer = ON_SURFACE;

        // MD3 的 tertiary 语义：色相相对 primary 偏移 60°、彩度折半，做"第二类强调"
        this.tertiaryPalette = buildTertiaryPalette(primaryPalette);
        this.tertiary = tertiaryPalette.tone(80);
        this.onTertiary = pickOnColor(tertiary);
        this.tertiaryContainer = tertiaryPalette.toneAlpha(80, 0x24);
        this.onTertiaryContainer = ON_SURFACE;

        // 玻璃材质恒定
        this.surface = SURFACE;
        this.onSurface = ON_SURFACE;
        this.surfaceVariant = SURFACE_VARIANT;
        this.onSurfaceVariant = ON_SURFACE_VARIANT;
        this.surfaceContainer = SURFACE_CONTAINER;
        this.surfaceContainerHigh = SURFACE_CONTAINER_HIGH;

        this.outline = primary;
        this.outlineVariant = OUTLINE_VARIANT;

        this.error = ERROR_FIXED;
        this.onError = 0xFFFFFFFF;
        this.success = SUCCESS_FIXED;
        this.warning = WARNING_FIXED;

        this.ambient = ambient;
    }

    /**
     * 从"已解算好的强调色"建一套自定义方案。
     *
     * @param seed        原始种子（决定色相/彩度，用于生成色阶）
     * @param primary     ThemeManager 已按可读性提亮过的强调色
     * @param primarySoft 半透明高亮底（与主色同 RGB、alpha 0x1A）
     * @param ambient     氛围光晕本色
     */
    public static ReColorScheme fromSeed(int seed, int primary, int primarySoft, int ambient) {
        try {
            return new ReColorScheme(seed, primary, primarySoft, ambient);
        } catch (Throwable t) {
            //配色生成失败绝不能连累界面：退回默认方案
            return DEFAULT;
        }
    }

    private static TonalPalette buildPrimaryPalette(int seed) {
        // MD3: primary 色调板彩度下限 48；项目默认粉的 HCT 彩度约 55，落在同一条线上
        return TonalPalette.of(seed, 48d);
    }

    /**
     * 三级强调色调板：主色相 +60°、彩度折半（下限 24 保住可辨识度）。
     *
     * <p>MD3 的 tertiary 语义是「与 primary 有可区分差异的第二类强调」；
     * 这里取 tone 80 当实体色、toneAlpha 80@0x24 当容器，与 secondary 同构。
     */
    private static TonalPalette buildTertiaryPalette(TonalPalette primaryPalette) {
        double shiftedHue = (primaryPalette.hue() + 60d) % 360d;
        return primaryPalette.withHue(shiftedHue)
                .withChroma(Math.max(24d, primaryPalette.chroma() / 2d));
    }

    private static TonalPalette errorPalette() {
        // MD3 固定错误色相（H≈25）/ 彩度 84
        return TonalPalette.ofChroma(0xFFB3261E, 25d, 84d);
    }

    /**
     * 在给定实底上选一个可读的文字色：白字够用就白字，不够用同色系暗字。
     *
     * <p>阈值取 3.0（WCAG 大字号/图标标准）。本项目默认粉配白字的对比度约 2.2——
     * 这是**既成视觉语言**，只在自定义主题下做自适应，默认主题不受影响。
     */
    private int pickOnColor(int background) {
        if (contrastRatio(ON_SURFACE, background) >= 3.0d) return ON_SURFACE;
        try {
            return TonalPalette.of(background, 48d).tone(20);
        } catch (Throwable t) {
            return ON_SURFACE;
        }
    }

    // ------------------------------------------------------------------ 可读性工具

    /** 不透明强调底上的小字；不改变原 onPrimary 的图标/品牌口径。 */
    public static int readableTextOnAccent(int accent) {
        int dark = SURFACE_VARIANT;
        if (contrastRatio(ON_SURFACE, accent) >= 4.5d) return ON_SURFACE;
        if (contrastRatio(dark, accent) >= 4.5d) return dark;
        // 过渡色可能同时不适合两种品牌前景，用对比度更高的黑/白兜底。
        return contrastRatio(SURFACE, accent) >= contrastRatio(0xFFFFFFFF, accent)
                ? SURFACE : 0xFFFFFFFF;
    }

    /**
     * WCAG 相对对比度（1~21）。纯 Java 实现，不依赖 {@code android.graphics.ColorUtils}，
     * 便于在 JVM 单元测试里直接验证。
     */
    public static double contrastRatio(int foreground, int background) {
        double lf = relativeLuminance(foreground);
        double lb = relativeLuminance(background);
        double lighter = Math.max(lf, lb);
        double darker = Math.min(lf, lb);
        return (lighter + 0.05d) / (darker + 0.05d);
    }

    /** WCAG 相对亮度（0~1），忽略 alpha */
    public static double relativeLuminance(int color) {
        double r = linearize(((color >> 16) & 0xFF) / 255d);
        double g = linearize(((color >> 8) & 0xFF) / 255d);
        double b = linearize((color & 0xFF) / 255d);
        return 0.2126d * r + 0.7152d * g + 0.0722d * b;
    }

    private static double linearize(double channel) {
        return channel <= 0.03928d ? channel / 12.92d : Math.pow((channel + 0.055d) / 1.055d, 2.4d);
    }

    /**
     * 把半透明前景合成到背景上的实际颜色（只算 RGB，结果不透明）。
     *
     * <p>玻璃卡片判断对比度时必须走这一步：只看 token 的 alpha 会高估可读性。
     */
    public static int composite(int foreground, int background) {
        int fa = (foreground >>> 24) & 0xFF;
        if (fa == 0xFF) return foreground;
        if (fa == 0) return background;
        double a = fa / 255d;
        int r = (int) Math.round(((foreground >> 16) & 0xFF) * a + ((background >> 16) & 0xFF) * (1 - a));
        int g = (int) Math.round(((foreground >> 8) & 0xFF) * a + ((background >> 8) & 0xFF) * (1 - a));
        int b = (int) Math.round((foreground & 0xFF) * a + (background & 0xFF) * (1 - a));
        return 0xFF000000 | (r << 16) | (g << 8) | b;
    }
}
