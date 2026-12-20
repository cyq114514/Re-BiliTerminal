package com.RobinNotBad.BiliClient.util;

import android.content.Context;
import android.content.res.Configuration;
import android.content.res.Resources;
import android.os.Build;
import android.util.DisplayMetrics;

/**
 * 屏幕形态的唯一入口：设备是不是圆屏、用户要求用哪种布局策略、可用内容宽是多少。
 *
 * <p><b>为什么要这一层</b>：改造前全项目有 13 处直接读 {@code player_ui_round}、
 * 2 处直接调 {@code Configuration.isScreenRound()}，同一台设备在不同页面得出不同结论
 * （弹窗按圆屏收窄、内容区按方屏缩进）。这里把「形态判定」收敛成一次，页面只消费快照。
 *
 * <p><b>两种形态口径不要混</b>：
 * <ul>
 *   <li>{@link Profile#roundUi}：<b>几何上是否按圆处理</b>。决定内容区安全内缩、列表可用列宽。</li>
 *   <li>{@link Profile#specialPagesRound}：<b>播放器/看图/短视频是否走圆屏特殊布局</b>。
 *       沿用旧的「开了开关就算」口径（手机上开了也生效），只被「强制方屏」否定。</li>
 * </ul>
 *
 * <p><b>API 兼容</b>：{@code Configuration#isScreenRound()} 是 API 23 新增，
 * minSdk 19 直接调用会在运行时抛 {@code NoSuchMethodError}（见 {@link #isRoundScreen(Configuration)}）。
 *
 * <p>线程模型：纯读，无状态，可在任意线程调用；不缓存（开销是几次 sqrt），
 * 避免出现「改了设置但快照没失效」这类难查的问题。
 */
public final class ScreenProfile {

    /** 跟随设备形态（默认） */
    public static final int MODE_AUTO = 0;
    /** 强制按圆屏布局（圆屏手机/方屏手表预览圆屏效果时用） */
    public static final int MODE_ROUND = 1;
    /** 强制按方屏布局（圆形设备上想看满幅内容时用） */
    public static final int MODE_SQUARE = 2;

    /** 总开关。沿用旧的 {@code player_ui_round} 键名，老用户配置无需迁移 */
    public static final String KEY_ROUND_ENABLED = "player_ui_round";
    /** 圆屏默认不收缩；用户可独立调整水平和垂直边距。 */
    public static final int DEFAULT_ROUND_PADDING_PERCENT = 0;
    /** 布局策略：auto / round / square */
    public static final String KEY_MODE = "round_ui_mode";

    public static final String MODE_NAME_AUTO = "auto";
    public static final String MODE_NAME_ROUND = "round";
    public static final String MODE_NAME_SQUARE = "square";

    /**
     * 内容列要在圆内保住「短边 × 该比例」的完整可视带。
     *
     * <p>0.65 不是拍的：384×384 上它反解出 291px 列宽，减去 3dp 抗锯齿余量正好得到 280px
     * ——与改造前「水平 12% + 3dp」在圆屏手表上的实测值逐像素一致，所以换算法不换观感。
     * （断言见 {@code RoundGeometryTest#contentWidthForBandReproducesLegacyColumn}。）
     */
    private static final float BAND_RATIO = 0.65f;

    /** 抗锯齿/描边余量：纯几何下卡片四角正好压在圆周上，视觉上仍像被切掉一角 */
    private static final float SAFETY_MARGIN_DP = 3f;

    private ScreenProfile() {
    }

    // ------------------------------------------------------------------ 形态判定

    /**
     * 设备是否真的是圆屏。
     *
     * <p>API 23 以下没有可靠信号：{@code isScreenRound()} 不存在，也没有 round 资源限定符，
     * 只能靠「手表 + 屏幕像素为正方形」去猜，而方形手表（如 Sony SmartWatch 3 / API 20）
     * 恰好也满足这个条件——猜错会让方形设备套用圆屏布局，比不猜更糟。
     * 因此这里<b>明确返回 false</b>：老设备要圆屏布局，请在设置里选「强制圆屏」。
     */
    public static boolean isRoundScreen(Configuration configuration) {
        if (configuration == null) return false;
        if (Build.VERSION.SDK_INT < 23) return false;
        try {
            return configuration.isScreenRound();
        } catch (Throwable t) {
            //个别 ROM 在 Configuration 被改写后可能抛；形态判定失败按方屏处理，不影响启动
            return false;
        }
    }

