package com.RobinNotBad.BiliClient.ui.widget;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertTrue;

import android.content.Context;
import android.graphics.drawable.Drawable;
import android.view.LayoutInflater;
import android.view.View;
import android.widget.SeekBar;

import androidx.appcompat.view.ContextThemeWrapper;
import androidx.test.core.app.ApplicationProvider;

import com.RobinNotBad.BiliClient.R;
import com.RobinNotBad.BiliClient.util.RoundPlayerUi;

import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.annotation.Config;

/** 设置开关 / 圆屏进度条的滑块必须是自绘正圆，不再用会被拉伸成椭圆的 oval shape。 */
@RunWith(RobolectricTestRunner.class)
@Config(sdk = 33)
public class CircleThumbTest {

    private static Context themed() {
        return new ContextThemeWrapper(
                ApplicationProvider.getApplicationContext(), R.style.Theme_BiliClient);
    }

    @Test
    public void settingSwitchUsesCircleDrawableThumb() {
        Context context = themed();
        View row = LayoutInflater.from(context).inflate(R.layout.cell_setting_switch, null);
        SettingSwitch sw = row.findViewById(R.id.setting_switch);
        assertNotNull(sw);
        Drawable thumb = sw.getThumbDrawable();
        assertTrue(thumb instanceof android.graphics.drawable.InsetDrawable);
        assertTrue("设置开关滑块应是 CircleDrawable",
                ((android.graphics.drawable.InsetDrawable) thumb).getDrawable() instanceof CircleDrawable);
        float density = context.getResources().getDisplayMetrics().density;
        int outer = Math.round(14f * density) + 2 * Math.round(3f * density);
        assertEquals(outer, thumb.getIntrinsicWidth());
        assertEquals(outer, thumb.getIntrinsicHeight());
    }

    @Test
    public void roundPlayerSeekBarReplacesThumbWithCircleDrawable() {
        Context context = themed();
        SeekBar bar = new SeekBar(context);
        RoundPlayerUi.styleRoundSeekBar(bar);
        assertTrue("圆屏进度条滑块应是 CircleDrawable", bar.getThumb() instanceof CircleDrawable);
        assertNotNull(bar.getThumbTintList());
    }

    @Test
    public void highEnergyProgressBarUsesCircleDrawableThumb() {
        Context context = themed();
        HighEnergyProgressBar bar = new HighEnergyProgressBar(context);
        assertTrue("播放器进度条滑块应是 CircleDrawable，避免非方形 bounds 拉成椭圆",
                bar.getThumb() instanceof CircleDrawable);
        float density = context.getResources().getDisplayMetrics().density;
        assertEquals(Math.round(14f * density), bar.getThumb().getIntrinsicWidth());

        // 分段条模式按设计仍覆盖为 4dp x 14dp 圆角矩形把手
        HighEnergyProgressBar segmented = new HighEnergyProgressBar(context);
        segmented.useSegmentedTrack();
        assertNotNull(segmented.getThumb());
        assertTrue(!(segmented.getThumb() instanceof CircleDrawable));
    }

    @Test public void roundSeekBarRetainsStatefulTints() {
        SeekBar bar = new SeekBar(themed());
        android.content.res.ColorStateList states = new android.content.res.ColorStateList(new int[][]{
                {-android.R.attr.state_enabled}, {android.R.attr.state_pressed}, {}
        }, new int[]{0x41223344, 0xff112233, 0xff445566});
        bar.setThumbTintList(states);
        bar.setProgressTintList(states);
        RoundPlayerUi.styleRoundSeekBar(bar);
        assertEquals(0x41223344, bar.getThumbTintList().getColorForState(new int[]{}, 0));
        assertEquals(0xff112233, bar.getProgressTintList().getColorForState(
                new int[]{android.R.attr.state_enabled, android.R.attr.state_pressed}, 0));
    }

