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

        EditText edit = android.view.LayoutInflater.from(context)
                .inflate(R.layout.cell_setting_input, null).findViewById(R.id.setting_input_edittext);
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

    @Test public void customInsetAndStateListsStayIntact() {
        ThemeManager.setSeed(0xFF3E8E86);
        Context context = new ContextThemeWrapper(
                ApplicationProvider.getApplicationContext(), R.style.Theme_BiliClient);
        EditText input = android.view.LayoutInflater.from(context)
                .inflate(R.layout.cell_setting_input, null).findViewById(R.id.setting_input_edittext);
        android.graphics.drawable.InsetDrawable custom = new android.graphics.drawable.InsetDrawable(
                new android.graphics.drawable.ColorDrawable(Color.BLUE), 3);
        input.setBackground(custom);
        ColorStateList prior = ViewCompat.getBackgroundTintList(input);
        ThemeApplier.apply(input);
        org.junit.Assert.assertSame(custom, input.getBackground());
        org.junit.Assert.assertSame(prior, ViewCompat.getBackgroundTintList(input));

        ColorStateList colors = new ColorStateList(new int[][]{
                {-android.R.attr.state_enabled}, {android.R.attr.state_pressed}, {}
        }, new int[]{0x41fe679a, Color.RED, 0xfffe679a});
        ViewCompat.setBackgroundTintList(input, colors);
        input.setTextColor(colors);
        ThemeApplier.apply(input);
        org.junit.Assert.assertSame(colors, ViewCompat.getBackgroundTintList(input));
        org.junit.Assert.assertSame(colors, input.getTextColors());
    }

    @Test public void sameViewsChangeTwiceAndRestoreOwnedAccentsOnly() {
        Context context = new ContextThemeWrapper(ApplicationProvider.getApplicationContext(), R.style.Theme_BiliClient);
        EditText input = android.view.LayoutInflater.from(context)
                .inflate(R.layout.cell_setting_input, null).findViewById(R.id.setting_input_edittext);
        int highlight = input.getHighlightColor();
        android.graphics.drawable.Drawable cursor = input.getTextCursorDrawable();
        ColorStateList original = ViewCompat.getBackgroundTintList(input);
        GradientDrawable shape = new GradientDrawable();
        shape.setColor(0x33fe679a);
        View chip = new View(context);
        chip.setBackground(shape);
        for (int seed : new int[]{0xff3388aa, 0xff9b6820}) {
            ThemeManager.setSeed(seed);
            int primary = ThemeManager.getPrimary();
            ThemeApplier.apply(chip);
            ThemeApplier.apply(input);
            assertEquals(0x33000000 | (primary & 0xffffff), shape.getColor().getDefaultColor());
            assertEquals(0x4d000000 | (primary & 0xffffff), input.getHighlightColor());
            assertEquals(primary, ViewCompat.getBackgroundTintList(input).getColorForState(
                    new int[]{android.R.attr.state_enabled, android.R.attr.state_focused}, 0));
        }
        ThemeManager.resetToDefault();
        ThemeApplier.apply(chip);
        ThemeApplier.apply(input);
        assertEquals(0x33fe679a, shape.getColor().getDefaultColor());
        assertEquals(highlight, input.getHighlightColor());
        org.junit.Assert.assertSame(cursor, input.getTextCursorDrawable());
        org.junit.Assert.assertSame(original, ViewCompat.getBackgroundTintList(input));

        ThemeManager.setSeed(0xff3388aa);
        ThemeApplier.apply(input);
        ThemeApplier.apply(chip);
        ColorStateList foreign = new ColorStateList(new int[][]{{android.R.attr.state_pressed}, {}},
                new int[]{Color.GREEN, Color.BLUE});
        ViewCompat.setBackgroundTintList(input, foreign);
        input.setHighlightColor(Color.GREEN);
        shape.setColor(foreign);
        ThemeManager.setSeed(0xff9b6820);
        ThemeApplier.apply(input);
        ThemeApplier.apply(chip);
        ThemeManager.resetToDefault();
        ThemeApplier.apply(input);
        ThemeApplier.apply(chip);
        org.junit.Assert.assertSame(foreign, ViewCompat.getBackgroundTintList(input));
        org.junit.Assert.assertSame(foreign, shape.getColor());
        assertEquals(Color.GREEN, input.getHighlightColor());
    }
}