    public static boolean isRoundScreen(Context context) {
        if (context == null) return false;
        try {
            if (isRoundScreen(context.getResources().getConfiguration())) return true;
            //国产圆屏全智能手表（OPPO ColorOS Watch / 老华为 Android Wear / 小米手表 / 小天才等）
            //部分 ROM 未上报 Configuration.isScreenRound()：按「手表/品牌 + 近似正方形小屏」兜底识别
            int[] size = physicalScreenSizePx(context);
            float density = context.getResources().getDisplayMetrics().density;
            return isLikelyRoundWatch(size[0], size[1], density, isWatchUi(context), brandHints());
        } catch (Throwable t) {
            return false;
        }
    }

    private static boolean isWatchUi(Context context) {
        try {
            if (context.getPackageManager() != null
                    && context.getPackageManager().hasSystemFeature("android.hardware.type.watch")) {
                return true;
            }
        } catch (Throwable ignored) {
        }
        try {
            if (Build.VERSION.SDK_INT >= 20) {
                android.app.UiModeManager um = (android.app.UiModeManager)
                        context.getSystemService(Context.UI_MODE_SERVICE);
                if (um != null && um.getCurrentModeType() == Configuration.UI_MODE_TYPE_WATCH) return true;
            }
        } catch (Throwable ignored) {
        }
        return false;
    }

    private static String brandHints() {
        try {
            return Build.MANUFACTURER + " " + Build.BRAND + " " + Build.MODEL + " "
                    + Build.DEVICE + " " + Build.PRODUCT;
        } catch (Throwable t) {
            return "";
        }
    }

    /**
     * 纯函数：国产/非 Wear OS 圆屏全智能手表的兜底识别（ROM 没设 isScreenRound 时）。
     *
     * <p>条件：屏幕近似正方形（短边/长边 ≥ 0.97）、短边 ≤ 360dp（排除方形手机/平板），
     * 并且是手表（FEATURE_WATCH / UI_MODE_TYPE_WATCH）或已知品牌（OPPO/一加/realme、
     * 华为/荣耀、小米/红米、小天才 imoo/XTC/BBK）。
     *
     * <p>不匹配的方屏手表（OPPO Watch 2/3/4 402×476、小米手表一代 368×448 等）比例远小于 0.97，
     * 不会误判成圆屏。
     */
    public static boolean isLikelyRoundWatch(int widthPx, int heightPx, float density,
                                             boolean watchUi, String brandHints) {
        if (widthPx <= 0 || heightPx <= 0 || density <= 0f) return false;
        int min = Math.min(widthPx, heightPx);
        int max = Math.max(widthPx, heightPx);
        if (min * 100f / max < 97f) return false;
        if (min / density > 360f) return false;
        //必须有品牌佐证，不能只凭「手表 UI + 近正方形」就判圆屏：
        //标准 Wear OS 方屏手表（wearos_square 360×360，FEATURE_WATCH）同样满足这两个条件，
        //若 watchUi 单独命中会把方屏误判成圆屏，边缘卡片按圆屏 10% 缩放，方屏视觉回归。
        //真正的 Wear OS 圆屏由 configuration.isScreenRound() 直接识别，走不到这里的兜底；
        //本兜底只服务「ROM 没上报 isScreenRound 且品牌明确」的国产圆屏全智能手表。
        //watchUi 仅作诊断信息保留，不作为独立判据。
        String b = brandHints == null ? "" : brandHints.toLowerCase(java.util.Locale.ROOT);
        return b.contains("oppo") || b.contains("oplus") || b.contains("realme") || b.contains("oneplus")
                || b.contains("huawei") || b.contains("honor")
                || b.contains("xiaomi") || b.contains("redmi")
                || b.contains("imoo") || b.contains("xtc") || b.contains("bbk") || b.contains("小天才");
    }

    /**
     * 特殊布局页（播放器 / 看图 / 短视频）的口径：开关打开且没被强制成方屏。
     *
     * <p>保持「开关即生效」的旧行为：这些页面在手机上开着开关时原本就按圆屏摆，
     * 直接改成「设备必须真是圆屏」属于行为变更，不在本次范围内。
     */
    public static boolean isRoundLayoutEnabled(Context context) {
        if (context == null) return false;
        return current(context).specialPagesRound;
    }

    /** 当前是否按圆屏几何布局（页面通用判定） */
    public static boolean isRoundUi(Context context) {
        if (context == null) return false;
        return current(context).roundUi;
    }

    // ------------------------------------------------------------------ 模式读写

    /** 未知值一律回退自动，避免脏配置把界面顶到某个强制模式 */
    public static int parseMode(String raw) {
        if (MODE_NAME_ROUND.equalsIgnoreCase(raw)) return MODE_ROUND;
        if (MODE_NAME_SQUARE.equalsIgnoreCase(raw)) return MODE_SQUARE;
        return MODE_AUTO;
    }