    @Test @org.robolectric.annotation.GraphicsMode(org.robolectric.annotation.GraphicsMode.Mode.NATIVE)
    public void switchPreservesOldMeasuredWidthAndBothPhysicalEndpoints() {
        try (var window = org.robolectric.Robolectric.buildActivity(android.app.Activity.class).setup()) {
            android.app.Activity host = window.get();
            Context context = new ContextThemeWrapper(host, R.style.Theme_BiliClient);
            android.widget.LinearLayout container = new android.widget.LinearLayout(context);
            container.setOrientation(android.widget.LinearLayout.VERTICAL);
            host.setContentView(container);
            verifyEndpoints(context, container);
        }
    }

    private void verifyEndpoints(Context context, android.widget.LinearLayout container) {
        float density = context.getResources().getDisplayMetrics().density;
        int inset = Math.round(3 * density), dot = Math.round(14 * density);
        SettingSwitch before = new SettingSwitch(context, null);
        SettingSwitch after = new SettingSwitch(context, null);
        android.graphics.drawable.GradientDrawable old = new android.graphics.drawable.GradientDrawable();
        old.setSize(dot, dot);
        old.setColor(android.graphics.Color.WHITE);
        before.setThumbDrawable(new android.graphics.drawable.InsetDrawable(old, inset, inset, inset, inset));
        for (SettingSwitch sw : new SettingSwitch[]{before, after}) {
            sw.setShowText(false);
            sw.setText("");
            sw.setPadding(0, 0, 0, 0);
            sw.setMinWidth(0);
            sw.setMinimumWidth(0);
            container.addView(sw, new android.widget.LinearLayout.LayoutParams(-2, -2));
        }
        org.robolectric.Shadows.shadowOf(android.os.Looper.getMainLooper()).idle();
        assertTrue(after.isAttachedToWindow());
        container.measure(0, 0);
        container.layout(0, 0, container.getMeasuredWidth(), container.getMeasuredHeight());
        assertEquals(before.getMeasuredWidth(), after.getMeasuredWidth());
        assertEquals(before.getMeasuredHeight(), after.getMeasuredHeight());
        android.graphics.Rect padding = new android.graphics.Rect();
        assertTrue(after.getThumbDrawable().getPadding(padding));
        assertEquals(new android.graphics.Rect(inset,inset,inset,inset), padding);
        assertEquals(dot, after.getThumbDrawable().getIntrinsicWidth()-padding.left-padding.right);
        int previousX = -1;
        for (int i = 0; i < 2; i++) {
            android.graphics.Bitmap image = android.graphics.Bitmap.createBitmap(after.getWidth(), after.getHeight(),
                    android.graphics.Bitmap.Config.ARGB_8888);
            before.setChecked(i == 1);
            before.jumpDrawablesToCurrentState();
            android.graphics.Bitmap reference = android.graphics.Bitmap.createBitmap(
                    before.getWidth(), before.getHeight(), android.graphics.Bitmap.Config.ARGB_8888);
            before.draw(new android.graphics.Canvas(reference));
            after.jumpDrawablesToCurrentState();
            after.draw(new android.graphics.Canvas(image));
            android.graphics.Rect bounds = after.getThumbDrawable().getBounds();
            int x = bounds.centerX(), y = bounds.centerY();
            android.graphics.Rect oldBounds = before.getThumbDrawable().getBounds();
            assertEquals(oldBounds.centerX(), x);
            assertEquals(oldBounds.centerY(), y);
            assertEquals(before.getTrackDrawable().getBounds(), after.getTrackDrawable().getBounds());
            reference.recycle();
            assertTrue(x > previousX);
            previousX = x;
            int expected = after.getThumbTintList().getColorForState(after.getDrawableState(), 0);
            assertEquals(expected, image.getPixel(x, y));
            long now = android.os.SystemClock.uptimeMillis();
            for (int action : new int[]{android.view.MotionEvent.ACTION_DOWN, android.view.MotionEvent.ACTION_UP}) {
                android.view.MotionEvent event = android.view.MotionEvent.obtain(now, now + action * 30L, action, x, y, 0);
                try { assertTrue(after.dispatchTouchEvent(event)); } finally { event.recycle(); }
            }
            // View posts its click to the attached handler after ACTION_UP.
            org.robolectric.Shadows.shadowOf(android.os.Looper.getMainLooper()).idle();
            assertEquals(i == 0, after.isChecked());
            image.recycle();
        }
    }
}
