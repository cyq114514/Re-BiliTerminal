package com.RobinNotBad.BiliClient.util;

import android.graphics.Rect;

/**
 * 圆屏几何：把"固定百分比"换成按内接圆计算的安全区。
 *
 * <p>384×384 的圆表上，内接正方形只有 271×271；水平 8% 内缩后的 324px 卡片，
 * 顶边落在 y=68 时四角已经在圆外。这里统一按"内容宽度 / 圆心半径"算内缩，
 * 供 BaseActivity、AdaptiveDialog、标题栏动作等共用，避免各页再各拍一个百分比。
 */
public final class RoundGeometry {

    private RoundGeometry() {
    }

    public static int radius(int widthPx, int heightPx) {
        return Math.min(widthPx, heightPx) / 2;
    }

    /**
     * 宽度已定时，居中矩形四角都能落在圆内的最大高度。
     *
     * @return px；宽度已经超过圆直径时返回 0
     */
    public static int maxHeightForWidth(int screenW, int screenH, int width) {
        int r = radius(screenW, screenH);
        int half = Math.min(width, screenW) / 2;
        int inner = r * r - half * half;
        if (inner <= 0) return 0;
        return (int) (2 * Math.sqrt(inner));
    }

    /**
     * 让宽度为 {@code width} 的居中矩形落在圆内，需要的上下内缩（取一侧）。
     *
     * <p>用于滚动列表：给列表底部留出这段 padding，最后一张卡片滚到底时四角仍在圆内。
     */
    public static int verticalInsetForWidth(int screenW, int screenH, int width) {
        int h = maxHeightForWidth(screenW, screenH, width);
        if (h <= 0) return radius(screenW, screenH);
        // The safe band is centred on the physical screen. On a tall rectangular
        // phone used with the forced-round preview the circle is centred too, so
        // the top/bottom inset must include the letterbox above/below the circle.
        // Round UP the half-difference: for a square watch this keeps the exact
        // previous radius - h/2 value (no regression for odd-height bands), while
        // never placing a corner just outside the circle due to integer flooring.
        // For a square round watch screenH == 2 * radius and this is unchanged.
        return Math.max(0, (screenH - h + 1) / 2);
    }

    /**
     * 矩形四角相对圆心的最大出圆深度（px）。大于 0 表示有角在圆外。
     */
    public static float maxCornerDepth(Rect rect, int centerX, int centerY, int radius) {
        if (rect == null || rect.isEmpty()) return 0f;
        float max = 0f;
        max = Math.max(max, (float) Math.hypot(rect.left - centerX, rect.top - centerY));
        max = Math.max(max, (float) Math.hypot(rect.right - centerX, rect.top - centerY));
        max = Math.max(max, (float) Math.hypot(rect.left - centerX, rect.bottom - centerY));
        max = Math.max(max, (float) Math.hypot(rect.right - centerX, rect.bottom - centerY));
        return max - radius;
    }

    /**
     * 居中矩形的四角最大出圆深度（px）。
     */
    public static float maxCornerDepth(int screenW, int screenH, int width, int height) {
        Rect rect = new Rect(
                (screenW - width) / 2, (screenH - height) / 2,
                (screenW + width) / 2, (screenH + height) / 2);
        return maxCornerDepth(rect, screenW / 2, screenH / 2, radius(screenW, screenH));
    }

    /**
     * 居中矩形的四角最大出圆深度，但不构造 {@link Rect}。
     *
     * <p>与 {@link #maxCornerDepth(Rect, int, int, int)} 同值，供滚动/布局回调这类
     * 可能被频繁调用的位置使用，避免每次 new Rect。
     */
    public static float cornerDepthForSize(float width, float height,
                                           int cx, int cy, int radius) {
        if (width <= 0f || height <= 0f) return 0f;
        float halfW = width / 2f;
        float halfH = height / 2f;
        // 四角对称：(±halfW, ±halfH) 到圆心的距离都相同，算一次即可
        float max = (float) Math.hypot(halfW, halfH);
        return max - radius;
    }

    /** 点相对圆心是否落在圆内（局部安全区判定，不分配对象） */
    public static boolean isInsideCircle(float x, float y, int cx, int cy, int radius) {
        if (radius <= 0) return false;
        float dx = x - cx;
        float dy = y - cy;
        return dx * dx + dy * dy <= (float) radius * radius;
    }

