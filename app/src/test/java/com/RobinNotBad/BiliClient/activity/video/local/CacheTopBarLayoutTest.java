package com.RobinNotBad.BiliClient.activity.video.local;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertTrue;

import android.content.Context;
import android.content.res.Configuration;
import android.view.LayoutInflater;
import android.view.View;
import android.widget.TextView;

import androidx.appcompat.view.ContextThemeWrapper;
import androidx.test.core.app.ApplicationProvider;

import com.RobinNotBad.BiliClient.R;
import com.RobinNotBad.BiliClient.ui.widget.CacheTopBar;

import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.annotation.Config;
import org.robolectric.annotation.GraphicsMode;

@RunWith(RobolectricTestRunner.class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = 33, qualifiers = "mdpi")
public class CacheTopBarLayoutTest {
    @Test
    public void narrowSquareKeepsWholeTitleWithCenteredClockAndLargeText() {
        assertWrapped(makeBar(false, true, 1.5f, 160));
    }

    @Test
    public void normalSquareKeepsActionsInlineAndReflowsWhenWidthChanges() {
        CacheTopBar bar = makeBar(false, false, 1f, 360);
        assertTrue(bar.findViewById(R.id.pageName).getRight() < bar.findViewById(R.id.local_sort_btn).getLeft());
        assertTrue(bar.findViewById(R.id.local_video_btn).getRight() < bar.findViewById(R.id.timeText).getLeft());
        measure(bar, 130);
        assertWrapped(bar);
        measure(bar, 360);
        assertTrue(bar.findViewById(R.id.local_video_btn).getRight() < bar.findViewById(R.id.timeText).getLeft());
    }

    @Test
    public void narrowRoundMovesBothActionsToSameRowAndKeepsTitleCentered() {
        CacheTopBar bar = makeBar(true, false, 1f, 134);
        assertWrapped(bar);
        View title = bar.findViewById(R.id.pageName);
        assertEquals(bar.getWidth() / 2, (title.getLeft() + title.getRight()) / 2, 1);
        assertEquals(bar.findViewById(R.id.local_sort_btn).getTop(), bar.findViewById(R.id.local_video_btn).getTop());
    }

    @Test
    public void audioModeDoesNotReserveAnActionsRow() {
        CacheTopBar bar = makeBar(true, false, 1f, 176);
        int cacheHeight = bar.getHeight();
        ((TextView) bar.findViewById(R.id.pageName)).setText("听歌模式");
        bar.findViewById(R.id.local_sort_btn).setVisibility(View.GONE);
        bar.findViewById(R.id.local_video_btn).setVisibility(View.GONE);
        measure(bar, 176);
        assertTrue(bar.getHeight() < cacheHeight);
    }

    private static void assertWrapped(CacheTopBar bar) {
        TextView title = bar.findViewById(R.id.pageName);
        assertNotNull(title.getCompoundDrawablesRelative()[0]);
        assertEquals(0, title.getLayout().getEllipsisCount(0));
        View sort = bar.findViewById(R.id.local_sort_btn);
        View video = bar.findViewById(R.id.local_video_btn);
        assertTrue(sort.getTop() >= title.getBottom() && video.getTop() >= title.getBottom());
        assertTrue(sort.getRight() <= video.getLeft() || sort.getBottom() <= video.getTop());
        assertTrue(video.getRight() <= bar.getWidth() && video.getBottom() <= bar.getHeight());
    }

    private static CacheTopBar makeBar(boolean round, boolean center, float fontScale, int width) {
        Context app = ApplicationProvider.getApplicationContext();
        Configuration cfg = new Configuration(app.getResources().getConfiguration());
        cfg.fontScale = fontScale;
        Context context = new ContextThemeWrapper(app.createConfigurationContext(cfg), R.style.Theme_BiliClient);
        View root = LayoutInflater.from(context).inflate(R.layout.activity_local_list, null);
        CacheTopBar bar = root.findViewById(R.id.top);
        ((TextView) bar.findViewById(R.id.pageName)).setText("缓存");
        ((TextView) bar.findViewById(R.id.timeText)).setText("22:22");
        bar.findViewById(R.id.local_sort_btn).setVisibility(View.VISIBLE);
        bar.findViewById(R.id.local_video_btn).setVisibility(View.VISIBLE);
        bar.setGeometry(round, center);
        measure(bar, width);
        return bar;
    }

    private static void measure(CacheTopBar bar, int width) {
        bar.measure(View.MeasureSpec.makeMeasureSpec(width, View.MeasureSpec.EXACTLY),
                View.MeasureSpec.makeMeasureSpec(0, View.MeasureSpec.UNSPECIFIED));
        bar.layout(0, 0, width, bar.getMeasuredHeight());
    }
}