    public static String modeToString(int mode) {
        switch (mode) {
            case MODE_ROUND:
                return MODE_NAME_ROUND;
            case MODE_SQUARE:
                return MODE_NAME_SQUARE;
            default:
                return MODE_NAME_AUTO;
        }
    }

    public static int normalizeMode(int mode) {
        return (mode == MODE_ROUND || mode == MODE_SQUARE) ? mode : MODE_AUTO;
    }

    // ------------------------------------------------------------------ 快照

    /** 读取当前生效快照（配置 + 偏好） */
    public static Profile current(Context context) {
        if (context == null) return of(0, 0, 1f, false, MODE_AUTO, false);
        Resources res = context.getResources();
        DisplayMetrics dm = res.getDisplayMetrics();
        Configuration cfg = res.getConfiguration();
        boolean enabled = SharedPreferencesUtil.getBoolean(KEY_ROUND_ENABLED, false);
        int mode = parseMode(SharedPreferencesUtil.getString(KEY_MODE, MODE_NAME_AUTO));
        //尺寸用物理值：of() 的契约就写着"真实像素，不受应用内 density 覆盖影响"，
        //而 resources.displayMetrics 在部分 ROM 上会被 updateConfiguration 重算（见 physicalScreenSizePx）
        int[] size = physicalScreenSizePx(context);
        return of(size[0], size[1], dm.density,
                isRoundScreen(context), mode, enabled);
    }

    /**
     * 物理屏幕尺寸（px），与应用内「界面大小」的密度覆盖解耦。
     *
     * <p><b>为什么不能直接用 {@code resources.displayMetrics}</b>：用户在设置里把界面调大/调小时，
     * {@code setDensity()} 会调 {@code resources.updateConfiguration(configuration, displayMetrics)}。
     * 有的 ROM 只改密度不重算宽高，有的会重算——重算的那类上 {@code displayMetrics.widthPixels}
     * 会比真实屏幕更大，按它算出来的圆屏内缩、弹窗宽度都会溢出屏幕
     * （RE 项目 2026-11 的同类问题：屏宽 × 0.9 算出比屏幕还宽、弹窗右半边被切）。
     *
     * <p>做法与 RE 的 {@code ScreenMetrics.physicalScreenSizePx()} 同源：读 {@code getRealMetrics()}
     * 的物理像素，再与 resources 侧取小值兜住多窗口/系统栏；两者都不可用时回退 resources。
     * 纯算术部分在 {@link #smallerValid(int, int)}，可 JVM 单测。
     */
    public static int[] physicalScreenSizePx(Context context) {
        if (context == null) return new int[]{0, 0};
        DisplayMetrics real = new DisplayMetrics();
        boolean hasReal = false;
        try {
            android.view.WindowManager wm =
                    (android.view.WindowManager) context.getSystemService(Context.WINDOW_SERVICE);
            if (wm != null && wm.getDefaultDisplay() != null) {
                wm.getDefaultDisplay().getRealMetrics(real);
                hasReal = true;
            }
        } catch (Throwable ignored) {
            //取不到物理尺寸（个别 ROM / 无窗口服务）就退回 resources
        }
        DisplayMetrics window = context.getResources().getDisplayMetrics();
        if (!hasReal) return new int[]{window.widthPixels, window.heightPixels};
        return new int[]{smallerValid(real.widthPixels, window.widthPixels),
                smallerValid(real.heightPixels, window.heightPixels)};
    }

    /**
     * 两个尺寸来源取小值：resource 侧被重算得更大时以物理值为准；
     * 多窗口下资源侧更小，以资源值为准。任一无效时用另一个。
     */
    static int smallerValid(int physicalPx, int resourcePx) {
        if (physicalPx <= 0) return Math.max(0, resourcePx);
        if (resourcePx <= 0) return physicalPx;
        return Math.min(physicalPx, resourcePx);
    }

