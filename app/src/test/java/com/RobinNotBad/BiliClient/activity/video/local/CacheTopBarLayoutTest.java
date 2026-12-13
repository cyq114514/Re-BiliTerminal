package com.RobinNotBad.BiliClient.activity.video.local;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertTrue;

import android.content.Context;
import android.content.res.Configuration;
import android.view.LayoutInflater;
import android.view.MotionEvent;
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
    public void veryNarrowSquareKeepsFullLabelsAndTheirOwnTouchTargetsAtLargeFont() {
        CacheTopBar bar = makeBar(false, false, 2f, 96);
        assertWrapped(bar);
        TextView title = bar.findViewById(R.id.pageName);
        TextView sort = bar.findViewById(R.id.local_sort_btn);
        TextView video = bar.findViewById(R.id.local_video_btn);
        // InstanceActivity binds the menu click to the title's enclosing toolbar.
        bar.setOnClickListener(v -> {});
        sort.setOnClickListener(v -> {});
        video.setOnClickListener(v -> {});
        assertTouchTarget(bar, title, bar);
        assertTouchTarget(bar, sort, sort);
        assertTouchTarget(bar, video, video);

        measure(bar, 360);
        assertFullLabel(sort);
        assertFullLabel(video);
        assertNotNull(sort.getCompoundDrawablesRelative()[0]);
        assertNotNull(video.getCompoundDrawablesRelative()[0]);
        assertTrue(video.getRight() < bar.findViewById(R.id.timeText).getLeft());
    }

    @Test
    public void narrowSquareRecoversAfterMeasuringAnAlreadyEllipsizedLabel() {
        CacheTopBar bar = makeBar(false, false, 1.5f, 170);
        TextView sort = bar.findViewById(R.id.local_sort_btn);
        TextView video = bar.findViewById(R.id.local_video_btn);
        measure(bar, 48);
        measure(bar, 170);
        assertWrapped(bar);
        assertFullLabel(sort);
        assertFullLabel(video);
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
        TextView sort = bar.findViewById(R.id.local_sort_btn);
        TextView video = bar.findViewById(R.id.local_video_btn);
        assertFullLabel(sort);
        assertFullLabel(video);
        assertTrue(sort.getLeft() >= 0 && sort.getBottom() <= bar.getHeight());
        assertTrue(sort.getRight() <= bar.getWidth() && video.getLeft() >= 0);
        assertTrue(sort.getTop() >= title.getBottom() && video.getTop() >= title.getBottom());
        assertTrue(sort.getRight() <= video.getLeft() || sort.getBottom() <= video.getTop());
        assertTrue(video.getRight() <= bar.getWidth() && video.getBottom() <= bar.getHeight());
    }

    private static void assertFullLabel(TextView label) {
        assertNotNull(label.getLayout());
        assertEquals(label.getText().toString(), 1, label.getLayout().getLineCount());
        assertEquals(label.getText().toString(), 0, label.getLayout().getEllipsisCount(0));
        assertTrue(label.getText().toString(),
                label.getWidth() - label.getCompoundPaddingLeft() - label.getCompoundPaddingRight()
                        >= android.text.Layout.getDesiredWidth(label.getText(), label.getPaint()));
    }

    private static void assertTouchTarget(CacheTopBar bar, View bounds, View expected) {
        float x = (bounds.getLeft() + bounds.getRight()) / 2f;
        float y = (bounds.getTop() + bounds.getBottom()) / 2f;
        MotionEvent down = MotionEvent.obtain(100, 100, MotionEvent.ACTION_DOWN, x, y, 0);
        MotionEvent cancel = MotionEvent.obtain(100, 120, MotionEvent.ACTION_CANCEL, x, y, 0);
        try {
            assertTrue(expected.isClickable());
            assertTrue(bar.dispatchTouchEvent(down));
            assertTrue("touch reaches intended view " + expected.getId(), expected.isPressed());
            if (expected != bar) assertFalse("action touch must not open menu", bar.isPressed());
            bar.dispatchTouchEvent(cancel);
        } finally {
            down.recycle();
            cancel.recycle();
        }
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
