package com.RobinNotBad.BiliClient.ui.widget.recycler;

import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.ColorFilter;
import android.graphics.Paint;
import android.graphics.PixelFormat;
import android.graphics.Rect;
import android.graphics.drawable.Drawable;
import androidx.annotation.NonNull;
import androidx.annotation.Nullable;

/**
 * 屏幕正中滚动留白区的示例 tips 绘制层（列表背景包装 drawable）。
 *
 * <p>正中滚动给列表加 top/bottom padding（clipToPadding=false）把首/末卡片推到屏幕中心，
 * 由此在上下留出空白。本 Drawable 包住原背景：先绘制原背景，再在上下 padding 区居中画一行
 * 半透明示例文字占位，避免留白太空旷。文字画在内容之下，卡片滚入留白区时自然盖住它。
 *
 * <p>纯绘制逻辑集中在 {@link #drawTips(Canvas, Rect, int, int, Paint, String, String)}，
 * 便于单测钉死「有留白才画、位置在 padding 区中央」的行为。
 */
public class CenterGapTipsDrawable extends Drawable {

    /** 顶部留白示例文字（占位，后续可替换为真实 tips）。 */
    public static final String DEFAULT_TOP_TIP = "示例文字 · 向上探索更多";
    /** 底部留白示例文字（占位）。 */
    public static final String DEFAULT_BOTTOM_TIP = "示例文字 · 向下发现更多";

    private final Drawable original;
    private final Paint textPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final String topTip;
    private final String bottomTip;
    private int topGap, bottomGap;

    public CenterGapTipsDrawable(@Nullable Drawable original) {
        this(original, DEFAULT_TOP_TIP, DEFAULT_BOTTOM_TIP, 1f);
    }

    public CenterGapTipsDrawable(@Nullable Drawable original, String topTip, String bottomTip) {
        this(original, topTip, bottomTip, 1f);
    }

    /** density 用于把字号从 sp 折算成 px，避免高密度圆屏上文字小到看不见。 */
    public CenterGapTipsDrawable(@Nullable Drawable original, String topTip, String bottomTip,
                                 float density) {
        this.original = original;
        this.topTip = topTip;
        this.bottomTip = bottomTip;
        textPaint.setColor(Color.argb(120, 235, 224, 226));
        textPaint.setTextAlign(Paint.Align.CENTER);
        float d = density > 0f ? density : 1f;
        textPaint.setTextSize(14f * d); // 约 14sp
    }

    /** 由 ScreenCenterScroll 在施加 padding 时同步留白高度，供 draw 使用。 */
    public void setGaps(int topGap, int bottomGap) {
        this.topGap = topGap;
        this.bottomGap = bottomGap;
        invalidateSelf();
    }

    @Override
    public void draw(@NonNull Canvas canvas) {
        Rect b = getBounds();
        if (original != null) {
            original.setBounds(b);
            original.draw(canvas);
        }
        drawTips(canvas, b, topGap, bottomGap, textPaint, topTip, bottomTip);
    }

    /**
     * 纯绘制：在 top/bottom 留白区中央画示例文字。topPad/bottomPad<=0 时对应侧不画。
     */
    public static void drawTips(@NonNull Canvas canvas, @NonNull Rect bounds,
                                int topPad, int bottomPad,
                                @NonNull Paint paint, String topTip, String bottomTip) {
        int cx = bounds.left + bounds.width() / 2;
        Paint.FontMetrics fm = paint.getFontMetrics();
        float baselineOffset = (fm.ascent + fm.descent) / 2f;
        if (topPad > 0 && topTip != null && !topTip.isEmpty()) {
            float y = topBaselineY(bounds.top, topPad, baselineOffset);
            canvas.drawText(topTip, cx, y, paint);
        }
        if (bottomPad > 0 && bottomTip != null && !bottomTip.isEmpty()) {
            float y = bottomBaselineY(bounds.bottom, bottomPad, baselineOffset);
            canvas.drawText(bottomTip, cx, y, paint);
        }
    }

    /** 顶部留白文字基线 y（留白区竖直中点），纯函数便于单测。 */
    public static float topBaselineY(int boundsTop, int topPad, float baselineOffset) {
        return boundsTop + topPad / 2f - baselineOffset;
    }

    /** 底部留白文字基线 y（留白区竖直中点），纯函数便于单测。 */
    public static float bottomBaselineY(int boundsBottom, int bottomPad, float baselineOffset) {
        return boundsBottom - bottomPad / 2f - baselineOffset;
    }

    @Override public void setAlpha(int alpha) { if (original != null) original.setAlpha(alpha); }
    @Override public void setColorFilter(@Nullable ColorFilter cf) { if (original != null) original.setColorFilter(cf); }
    @Override public int getOpacity() { return original != null ? original.getOpacity() : PixelFormat.TRANSLUCENT; }

    public Drawable getOriginal() { return original; }
    public String getTopTip() { return topTip; }
    public String getBottomTip() { return bottomTip; }
}