    /**
     * 由外部给定的窗口尺寸构造快照。
     *
     * <p>纯函数、不碰 Android 框架（除 {@link RoundGeometry} 的纯数学），供单元测试直接断言。
     *
     * @param widthPx     窗口宽（px，真实像素，不受应用内 density 覆盖影响）
     * @param heightPx    窗口高（px）
     * @param density     当前 density（dp→px 用）
     * @param deviceRound 系统报告的设备形态
     * @param mode        {@link #MODE_AUTO} / {@link #MODE_ROUND} / {@link #MODE_SQUARE}
     * @param enabled     总开关
     */
    public static Profile of(int widthPx, int heightPx, float density,
                             boolean deviceRound, int mode, boolean enabled) {
        mode = normalizeMode(mode);
        if (widthPx < 0) widthPx = 0;
        if (heightPx < 0) heightPx = 0;
        if (density <= 0f) density = 1f;

        boolean roundUi = enabled && (mode == MODE_ROUND || (mode == MODE_AUTO && deviceRound));
        boolean specialPagesRound = enabled && mode != MODE_SQUARE;
        int radius = (widthPx > 0 && heightPx > 0) ? RoundGeometry.radius(widthPx, heightPx) : 0;

        int insetH = 0;
        int insetV = 0;
        int contentWidth = widthPx;
        int bandHeight = 0;

        if (roundUi && radius > 0) {
            int margin = Math.round(SAFETY_MARGIN_DP * density);
            int geoWidth = RoundGeometry.contentWidthForBand(widthPx, heightPx, BAND_RATIO);
            if (geoWidth <= 0) geoWidth = Math.max(1, widthPx / 3);
            insetH = Math.max(0, (widthPx - geoWidth) / 2) + margin;
            //内缩到把内容挤没了就退回纯几何值：宁可少一层余量，也不要把列表压成 0 宽
            if (widthPx - insetH * 2 < 1) insetH = Math.max(0, (widthPx - geoWidth) / 2);
            contentWidth = Math.max(1, widthPx - insetH * 2);

            bandHeight = RoundGeometry.maxHeightForWidth(widthPx, heightPx, contentWidth);
            if (bandHeight <= 0) bandHeight = Math.round(Math.min(widthPx, heightPx) * BAND_RATIO);
            insetV = Math.max(0,
                    RoundGeometry.verticalInsetForWidth(widthPx, heightPx, contentWidth) + margin);
        }

        //顶栏标题左右留白：圆屏用内容列内缩（几何推导）；非圆屏沿用旧的 18%×内容宽 观感
        int topBarSide = roundUi ? insetH : Math.round(contentWidth * 0.18f);

        return new Profile(mode, enabled, deviceRound, roundUi, specialPagesRound,
                widthPx, heightPx, density, radius,
                insetH, insetV, contentWidth, bandHeight, topBarSide);
    }

    /** 屏幕形态快照（只读） */
    public static final class Profile {
        public final int mode;
        public final boolean enabled;
        public final boolean deviceRound;
        /** 几何上是否按圆处理：内容内缩、列表列宽都看它 */
        public final boolean roundUi;
        /** 播放器/看图/短视频是否走圆屏特殊布局 */
        public final boolean specialPagesRound;
        public final int widthPx;
        public final int heightPx;
        public final float density;
        public final int radius;
        public final int contentInsetH;
        public final int contentInsetV;
        public final int contentWidth;
        public final int bandHeight;
        /** 顶栏标题左右留白 px（取代旧的 {@code window_width * 0.18}） */
        public final int topBarSidePadding;

        Profile(int mode, boolean enabled, boolean deviceRound, boolean roundUi,
                boolean specialPagesRound, int widthPx, int heightPx, float density,
                int radius, int contentInsetH, int contentInsetV, int contentWidth,
                int bandHeight, int topBarSidePadding) {
            this.mode = mode;
            this.enabled = enabled;
            this.deviceRound = deviceRound;
            this.roundUi = roundUi;
            this.specialPagesRound = specialPagesRound;
            this.widthPx = widthPx;
            this.heightPx = heightPx;
            this.density = density;
            this.radius = radius;
            this.contentInsetH = contentInsetH;
            this.contentInsetV = contentInsetV;
            this.contentWidth = contentWidth;
            this.bandHeight = bandHeight;
            this.topBarSidePadding = topBarSidePadding;
        }

        public int dp(float value) {
            return Math.round(value * density);
        }

        /** 居中内容列的四角最大出圆深度；≤0 表示四角都在圆内 */
        public float contentColumnDepth() {
            if (!roundUi || radius <= 0) return 0f;
            return RoundGeometry.cornerDepthForSize(contentWidth, bandHeight,
                    widthPx / 2, heightPx / 2, radius);
        }

        @Override
        public String toString() {
            return "ScreenProfile{mode=" + modeToString(mode)
                    + ", enabled=" + enabled
                    + ", deviceRound=" + deviceRound
                    + ", roundUi=" + roundUi
                    + ", " + widthPx + "x" + heightPx + "@" + density
                    + ", insetH=" + contentInsetH + ", insetV=" + contentInsetV
                    + ", contentWidth=" + contentWidth + ", band=" + bandHeight + '}';
        }
    }
}
