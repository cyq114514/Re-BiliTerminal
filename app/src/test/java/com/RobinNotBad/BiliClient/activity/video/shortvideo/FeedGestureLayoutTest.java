package com.RobinNotBad.BiliClient.activity.video.shortvideo;

import android.app.Application;
import android.view.MotionEvent;
import android.view.View;
import android.widget.FrameLayout;

import androidx.test.core.app.ApplicationProvider;

import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.annotation.Config;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.concurrent.atomic.AtomicInteger;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertTrue;

@RunWith(RobolectricTestRunner.class)
@Config(sdk = 33, application = Application.class)
public class FeedGestureLayoutTest {

    @Test public void acceptedBoostCancelsChildAndOnlyLocksThatGesture() {
        FeedGestureLayout root = new FeedGestureLayout(ApplicationProvider.getApplicationContext());
        List<Integer> childEvents = new ArrayList<>();
        AtomicInteger ends = new AtomicInteger();
        root.setOnTouchEnd(ends::incrementAndGet);
        View child = new View(root.getContext());
        child.setOnTouchListener((v, event) -> {
            childEvents.add(event.getActionMasked());
            return true;
        });
        root.addView(child, new FrameLayout.LayoutParams(150, 200));
        root.measure(View.MeasureSpec.makeMeasureSpec(150, View.MeasureSpec.EXACTLY),
                View.MeasureSpec.makeMeasureSpec(200, View.MeasureSpec.EXACTLY));
        root.layout(0, 0, 150, 200);

        try (Event down = new Event(MotionEvent.ACTION_DOWN, 0)) {
            assertTrue(root.dispatchTouchEvent(down.motion));
            root.lockPagingForPress(down.motion);
        }
        send(root, MotionEvent.ACTION_MOVE, 700);
        send(root, MotionEvent.ACTION_UP, 750);
        assertEquals(Arrays.asList(MotionEvent.ACTION_DOWN, MotionEvent.ACTION_CANCEL), childEvents);
        assertEquals(1, ends.get());

        send(root, MotionEvent.ACTION_DOWN, 1000);
        send(root, MotionEvent.ACTION_MOVE, 1100);
        send(root, MotionEvent.ACTION_UP, 1200);
        assertEquals(Arrays.asList(MotionEvent.ACTION_DOWN, MotionEvent.ACTION_CANCEL,
                MotionEvent.ACTION_DOWN, MotionEvent.ACTION_MOVE, MotionEvent.ACTION_UP), childEvents);
        assertEquals(2, ends.get());
    }

    private static void send(FeedGestureLayout root, int action, long timestamp) {
        try (Event event = new Event(action, timestamp)) {
            assertTrue(root.dispatchTouchEvent(event.motion));
        }
    }

    private static final class Event implements AutoCloseable {
        final MotionEvent motion;
        Event(int action, long ts) {
            motion = MotionEvent.obtain(ts < 1000 ? 0L : 1000L, ts, action, 45f, 55f, 0);
        }

        @Override public void close() {
            motion.recycle();
        }
    }
}