    /**
     * 反解：想让「居中内容列」在圆内始终保有一段高度为 {@code minBandRatio × 短边} 的
     * 完整可视带，这个列最多能有多宽。
     *
     * <p>由 {@code 2*sqrt(r²-(W/2)²) ≥ band} 解出 {@code W ≤ 2*sqrt(r²-(band/2)²)}。
     * 用途是替代「水平 12% 屏宽」这类固定百分比：屏幕一变宽/一变窄，百分比给出的列宽
     * 与圆弧的关系完全不成比例，而这里始终由几何关系决定。
     *
     * @param minBandRatio 可视带高度占屏幕短边的比例，取值 (0, 1]
     * @return px；参数非法时返回 0
     */
    public static int contentWidthForBand(int screenW, int screenH, float minBandRatio) {
        if (screenW <= 0 || screenH <= 0) return 0;
        if (minBandRatio <= 0f) return 0;
        if (minBandRatio > 1f) minBandRatio = 1f;
        int r = radius(screenW, screenH);
        if (r <= 0) return 0;
        double band = (double) Math.min(screenW, screenH) * minBandRatio;
        double halfBand = band / 2d;
        double inner = (double) r * r - halfBand * halfBand;
        if (inner <= 0d) return 0;
        int width = (int) (2d * Math.sqrt(inner));
        if (width > screenW) width = screenW;
        return Math.max(0, width);
    }

    /**
     * 圆的内接正方形要求四边各让出多少 px：{@code (1 - 1/√2) / 2 × 直径 ≈ 0.1464 × 直径}。
     *
     * <p>用于「整屏铺满」的页面（计算器伪装那种 4×4 键盘）：只有内容整体收进内接正方形，
     * 四个角的按键才真的落在圆内、点得到。380 直径上约 56px，比「界面边距」5% 的 19px 大得多。
     *
     * @param diameterPx 圆直径（屏幕短边）
     * @return px；参数非法时返回 0
     */
    public static int inscribedInsetPx(int diameterPx) {
        if (diameterPx <= 0) return 0;
        double inset = diameterPx * (1d - 1d / Math.sqrt(2d)) / 2d;
        return (int) Math.ceil(inset);
    }

    /**
     * 圆屏 + 上下内缩时，详情英雄区（封面 1.6:1 + 其下标题）仍能完整落在内接圆内的最大列宽。
     *
     * <p>视频详情简介页套用 {@code ScreenCenterScroll} 固定内缩后，内容整体下推，英雄区随之下移；
     * 若不收窄列宽，封面/时长/标题的下边两角会顶出圆弧，违背圆屏冒烟 {@code videoDetailPage} 的
     * 可见性断言。这里在给定英雄区实际顶部位置下反解出「四角都在圆内」的最大宽度，供页面把
     * 英雄区宽度收口到该值——既让内缩真正生效，又保证控件可见，两者兼得。
     *
     * <p>模型：英雄区水平居中，宽 {@code w}；封面高 {@code w / coverRatio}，标题块高
     * {@code titleBlockPx}；顶边 y=heroTopPx（相对屏幕/Decor 顶部，已含内缩、顶栏与各项边距），
     * 底边 y=heroTopPx + w/coverRatio + titleBlockPx。约束是四角到圆心的距离 ≤ 半径 + 容差。
     * w 同时出现在宽与高里，用二分求满足约束的最大整数宽。
     *
     * @param heroTopPx 英雄区封面顶部相对屏幕顶端的 y（px）
     * @param coverRatio 封面宽高比（1.6:1 传 1.6f）
     * @param titleBlockPx 标题块高度（上边距 + 标题行高，px）
     * @param tolerancePx 允许的出圆容差（px，测试口径通常 2dp）
     * @return 满足约束的最大列宽（px）；无解返回 0，由调用方退回默认列宽
     */
    public static int heroWidthForInset(int screenW, int screenH, int heroTopPx,
                                        float coverRatio, int titleBlockPx, int tolerancePx) {
        if (screenW <= 0 || screenH <= 0) return 0;
        if (coverRatio <= 0f || Float.isNaN(coverRatio)) return 0;
        int r = radius(screenW, screenH);
        double cx = screenW / 2d, cy = screenH / 2d;
        int lo = 1, hi = screenW, best = 0;
        double limit = r + Math.max(0, tolerancePx);
        while (lo <= hi) {
            int w = (lo + hi) >>> 1;
            double top = heroTopPx;
            double bottom = heroTopPx + w / coverRatio + titleBlockPx;
            double dy = Math.max(Math.abs(top - cy), Math.abs(bottom - cy));
            double dist = Math.sqrt((w / 2d) * (w / 2d) + dy * dy);
            if (dist <= limit) {
                best = w;
                lo = w + 1;
            } else {
                hi = w - 1;
            }
        }
        return best;
    }
}
