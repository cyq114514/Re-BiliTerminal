package com.RobinNotBad.BiliClient.ui.widget;

import android.content.Context;
import android.graphics.Color;
import android.util.AttributeSet;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;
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
 * <p>做法：构造时把进度圆底设为透明；新版美学下圆环走 {@link ThemeManager#getPrimary()}
 * 并监听换色（旧版主题保持平台默认白色圆环，观感与改造前一致）。
 * 不新增绘制、不改变测量/触摸逻辑；Activity 里的 {@code SwipeRefreshLayout} 类型仍然成立。
 */
public class ReSwipeRefreshLayout extends SwipeRefreshLayout
        implements ThemeManager.OnThemeChangedListener {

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
        // 透明圆底：只留主题色圆环。API19 也走 support 库的 setBackgroundColor 实现。
        setProgressBackgroundColorSchemeColor(Color.TRANSPARENT);
        applyThemeColor();
        startListening();
    }

    private void applyThemeColor() {
        try {
            if (SharedPreferencesUtil.getBoolean(SharedPreferencesUtil.NEW_UI_DESIGN, true)) {
                setColorSchemeColors(ThemeManager.getPrimary());
            }
        } catch (Throwable ignored) {
            //主题未初始化时保持平台默认色：颜色不跟随不应连累刷新
        }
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