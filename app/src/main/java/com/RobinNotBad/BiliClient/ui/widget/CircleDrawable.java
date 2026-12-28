package com.RobinNotBad.BiliClient.ui.widget;

import android.content.Context;
import android.content.res.ColorStateList;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.ColorFilter;
import android.graphics.Paint;
import android.graphics.PixelFormat;
import android.graphics.PorterDuff;
import android.graphics.PorterDuffColorFilter;
import android.graphics.drawable.Drawable;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;
import androidx.core.graphics.drawable.TintAwareDrawable;

/**
 * 永远是正圆的 Drawable。
 *
 * <p>XML {@code <shape android:shape="oval">} 会按当前 bounds 拉伸：SeekBar 滑块在部分
 * ROM/版本上拿到的 bounds 不是正方形，圆点就被压成椭圆；{@code GradientDrawable} 的
 * {@code setCornerRadius} 同样会随宽高比失真。这里在 draw 时取 bounds 的最短边作直径，
 * 无论宿主给什么矩形 bounds 都只画正圆，并实现 tint 接口让 thumbTint / 主题色继续生效。
 */
public final class CircleDrawable extends Drawable implements TintAwareDrawable {

    private final Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final int intrinsicWidth;
    private final int intrinsicHeight;
    /** 最长可画直径；0 表示跟随 bounds 最短边 */
    private final int maxDiameter;
    private final int baseColor;
    private ColorStateList tintList;
    private PorterDuff.Mode tintMode = PorterDuff.Mode.SRC_IN;
    private ColorFilter colorFilter, tintFilter;
    private int alpha = 255;

    public CircleDrawable(int sizePx, int color) {
        this(sizePx, sizePx, color);
    }

    public CircleDrawable(int widthPx, int heightPx, int color) {
        this(widthPx, heightPx, 0, color);
    }

    /**
     * @param maxDiameterPx 圆心实际绘制直径上限，0 表示取 bounds 最短边。
     *                      用于"外框 20dp、圆点 14dp"这类带留白的滑块。
     */
    public CircleDrawable(int widthPx, int heightPx, int maxDiameterPx, int color) {
        intrinsicWidth = Math.max(1, widthPx);
        intrinsicHeight = Math.max(1, heightPx);
        maxDiameter = Math.max(0, maxDiameterPx);
        baseColor = color;
        paint.setStyle(Paint.Style.FILL);
    }

    @Override
    public void draw(@NonNull Canvas canvas) {
        int w = getBounds().width();
        int h = getBounds().height();
        if (w <= 0 || h <= 0) return;
        boolean tint = tintList != null && tintMode != null && colorFilter == null;
        boolean srcIn = tint && tintMode == PorterDuff.Mode.SRC_IN;
        int color = srcIn ? currentColor() : baseColor;
        paint.setColor(color);
        int opacity = Color.alpha(color) * alpha;
        if (srcIn) opacity = opacity * Color.alpha(baseColor) / 255;
        paint.setAlpha(opacity / 255);
        paint.setColorFilter(tint && !srcIn ? tintFilter : colorFilter);
        float diameter = Math.min(w, h);
        if (maxDiameter > 0) diameter = Math.min(diameter, maxDiameter);
        canvas.drawCircle(getBounds().exactCenterX(), getBounds().exactCenterY(), diameter * 0.5f, paint);
    }

    private int currentColor() {
        if (tintList == null) return baseColor;
        return tintList.getColorForState(getState(), tintList.getDefaultColor());
    }

    private void refreshFilter() {
        tintFilter = tintList != null && tintMode != null && tintMode != PorterDuff.Mode.SRC_IN
                ? new PorterDuffColorFilter(currentColor(), tintMode) : null;
        invalidateSelf();
    }

    @Override public boolean getPadding(@NonNull android.graphics.Rect padding) {
        if (maxDiameter <= 0) return super.getPadding(padding);
        int x = Math.max(0, (intrinsicWidth - maxDiameter) / 2);
        int y = Math.max(0, (intrinsicHeight - maxDiameter) / 2);
        padding.set(x, y, x, y);
        return x != 0 || y != 0;
    }

    @Override
    public int getIntrinsicWidth() {
        return intrinsicWidth;
    }

    @Override
    public int getIntrinsicHeight() {
        return intrinsicHeight;
    }

    @Override
    public boolean isStateful() {
        return tintList != null && tintList.isStateful();
    }

    @Override
    protected boolean onStateChange(int[] state) {
        if (tintList != null && tintList.isStateful()) {
            refreshFilter();
            return true;
        }
        return false;
    }

    @Override
    public void setAlpha(int alpha) {
        this.alpha = Math.max(0, Math.min(255, alpha));
        invalidateSelf();
    }

    @Override
    public int getAlpha() {
        return alpha;
    }

    @Override
    public void setColorFilter(@Nullable ColorFilter colorFilter) {
        this.colorFilter = colorFilter;
        invalidateSelf();
    }

    @Override
    public int getOpacity() {
        return PixelFormat.TRANSLUCENT;
    }

    @Override
    public void setTint(int tintColor) {
        setTintList(ColorStateList.valueOf(tintColor));
    }

    @Override
    public void setTintList(@Nullable ColorStateList tint) {
        tintList = tint;
        refreshFilter();
    }

    @Override
    public void setTintMode(@Nullable PorterDuff.Mode tintMode) {
        this.tintMode = tintMode;
        refreshFilter();
    }

    public PorterDuff.Mode getTintMode() {
        return tintMode;
    }
}
