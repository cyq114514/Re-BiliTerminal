package com.RobinNotBad.BiliClient.ui.widget;

import android.app.Activity;
import android.app.Application;
import android.graphics.Rect;
import android.os.Looper;
import android.os.SystemClock;
import android.view.Gravity;
import android.view.InputDevice;
import android.view.MotionEvent;
import android.view.TouchDelegate;
import android.view.View;
import android.widget.FrameLayout;
import android.widget.HorizontalScrollView;
import android.widget.LinearLayout;

import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.Robolectric;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.annotation.Config;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertSame;
import static org.junit.Assert.assertTrue;
import static org.robolectric.Shadows.shadowOf;

@RunWith(RobolectricTestRunner.class)
@Config(sdk = 33, application = Application.class, qualifiers = "mdpi")
public class ChipTouchTargetsTest {
    @Test
    public void siblingsHaveSeparateExpandedTargetsAndRemovingOnlyOneLeavesTheOther() {
        Activity activity = Robolectric.buildActivity(Activity.class).setup().get();
        LinearLayout row = row(activity);
        int[] clicks = new int[2];
        View first = chip(row, v -> clicks[0]++);
        View second = chip(row, v -> clicks[1]++);
        attachFixedSize(activity, row, 120, 60);

        assertTrue(ChipTouchTargets.install(row, first));
        assertTrue(ChipTouchTargets.install(row, second));
        assertEquals(15, first.getTop());

        tap(row, 20, 9); // above both visible 30dp pills, but inside the delegated 48dp area
        tap(row, 72, 9);
        assertEquals(1, clicks[0]);
        assertEquals(1, clicks[1]);

        ChipTouchTargets.remove(row, second);
        tap(row, 72, 9);
        tap(row, 20, 9);
        assertEquals(2, clicks[0]);
        assertEquals(1, clicks[1]);
        ChipTouchTargets.remove(row, first);
        assertNull(row.getTouchDelegate());
    }

    @Test
    public void leavesExistingDelegateUntouched() {
        Activity activity = Robolectric.buildActivity(Activity.class).setup().get();
        LinearLayout row = row(activity);
        View child = chip(row, v -> {});
        TouchDelegate existing = new TouchDelegate(new Rect(0, 0, 10, 10), child);
        row.setTouchDelegate(existing);

        assertFalse(ChipTouchTargets.install(row, child));
        ChipTouchTargets.remove(row, child);
        assertSame(existing, row.getTouchDelegate());
    }

    @Test
    public void horizontalScrollCancelsDelegatedClick() {
        Activity activity = Robolectric.buildActivity(Activity.class).setup().get();
        HorizontalScrollView viewport = new HorizontalScrollView(activity);
        LinearLayout row = row(activity);
        int[] clicks = {0};
        chip(row, v -> {});
        View second = chip(row, v -> clicks[0]++);
        chip(row, v -> {});
        chip(row, v -> {});
        viewport.addView(row, new HorizontalScrollView.LayoutParams(208, 60));
        attachFixedSize(activity, viewport, 120, 60);
        assertTrue(row.getWidth() > viewport.getWidth());
        assertTrue(ChipTouchTargets.install(row, second));

        long down = SystemClock.uptimeMillis();
        dispatch(viewport, down, down, MotionEvent.ACTION_DOWN, 100, 9);
        dispatch(viewport, down, down + 20, MotionEvent.ACTION_MOVE, 60, 9);
        dispatch(viewport, down, down + 40, MotionEvent.ACTION_MOVE, 10, 9);
        dispatch(viewport, down, down + 60, MotionEvent.ACTION_UP, 10, 9);
        shadowOf(Looper.getMainLooper()).idle();

        assertTrue(viewport.getScrollX() > 0);
        assertEquals(0, clicks[0]);
    }

    private static LinearLayout row(Activity activity) {
        LinearLayout row = new LinearLayout(activity);
        row.setOrientation(LinearLayout.HORIZONTAL);
        row.setGravity(Gravity.CENTER_VERTICAL);
        return row;
    }

    private static View chip(LinearLayout row, View.OnClickListener listener) {
        View child = new View(row.getContext());
        child.setOnClickListener(listener);
        row.addView(child, new LinearLayout.LayoutParams(52, 30));
        return child;
    }

    private static void attachFixedSize(Activity activity, View view, int width, int height) {
        // Keep the tested geometry when the pending decor traversal runs between input events.
        FrameLayout root = new FrameLayout(activity);
        root.addView(view, new FrameLayout.LayoutParams(width, height));
        activity.setContentView(root);
        shadowOf(Looper.getMainLooper()).idle();
        root.measure(View.MeasureSpec.makeMeasureSpec(width, View.MeasureSpec.EXACTLY),
                View.MeasureSpec.makeMeasureSpec(height, View.MeasureSpec.EXACTLY));
        root.layout(0, 0, width, height);
    }

    private static void tap(View target, int x, int y) {
        long down = SystemClock.uptimeMillis();
        dispatch(target, down, down, MotionEvent.ACTION_DOWN, x, y);
        dispatch(target, down, down + 15, MotionEvent.ACTION_UP, x, y);
        shadowOf(Looper.getMainLooper()).idle();
    }

    private static void dispatch(View target, long down, long time, int action, float x, float y) {
        MotionEvent event = MotionEvent.obtain(down, time, action, x, y, 0);
        event.setSource(InputDevice.SOURCE_TOUCHSCREEN);
        try {
            target.dispatchTouchEvent(event);
            assertEquals(x, event.getX(), 0f);
            assertEquals(y, event.getY(), 0f);
        } finally {
            event.recycle();
        }
    }
}
