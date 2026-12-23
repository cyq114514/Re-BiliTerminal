package com.RobinNotBad.BiliClient.ui.theme;

import android.animation.ValueAnimator;
import android.content.Context;
import android.content.res.Resources;
import android.os.Build;
import android.provider.Settings;
import android.view.animation.AccelerateDecelerateInterpolator;
import android.view.animation.DecelerateInterpolator;
import android.view.animation.Interpolator;

import androidx.core.view.animation.PathInterpolatorCompat;

import com.RobinNotBad.BiliClient.BiliTerminal;
import com.RobinNotBad.BiliClient.util.SharedPreferencesUtil;

/**
 * 设计 Token 的 Java 出口：尺寸、动效、状态层透明度。
 *
 * <p>为什么尺寸不全部搬进 {@code dimens.xml}：现有 XML 已经用 {@code @dimen/} 表达结构性尺寸，
 * 这里只补"新组件 / 新动效"需要的常量，避免为了统一而大规模改布局（会与另一个窗口的圆屏布局冲突）。
 *
 * <p><b>动效必须可被用户关掉</b>：设置里的「关闭界面过渡动画」({@link SharedPreferencesUtil#DISABLE_ANIMATION})
 * 打开时，所有 {@link #duration(int)} 返回 0，调用方据此直接落终态，不做动画。
 *
 * <p>所有常量与 DESIGN.md「动效规范」一节一一对应，改值请同步文档。
 */
public final class DesignTokens {

    // ---------------------------------------------------------------- 尺寸（dp）

    /** 玻璃卡片/输入框/按钮圆角（= @dimen/card_round_new） */
    public static final float RADIUS_CARD_DP = 10f;
    /** 胶囊 chip 圆角（= @dimen/radius_chip） */
    public static final float RADIUS_CHIP_DP = 14f;
    /** 角标圆角（= @dimen/badge_round） */
    public static final float RADIUS_BADGE_DP = 3f;
    /** 发丝描边（= @dimen/card_stroke_new） */
    public static final float STROKE_HAIRLINE_DP = 0.5f;

    /** Chip 视觉高度：低于 32dp 在手表上太矮，高于 32dp 会挤占列表 */
    public static final float CHIP_HEIGHT_DP = 28f;
    /** Chip 水平内边距 */
    public static final float CHIP_PADDING_H_DP = 10f;
    /** Segmented Button 视觉高度 */
    public static final float SEGMENT_HEIGHT_DP = 32f;
    /** 最小触摸目标（Wear/无障碍） */
    public static final float MIN_TOUCH_DP = 48f;

    /** 图标尺寸阶梯：列表行内 16、按钮内 18、顶栏 20、独立入口 24 */
    public static final float ICON_SMALL_DP = 16f;
    public static final float ICON_MEDIUM_DP = 18f;
    public static final float ICON_LARGE_DP = 20f;
    public static final float ICON_XLARGE_DP = 24f;

    /** 间距阶梯（沿用现有 2/4/6/8/10/12 序列，不新增手调值） */
    public static final float SPACE_XS_DP = 2f;
    public static final float SPACE_S_DP = 4f;
    public static final float SPACE_M_DP = 6f;
    public static final float SPACE_L_DP = 8f;
    public static final float SPACE_XL_DP = 12f;

    // ---------------------------------------------------------------- 排版（sp）

    /**
     * 字号阶梯：只登记 DESIGN.md「字号」收敛后的现状档位，不新增值。
     *
     * <p>布局 XML 沿用既有写法（全量回写违背最小改动），这里供 Java 自绘/新建组件取值；
     * 34sp 仅开屏光晕字一处，不设 token。
     */
    public static final float FONT_DISPLAY_SP = 24f;      // 开屏/大数字
    public static final float FONT_HEADLINE_SP = 20f;     // 一级标题
    public static final float FONT_TITLE_SP = 16f;        // 弹窗/区块标题
    public static final float FONT_BODY_SP = 14f;         // 正文主
    public static final float FONT_BODY_SMALL_SP = 13f;   // 正文/说明
    public static final float FONT_LABEL_SP = 12f;        // chip/次级正文（正文下限）
    public static final float FONT_MICRO_SP = 11f;        // 角标/次级 meta（仅角标与说明）
    public static final float FONT_BADGE_SP = 10f;        // 卡片角标专用

