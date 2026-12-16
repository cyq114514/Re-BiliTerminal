package com.RobinNotBad.BiliClient.activity.message;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;

import android.os.SystemClock;
import android.view.MotionEvent;
import android.view.View;
import android.view.ViewGroup;
import android.widget.FrameLayout;
import android.widget.TextView;

import androidx.annotation.NonNull;
import androidx.recyclerview.widget.LinearLayoutManager;
import androidx.recyclerview.widget.RecyclerView;
import androidx.test.core.app.ActivityScenario;
import androidx.test.ext.junit.runners.AndroidJUnit4;

import com.RobinNotBad.BiliClient.activity.settings.PlayerLayoutEditorActivity;

import org.junit.Test;
import org.junit.runner.RunWith;

@RunWith(AndroidJUnit4.class)
public class PrivateMsgHistoryGestureDeviceTest {
    private static void input(RecyclerView view, long start, int kind, float x, float y) {
        MotionEvent event = MotionEvent.obtain(start, SystemClock.uptimeMillis(), kind, x, y, 0);
        try { view.dispatchTouchEvent(event); } finally { event.recycle(); }
    }

    private static void layout(RecyclerView list) {
        int px = Math.round(145 * list.getResources().getDisplayMetrics().density);
        int size = View.MeasureSpec.makeMeasureSpec(px, View.MeasureSpec.EXACTLY);
        list.measure(size, size);
        list.layout(0, 0, px, px);
    }

    @Test public void aPullAtAnAlreadyStationaryTopLoadsOnceButHorizontalDoesNot() {
        try (ActivityScenario<PlayerLayoutEditorActivity> scenario =
                     ActivityScenario.launch(PlayerLayoutEditorActivity.class)) {
            scenario.onActivity(activity -> {
                int[] loads = {0};
                RecyclerView list = new RecyclerView(activity);
                list.setLayoutManager(new LinearLayoutManager(activity));
                list.setAdapter(new Rows(1));
                list.addOnItemTouchListener(new PrivateMsgHistoryGesture(list, () -> loads[0]++));
                // RecyclerView asks its parent not to intercept once a drag crosses touch slop.
                FrameLayout host = new FrameLayout(activity);
                host.addView(list);
                activity.setContentView(host);
                layout(list);
                assertFalse(list.canScrollVertically(-1));
                float dp = activity.getResources().getDisplayMetrics().density;
                long start = SystemClock.uptimeMillis();
                input(list, start, MotionEvent.ACTION_DOWN, 30 * dp, 20 * dp);
                input(list, start, MotionEvent.ACTION_MOVE, 85 * dp, 26 * dp);
                input(list, start, MotionEvent.ACTION_UP, 85 * dp, 26 * dp);
                assertEquals(0, loads[0]);
                start = SystemClock.uptimeMillis();
                input(list, start, MotionEvent.ACTION_DOWN, 30 * dp, 20 * dp);
                input(list, start, MotionEvent.ACTION_MOVE, 30 * dp, 65 * dp);
                input(list, start, MotionEvent.ACTION_MOVE, 30 * dp, 100 * dp);
                input(list, start, MotionEvent.ACTION_UP, 30 * dp, 100 * dp);
                assertEquals(1, loads[0]);
            });
        }
    }

    @Test public void insertionPreservesThePreviousFirstRowAndOffset() {
        try (ActivityScenario<PlayerLayoutEditorActivity> scenario =
                     ActivityScenario.launch(PlayerLayoutEditorActivity.class)) {
            scenario.onActivity(activity -> {
                RecyclerView list = new RecyclerView(activity);
                LinearLayoutManager lm = new LinearLayoutManager(activity);
                lm.setStackFromEnd(true);
                list.setLayoutManager(lm);
                Rows rows = new Rows(20);
                list.setAdapter(rows);
                layout(list);
                lm.scrollToPositionWithOffset(6, -5);
                layout(list);
                int anchor = lm.findFirstVisibleItemPosition();
                int top = lm.getDecoratedTop(lm.findViewByPosition(anchor));
                int inserted = PrivateMsgHistoryGesture.prependPreservingViewport(list, () -> {
                    rows.count += 2;
                    rows.notifyItemRangeInserted(0, 2);
                });
                layout(list);
                assertEquals(2, inserted);
                assertEquals(anchor + 2, lm.findFirstVisibleItemPosition());
                assertEquals(top, lm.getDecoratedTop(lm.findViewByPosition(anchor + 2)));
                assertFalse(PrivateMsgHistoryGesture.mayFollowRefresh(
                        true, true, RecyclerView.SCROLL_STATE_IDLE));
            });
        }
    }

    static final class Rows extends RecyclerView.Adapter<RecyclerView.ViewHolder> {
        int count;
        Rows(int count) { this.count = count; }
        @Override public int getItemCount() { return count; }
        @NonNull @Override public RecyclerView.ViewHolder onCreateViewHolder(@NonNull ViewGroup parent, int type) {
            TextView v = new TextView(parent.getContext());
            int height = Math.round(29 * v.getResources().getDisplayMetrics().density);
            v.setLayoutParams(new RecyclerView.LayoutParams(-1, height));
            return new RecyclerView.ViewHolder(v) {};
        }
        @Override public void onBindViewHolder(@NonNull RecyclerView.ViewHolder holder, int position) {
            ((TextView) holder.itemView).setText("Fixture " + position);
        }
    }
}
