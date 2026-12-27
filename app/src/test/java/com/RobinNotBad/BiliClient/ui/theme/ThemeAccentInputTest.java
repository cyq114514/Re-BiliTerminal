package com.RobinNotBad.BiliClient.ui.theme;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNotNull;

import android.content.Context;
import android.content.res.ColorStateList;
import android.graphics.Color;
import android.graphics.drawable.GradientDrawable;
import android.view.View;
import android.widget.EditText;

import androidx.appcompat.view.ContextThemeWrapper;
import androidx.core.view.ViewCompat;
import androidx.test.core.app.ApplicationProvider;

import com.RobinNotBad.BiliClient.R;

import org.junit.After;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.annotation.Config;

/**
 * 自定义强调色覆盖输入框与纯色 shape：设置里的数值输入框聚焦/选中不再显示原版粉，
 * 半透明粉底保留 alpha 跟随主题。
 */
@RunWith(RobolectricTestRunner.class)
@Config(sdk = 33)
public class ThemeAccentInputTest {

    @After
    public void tearDown() {
        ThemeManager.resetToDefault();
    }

    @Test
    public void editTextHighlightAndDefaultUnderlineFollowCustomAccent() {
        ThemeManager.setSeed(0xFF3E8E86);
        int primary = ThemeManager.getPrimary();
        Context context = new ContextThemeWrapper(
                ApplicationProvider.getApplicationContext(), R.style.Theme_BiliClient);

        EditText edit = new EditText(context);
        edit.setText("1.5");
        ThemeApplier.apply(edit);

        // 选中高亮：主题色 + 30% alpha
        assertEquals((primary & 0x00FFFFFF) | 0x4D000000, edit.getHighlightColor());

        // 默认下划线背景：聚焦态 tint 换成主题色，且保持三态（禁用态半透明）
        ColorStateList tint = ViewCompat.getBackgroundTintList(edit);
        assertNotNull("默认输入框背景下划线应被设置 tint", tint);
        assertEquals(primary, tint.getColorForState(
                new int[]{android.R.attr.state_enabled, android.R.attr.state_focused}, 0));
        int disabled = tint.getColorForState(new int[]{-android.R.attr.state_enabled}, 0);
        assertEquals(0x61, Color.alpha(disabled));
    }

    @Test
    public void opaqueAndTranslucentPinkShapesFollowAccentPreservingShape() {
        ThemeManager.setSeed(0xFF3E8E86);
        int primary = ThemeManager.getPrimary();
        Context context = new ContextThemeWrapper(
                ApplicationProvider.getApplicationContext(), R.style.Theme_BiliClient);

        View opaque = new View(context);
        GradientDrawable pink = new GradientDrawable();
        pink.setShape(GradientDrawable.RECTANGLE);
        pink.setColor(0xFFFE679A);
        pink.setCornerRadius(12f);
        opaque.setBackground(pink);
        ThemeApplier.apply(opaque);
        GradientDrawable afterOpaque = (GradientDrawable) opaque.getBackground();
        assertEquals(primary, afterOpaque.getColor().getDefaultColor());
        assertEquals(12f, afterOpaque.getCornerRadius(), 0.01f);

        View translucent = new View(context);
        GradientDrawable pinkAlpha = new GradientDrawable();
        pinkAlpha.setShape(GradientDrawable.RECTANGLE);
        pinkAlpha.setColor(0x33FE679A);
        translucent.setBackground(pinkAlpha);
        ThemeApplier.apply(translucent);
        int color = ((GradientDrawable) translucent.getBackground()).getColor().getDefaultColor();
        assertEquals(0x33, Color.alpha(color));
        assertEquals(primary & 0x00FFFFFF, color & 0x00FFFFFF);
    }

    @Test
    public void otherColorsAreNotTouched() {
        ThemeManager.setSeed(0xFF3E8E86);
        Context context = new ContextThemeWrapper(
                ApplicationProvider.getApplicationContext(), R.style.Theme_BiliClient);
        View view = new View(context);
        GradientDrawable other = new GradientDrawable();
        other.setColor(0x80222222);
        view.setBackground(other);
        ThemeApplier.apply(view);
        assertEquals(0x80222222,
                ((GradientDrawable) view.getBackground()).getColor().getDefaultColor());
    }
}
