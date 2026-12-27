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
        assertTrue("设置开关滑块应是 CircleDrawable", thumb instanceof CircleDrawable);
        float density = context.getResources().getDisplayMetrics().density;
        assertEquals(Math.round(20f * density), thumb.getIntrinsicWidth());
        assertEquals(Math.round(20f * density), thumb.getIntrinsicHeight());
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
}
