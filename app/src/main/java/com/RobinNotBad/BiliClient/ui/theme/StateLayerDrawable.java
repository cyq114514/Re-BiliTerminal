package com.RobinNotBad.BiliClient.ui.theme;

import android.graphics.Canvas;
import android.graphics.ColorFilter;
import android.graphics.PixelFormat;
import android.graphics.Rect;
import android.graphics.drawable.Drawable;
import android.graphics.drawable.GradientDrawable;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;

/**
 * MD3 State Layer 的 Drawable 实现：在原有背景之上叠一层极淡的状态色。
 *
 * <p>为什么不直接用 {@code RippleDrawable}：项目大量页面是半透明玻璃卡片，系统的水波纹
 * 在低对比度底上要么看不见、要么切出方形边角（{@code RippleDrawable} 默认不跟随自定义形状）。
 * 这里复用同一个圆角规格自绘一层 overlay，视觉上就是 MD3 的 state layer。
 *
 * <p><b>状态优先级</b>（同时命中时取第一个）：
 * 禁用 → 按下 → 焦点 → 悬停 → 选中/勾选。
 *
 * <p>禁用态不画 overlay，而是把内容整体压到 38% 不透明度（与 MD3 "disabled content" 一致），
 * 这样玻璃卡片在禁用时仍然是"同一块玻璃"，不会突然变实。
 *
 * <p>线程模型：只在主线程操作（View 背景），字段无锁。
 */
public class StateLayerDrawable extends Drawable implements Drawable.Callback {

    private final Drawable content;
    private final GradientDrawable overlay;
    private final Rect bounds = new Rect();

    /** 状态层颜色（通常是 onSurface 或 accent），alpha 由本类按状态决定 */
    private int layerColor = 0xFFFFFFFF;
    /** 是否把"选中"也算作状态层（chip / segmented 用；普通按钮关掉） */
    private boolean selectedEnabled = true;
    /** 是否把"勾选"算作状态层（CheckBox 形态） */
    private boolean checkedEnabled = true;

    private int[] currentState = new int[0];

    public StateLayerDrawable(@NonNull Drawable content, float radiusPx) {
        this.content = content;
        overlay = new GradientDrawable();
        overlay.setShape(GradientDrawable.RECTANGLE);
        overlay.setCornerRadius(Math.max(0f, radiusPx));
        content.setCallback(this);
    }

    /** 状态层颜色（不含 alpha；alpha 由状态决定） */
    public void setLayerColor(int color) {
        int rgb = color & 0x00FFFFFF;
        if (rgb == (layerColor & 0x00FFFFFF)) return;
        layerColor = rgb;
        invalidateSelf();
    }

    public void setSelectedStateEnabled(boolean enabled) {
        selectedEnabled = enabled;
    }

    public void setCheckedStateEnabled(boolean enabled) {
        checkedEnabled = enabled;
    }

    public Drawable getContent() {
        return content;
    }

    // ------------------------------------------------------------------ 绘制

    @Override
    public void draw(@NonNull Canvas canvas) {
        boolean disabled = hasState(android.R.attr.state_enabled, false);
        content.setAlpha(disabled
                ? DesignTokens.STATE_DISABLED_CONTENT_ALPHA
                : 0xFF);
        content.draw(canvas);

        int alpha = layerAlpha(disabled);
        if (alpha <= 0) return;
        bounds.set(getBounds());
        overlay.setBounds(bounds);
        overlay.setColor((alpha << 24) | (layerColor & 0x00FFFFFF));
        overlay.draw(canvas);
    }

    private int layerAlpha(boolean disabled) {
        if (disabled) return 0;
        if (hasState(android.R.attr.state_pressed, true)) return DesignTokens.STATE_PRESSED_ALPHA;
        if (hasState(android.R.attr.state_focused, true)) return DesignTokens.STATE_FOCUSED_ALPHA;
        if (hasState(android.R.attr.state_hovered, true)) return DesignTokens.STATE_HOVERED_ALPHA;
        if (selectedEnabled && hasState(android.R.attr.state_selected, true)) {
            return DesignTokens.STATE_SELECTED_ALPHA;
        }
        if (checkedEnabled && hasState(android.R.attr.state_checked, true)) {
            return DesignTokens.STATE_SELECTED_ALPHA;
        }
        return 0;
    }

    /** 状态数组里是否含某个 attr；{@code expected} 为 false 时判断"该 attr 不存在" */
    private boolean hasState(int attr, boolean expected) {
        boolean found = false;
        for (int state : currentState) {
            if (state == attr) {
                found = true;
                break;
            }
        }
        return found == expected;
    }

    // ------------------------------------------------------------------ Drawable 转发

    @Override
    public boolean isStateful() {
        return true;
    }

    @Override
    protected boolean onStateChange(int[] state) {
        currentState = state == null ? new int[0] : state;
        invalidateSelf();
        return true;
    }

    @Override
    public void setBounds(int left, int top, int right, int bottom) {
        super.setBounds(left, top, right, bottom);
        content.setBounds(left, top, right, bottom);
    }

    @Override
    public void setBounds(@NonNull Rect rect) {
        super.setBounds(rect);
        content.setBounds(rect);
    }

    @Override
    public void setAlpha(int alpha) {
        //内容 alpha 由 draw() 按状态写；这里只记用户指定的整体 alpha
        content.setAlpha(alpha);
        invalidateSelf();
    }

    @Override
    public void setColorFilter(@Nullable ColorFilter colorFilter) {
        content.setColorFilter(colorFilter);
        invalidateSelf();
    }

    @Override
    public int getOpacity() {
        return PixelFormat.TRANSLUCENT;
    }

    @Override
    public int getIntrinsicWidth() {
        return content.getIntrinsicWidth();
    }

    @Override
    public int getIntrinsicHeight() {
        return content.getIntrinsicHeight();
    }

    @Override
    public boolean getPadding(@NonNull Rect padding) {
        return content.getPadding(padding);
    }

    @Override
    public void invalidateDrawable(@NonNull Drawable who) {
        invalidateSelf();
    }

    @Override
    public void scheduleDrawable(@NonNull Drawable who, @NonNull Runnable what, long when) {
        scheduleSelf(what, when);
    }

    @Override
    public void unscheduleDrawable(@NonNull Drawable who, @NonNull Runnable what) {
        unscheduleSelf(what);
    }
}