    // ---------------------------------------------------------------- 状态层透明度

    /** MD3 state layer：按下 */
    public static final int STATE_PRESSED_ALPHA = 0x1F;      // 12%
    /** 焦点（手表旋钮/键盘） */
    public static final int STATE_FOCUSED_ALPHA = 0x1F;      // 12%
    /** 悬停（部分手表/鼠标） */
    public static final int STATE_HOVERED_ALPHA = 0x14;      // 8%
    /** 选中/勾选 */
    public static final int STATE_SELECTED_ALPHA = 0x1F;     // 12%
    /** 禁用：内容整体降到该不透明度 */
    public static final int STATE_DISABLED_CONTENT_ALPHA = 0x61;  // 38%

    // ---------------------------------------------------------------- 动效

    /** 状态变化（按下/选中反馈），最快一档 */
    public static final int DURATION_STATE_MS = 120;
    /** 选中切换（chip / segmented 换色） */
    public static final int DURATION_SELECT_MS = 160;
    /** 弹窗/面板进入 */
    public static final int DURATION_ENTER_MS = 200;
    /** 弹窗/面板退出 */
    public static final int DURATION_EXIT_MS = 140;

    private DesignTokens() {
    }

    // ---------------------------------------------------------------- 工具

    public static int dp(Context context, float value) {
        if (context == null) return (int) value;
        return Math.round(value * context.getResources().getDisplayMetrics().density);
    }

    public static int dp(Resources resources, float value) {
        if (resources == null) return (int) value;
        return Math.round(value * resources.getDisplayMetrics().density);
    }

    /**
     * 动效时长：用户关掉界面动画时统一返回 0，调用方应直接落终态。
     *
     * @param durationMs {@link #DURATION_STATE_MS} 等常量
     */
    public static int duration(int durationMs) {
        try {
            if (SharedPreferencesUtil.getBoolean(SharedPreferencesUtil.DISABLE_ANIMATION, false)) return 0;
            //系统设置里关闭了"动画时长缩放"（开发选项/部分手表默认）时同样直接落终态，
            //否则页面会在动画首帧的位移/缩放状态下被检测或截图，看起来像控件被裁切
            if (Build.VERSION.SDK_INT >= 26 && !ValueAnimator.areAnimatorsEnabled()) return 0;
            Context appContext = BiliTerminal.context;
            if (appContext != null) {
                float systemScale = Settings.Global.getFloat(appContext.getContentResolver(),
                        Settings.Global.ANIMATOR_DURATION_SCALE, 1f);
                if (systemScale <= 0f) return 0;
            }
            //动画速度：50-150%，100 = 当前速度；夹紧越界值，避免脏 SP 让动画变成 0 或几十秒
            int scale = SharedPreferencesUtil.getInt(SharedPreferencesUtil.UI_ANIM_SCALE, 100);
            if (scale < 20) scale = 20;
            if (scale > 300) scale = 300;
            if (scale != 100) return Math.max(0, Math.round(durationMs * scale / 100f));
        } catch (Throwable ignored) {
            //SharedPreferences 还没初始化（Application.onCreate 之前）时按"开动画"处理
        }
        return durationMs;
    }

    /** 标准减速插值：MD3 emphasized-decelerate 的近似 */
    public static Interpolator decelerate() {
        return new DecelerateInterpolator(1.6f);
    }

    /** 状态变化用的对称插值 */
    public static Interpolator standard() {
        try {
            return PathInterpolatorCompat.create(0.2f, 0f, 0f, 1f);
        } catch (Throwable t) {
            //PathInterpolator 在极老设备上创建失败时退回平台插值
            return new AccelerateDecelerateInterpolator();
        }
    }
}
