package com.RobinNotBad.BiliClient.activity.message;

import android.view.MotionEvent;
import android.view.View;
import android.view.ViewConfiguration;

import androidx.annotation.NonNull;
import androidx.recyclerview.widget.LinearLayoutManager;
import androidx.recyclerview.widget.RecyclerView;

/** A pull at the top can request history even if the list consumes zero pixels. */
final class PrivateMsgHistoryGesture extends RecyclerView.SimpleOnItemTouchListener {
    private final Gate gate;
    private final Runnable load;

    PrivateMsgHistoryGesture(RecyclerView list, Runnable load) {
        this.gate = new Gate(ViewConfiguration.get(list.getContext()).getScaledTouchSlop());
        this.load = load;
    }

    @Override
    public boolean onInterceptTouchEvent(@NonNull RecyclerView list, @NonNull MotionEvent event) {
        switch (event.getActionMasked()) {
            case MotionEvent.ACTION_DOWN:
                gate.start(event.getX(), event.getY());
                break;
            case MotionEvent.ACTION_MOVE:
                gate.move(event.getX(), event.getY());
                if (gate.consume(!list.canScrollVertically(-1))) load.run();
                break;
            case MotionEvent.ACTION_UP:
            case MotionEvent.ACTION_CANCEL:
            case MotionEvent.ACTION_POINTER_DOWN:
                gate.stop();
                break;
        }
        return false;
    }

    void afterScroll(RecyclerView list, int dy) {
        if (dy < 0 && list.getScrollState() == RecyclerView.SCROLL_STATE_DRAGGING
                && gate.consume(!list.canScrollVertically(-1))) load.run();
    }

    static int prependPreservingViewport(RecyclerView list, Runnable prepend) {
        RecyclerView.Adapter<?> adapter = list.getAdapter();
        LinearLayoutManager layout = (LinearLayoutManager) list.getLayoutManager();
        int anchor = layout.findFirstVisibleItemPosition();
        View first = anchor < 0 ? null : layout.findViewByPosition(anchor);
        int offset = first == null ? 0 : layout.getDecoratedTop(first) - list.getPaddingTop();
        int count = adapter.getItemCount();
        prepend.run();
        int inserted = adapter.getItemCount() - count;
        if (first != null && inserted > 0) layout.scrollToPositionWithOffset(anchor + inserted, offset);
        return inserted;
    }

    static boolean mayFollowRefresh(boolean atBottom, boolean editing, int scrollState) {
        return atBottom && !editing && scrollState == RecyclerView.SCROLL_STATE_IDLE;
    }

    static final class Gate {
        private final int slop;
        private boolean active, pulling, consumed;
        private float startX, startY, lastY;

        Gate(int slop) { this.slop = slop; }

        void start(float x, float y) {
            startX = x;
            startY = lastY = y;
            active = true;
            pulling = consumed = false;
        }

        void move(float x, float y) {
            // RecyclerView can pass the same MOVE through interception and onTouchEvent.
            if (y == lastY) return;
            pulling = active && y > lastY && y - startY > slop && y - startY > Math.abs(x - startX);
            lastY = y;
        }

        boolean consume(boolean atTop) {
            if (!active || !atTop || !pulling || consumed) return false;
            consumed = true;
            return true;
        }

        void stop() { active = pulling = false; }
    }
}
