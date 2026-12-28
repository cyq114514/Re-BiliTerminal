package com.RobinNotBad.BiliClient.ui.widget;

import android.content.Context;
import android.content.res.ColorStateList;
import android.graphics.drawable.GradientDrawable;
import android.graphics.drawable.InsetDrawable;
import android.util.AttributeSet;

import androidx.core.graphics.ColorUtils;

import com.RobinNotBad.BiliClient.ui.theme.ThemeManager;
import com.RobinNotBad.BiliClient.util.SharedPreferencesUtil;
import com.google.android.material.switchmaterial.SwitchMaterial;

/** 保留原生开关的拖动、语义和整行点击，只替换轨道及滑块。 */
public final class SettingSwitch extends SwitchMaterial implements ThemeManager.OnThemeChangedListener {
    private static final int[][] STATES = {
            {-android.R.attr.state_enabled, android.R.attr.state_checked},
            {-android.R.attr.state_enabled},
            {android.R.attr.state_checked},
            {}
    };
    private final boolean modern;

    public SettingSwitch(Context context, AttributeSet attrs) {
        super(context, attrs);
        modern = SharedPreferencesUtil.getBoolean(SharedPreferencesUtil.NEW_UI_DESIGN, true);
        if (!modern) return;
        setUseMaterialThemeColors(false);
        setSwitchMinWidth(dp(36));
        setSwitchPadding(dp(6));
        setTrackDrawable(pill(36, 20));
        // SwitchCompat uses both padding and optical insets for the track and thumb travel.
        int inset = dp(3);
        setThumbDrawable(new InsetDrawable(new CircleDrawable(dp(14), android.graphics.Color.WHITE),
                inset, inset, inset, inset));
        onThemeChanged();
    }

    private int dp(int size) {
        return Math.round(size * getResources().getDisplayMetrics().density);
    }

    private GradientDrawable pill(int width, int height) {
        GradientDrawable shape = new GradientDrawable();
        shape.setSize(dp(width), dp(height));
        shape.setColor(android.graphics.Color.WHITE);
        shape.setCornerRadius(dp(height));
        return shape;
    }

    @Override public void onThemeChanged() {
        int accent = ThemeManager.getPrimary();
        int off = ThemeManager.getOnSurface();
        int track = ColorUtils.blendARGB(ThemeManager.getSurfaceVariant(), ThemeManager.getSecondary(), 0.28f);
        setThumbTintList(new ColorStateList(STATES, new int[]{
                ColorUtils.setAlphaComponent(accent, 97), ColorUtils.setAlphaComponent(off, 97), accent, off}));
        setTrackTintList(new ColorStateList(STATES, new int[]{
                ColorUtils.setAlphaComponent(track, 128), ColorUtils.setAlphaComponent(off, 34),
                track, ColorUtils.setAlphaComponent(off, 66)}));
    }

    @Override protected void onAttachedToWindow() {
        super.onAttachedToWindow();
        if (modern) {
            ThemeManager.addListener(this);
            onThemeChanged();
        }
    }

    @Override protected void onDetachedFromWindow() {
        if (modern) ThemeManager.removeListener(this);
        super.onDetachedFromWindow();
    }
}
