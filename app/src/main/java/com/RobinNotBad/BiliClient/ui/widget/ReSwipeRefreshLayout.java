package com.RobinNotBad.BiliClient.ui.widget;

import android.content.Context;
import android.graphics.Color;
import android.os.Build;
import android.util.AttributeSet;
import android.view.ViewConfiguration;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;
import androidx.core.graphics.ColorUtils;
import androidx.swiperefreshlayout.widget.SwipeRefreshLayout;

import com.RobinNotBad.BiliClient.ui.theme.ThemeManager;
import com.RobinNotBad.BiliClient.util.SharedPreferencesUtil;

/**
 * 全站下拉刷新容器：只修正指示器的视觉，不改刷新行为。
 *
 * <p>为什么需要：{@link SwipeRefreshLayout} 的进度圈默认带一层**不透明白色圆底**；
 * 之前各页只调了 {@code setColorSchemeColors()}（圆环颜色），没有改圆底，
 * 于是刷新时看到的是「白色实心圆 + 一个小色点」——在氛围背景/深色列表上非常刺眼，
 * 关闭系统动画或弱网首帧时最明显（2026-11-28 手机 AVD 截图复现）。
 *
 * <p>Android 5.0+ 保持透明圆底。旧系统的 AndroidX 进度圈由旧版绘制路径渲染，
 * 留下深色实底和高对比圆环，避免透明圆底、暗色强调色或缩放进场首帧看起来完全没有提示。
 * 不改变列表滚动和刷新回调；Activity 里的 {@code SwipeRefreshLayout} 类型仍然成立。
 */
public class ReSwipeRefreshLayout extends SwipeRefreshLayout
        implements ThemeManager.OnThemeChangedListener {

    private static final int LEGACY_DISC_COLOR = 0xFF262626;
    private static final double MIN_INDICATOR_CONTRAST = 3.0;

    private boolean listening;

    public ReSwipeRefreshLayout(@NonNull Context context) {
        super(context);
        init();
    }

    public ReSwipeRefreshLayout(@NonNull Context context, @Nullable AttributeSet attrs) {
        super(context, attrs);
        init();
    }

    private void init() {
        boolean legacy = Build.VERSION.SDK_INT < Build.VERSION_CODES.LOLLIPOP;
        setProgressBackgroundColorSchemeColor(legacy ? LEGACY_DISC_COLOR : Color.TRANSPARENT);
        if (legacy) setColorSchemeColors(Color.WHITE);
        applyThemeColor();
        startListening();
    }

    @Override
    protected void onSizeChanged(int w, int h, int oldw, int oldh) {
        super.onSizeChanged(w, h, oldw, oldh);
        if (android.os.Build.VERSION.SDK_INT < android.os.Build.VERSION_CODES.LOLLIPOP && h > 0) {
            // AndroidX's non-nested touch path counts half the finger travel after touch slop.
            // 64dp can exceed the reachable pull on a scaled 240px watch, especially on an
            // empty/error page without a scrolling child. Keep its normal distance on tall views.
            // Do not reposition/reset the indicator or interfere with nested scroll dispatch.
            int slop = ViewConfiguration.get(getContext()).getScaledTouchSlop();
            setDistanceToTriggerSync(legacyPullDistance(getProgressViewEndOffset(), h, slop));
        }
    }

    static int legacyPullDistance(int normal, int height, int slop) {
        // For compact views a deliberate pull spanning just over half of the viewport suffices.
        return Math.min(normal, Math.max(slop + 1, (height - 2 * slop) / 4));
    }

    private void applyThemeColor() {
        try {
            if (SharedPreferencesUtil.getBoolean(SharedPreferencesUtil.NEW_UI_DESIGN, true)) {
                setColorSchemeColors(ThemeManager.getPrimary());
            } else if (Build.VERSION.SDK_INT < Build.VERSION_CODES.LOLLIPOP) {
                setColorSchemeColors(Color.WHITE);
            }
        } catch (Throwable ignored) {
            //主题未初始化时保持平台默认色：颜色不跟随不应连累刷新
        }
    }

    @Override
    public void setColorSchemeColors(int... colors) {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.LOLLIPOP && colors.length > 0) {
            // Some pages still set the accent explicitly, so keep the fallback on this path too.
            colors = colors.clone();
            for (int i = 0; i < colors.length; i++) colors[i] = readableLegacyColor(colors[i]);
        }
        super.setColorSchemeColors(colors);
    }

    static int readableLegacyColor(int accent) {
        return ColorUtils.calculateContrast(accent, LEGACY_DISC_COLOR) >= MIN_INDICATOR_CONTRAST
                ? accent : Color.WHITE;
    }

    private void startListening() {
        if (listening) return;
        ThemeManager.addListener(this);
        listening = true;
    }

    @Override
    public void onThemeChanged() {
        applyThemeColor();
    }

    @Override
    protected void onAttachedToWindow() {
        super.onAttachedToWindow();
        //detach 时移除了监听；重新挂回（页面回栈、decor 重建）要补回来
        startListening();
    }

    @Override
    protected void onDetachedFromWindow() {
        ThemeManager.removeListener(this);
        listening = false;
        super.onDetachedFromWindow();
    }
}