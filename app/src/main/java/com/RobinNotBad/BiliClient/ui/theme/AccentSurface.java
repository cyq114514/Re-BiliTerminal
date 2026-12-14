package com.RobinNotBad.BiliClient.ui.theme;

import android.graphics.drawable.GradientDrawable;
import android.view.View;
import android.widget.ImageView;
import android.widget.TextView;

import androidx.core.graphics.ColorUtils;

/** 互关徽章与播放胶囊的前景和底色一起更新，列表回收后不再监听。 */
public final class AccentSurface implements View.OnAttachStateChangeListener, ThemeManager.OnThemeChangedListener {
    private final View surface;
    private final TextView label;
    private final ImageView icon;

    public static void bindBadge(TextView badge) {
        if (badge != null) new AccentSurface(badge, badge, null);
    }

    public static void bindCapsule(View capsule, int labelId, int iconId) {
        new AccentSurface(capsule, capsule.findViewById(labelId), capsule.findViewById(iconId));
    }

    private AccentSurface(View surface, TextView label, ImageView icon) {
        this.surface = surface;
        this.label = label;
        this.icon = icon;
        surface.addOnAttachStateChangeListener(this);
        if (surface.isAttachedToWindow()) onViewAttachedToWindow(surface);
    }

    @Override
    public void onViewAttachedToWindow(View view) {
        ThemeManager.addListener(this);
        onThemeChanged();
    }

    @Override
    public void onViewDetachedFromWindow(View view) {
        ThemeManager.removeListener(this);
    }

    @Override
    public void onThemeChanged() {
        int accent = ThemeManager.getPrimary();
        int foreground = ThemeManager.getOnPrimaryText();
        int fill = accent;
        if (icon != null) {
            // 胶囊可覆盖任意壁纸。只有在黑白两端都可读时才保留原来的 85% 底色。
            int translucent = ColorUtils.setAlphaComponent(accent, 0xD9);
            if (ReColorScheme.contrastRatio(foreground, ColorUtils.compositeColors(translucent, 0xFF000000)) >= 4.5
                    && ReColorScheme.contrastRatio(foreground, ColorUtils.compositeColors(translucent, 0xFFFFFFFF)) >= 4.5) {
                fill = translucent;
            }
            icon.setColorFilter(foreground);
        }
        ((GradientDrawable) surface.getBackground().mutate()).setColor(fill);
        label.setTextColor(foreground);
    }
}
