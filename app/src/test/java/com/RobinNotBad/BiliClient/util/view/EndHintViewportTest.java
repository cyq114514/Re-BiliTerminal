package com.RobinNotBad.BiliClient.util.view;

import static com.RobinNotBad.BiliClient.util.view.LoadMoreTipPolicy.State.*;
import static org.junit.Assert.*;
import static org.robolectric.Shadows.shadowOf;

import android.app.Application;
import android.os.Looper;
import android.view.View;
import android.view.ViewGroup;
import android.widget.TextView;

import androidx.fragment.app.FragmentActivity;
import androidx.recyclerview.widget.LinearLayoutManager;
import androidx.recyclerview.widget.RecyclerView;

import com.RobinNotBad.BiliClient.R;

import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.Robolectric;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.annotation.Config;
import org.robolectric.annotation.LooperMode;

import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;

@RunWith(RobolectricTestRunner.class)
@Config(sdk = 33, application = Application.class)
@LooperMode(LooperMode.Mode.PAUSED)
public class EndHintViewportTest {
    private static final class Rows extends RecyclerView.Adapter<RecyclerView.ViewHolder> {
        int count = 1;
        int height = 160;
        @Override public int getItemCount() { return count; }
        @Override public RecyclerView.ViewHolder onCreateViewHolder(ViewGroup parent, int type) {
            View row = new View(parent.getContext());
            row.setLayoutParams(new RecyclerView.LayoutParams(-1, height));
            return new RecyclerView.ViewHolder(row) {};
        }
        @Override public void onBindViewHolder(RecyclerView.ViewHolder holder, int position) {}
    }

    private static final class Page {
        final View root;
        final RecyclerView list;
        final Rows rows = new Rows();
        final TextView tip;
        final AtomicInteger retries = new AtomicInteger();
        final LoadMoreTipController controller;

        Page(FragmentActivity host) {
            root = host.getLayoutInflater().inflate(R.layout.fragment_simple_refresh, null);
            host.setContentView(root);
            list = root.findViewById(R.id.recyclerView);
            list.setItemAnimator(null);
            list.setLayoutManager(new LinearLayoutManager(host));
            list.setPadding(0, 24, 0, 72);
            list.setAdapter(rows);
            tip = root.findViewById(R.id.loadMoreTip);
            controller = new LoadMoreTipController(tip, retries::incrementAndGet);
            controller.followEnd(list, host);
            frame();
        }

        void frame() { frame(480); }

        void frame(int height) {
            root.measure(View.MeasureSpec.makeMeasureSpec(360, View.MeasureSpec.EXACTLY),
                    View.MeasureSpec.makeMeasureSpec(height, View.MeasureSpec.EXACTLY));
            root.layout(0, 0, 360, height);
            root.getViewTreeObserver().dispatchOnPreDraw();
        }
    }

    @Test public void finalAppendDoesNotUseOldBottomOrPartlyVisibleLastRow() {
        try (var host = Robolectric.buildActivity(FragmentActivity.class)) {
            host.get().setTheme(R.style.Theme_BiliClient);
            Page page = new Page(host.setup().get());
            assertFalse(page.list.canScrollVertically(1));
            page.controller.render(LOADING);
            page.rows.count = 9;
            page.rows.notifyItemRangeInserted(1, 8);
            page.controller.render(END);
            assertEquals(View.GONE, page.tip.getVisibility());
            page.frame();
            assertTrue(page.list.canScrollVertically(1));
            assertEquals(View.GONE, page.tip.getVisibility());
            page.list.scrollBy(0, 9 * 160 - (480 - 24 - 72) - 1);
            page.frame();
            assertNotNull(page.list.getLayoutManager().findViewByPosition(8));
            assertEquals(View.GONE, page.tip.getVisibility());
            page.list.scrollBy(0, 1);
            page.frame();
            assertEquals(END, page.controller.getState());
            page.frame(); // the bar itself consumes list height
            assertEquals(END, page.controller.getState());
            page.list.scrollBy(0, -180);
            assertEquals(View.GONE, page.tip.getVisibility());
            page.frame();
            page.list.scrollBy(0, 2000);
            page.frame();
            assertEquals(END, page.controller.getState());
            page.controller.release();
        }
    }

    @Test public void emptyTerminalTopicStillShowsUnlessEmptyViewTakesPriority() {
        try (var host = Robolectric.buildActivity(FragmentActivity.class)) {
            host.get().setTheme(R.style.Theme_BiliClient);
            Page page = new Page(host.setup().get());
            page.rows.count = 0;
            page.rows.notifyItemRemoved(0);
            page.controller.render(LoadMoreTipPolicy.stateOf(false, false, true, true));
            page.frame();
            assertEquals(View.GONE, page.tip.getVisibility());
            page.controller.render(LoadMoreTipPolicy.stateOf(false, false, true, false));
            page.frame();
            assertEquals(END, page.controller.getState());
            shadowOf(Looper.getMainLooper()).idleFor(2001, TimeUnit.MILLISECONDS);
            page.frame();
            assertEquals(HIDDEN, page.controller.getState());
            page.controller.release();
        }
    }

    @Test public void tallFooterRecyclingTinyLastRowDoesNotRestartTheTimer() {
        try (var host = Robolectric.buildActivity(FragmentActivity.class)) {
            host.get().setTheme(R.style.Theme_BiliClient);
            Page page = new Page(host.setup().get());
            page.rows.height = 16;
            page.rows.count = 60;
            page.list.setAdapter(page.rows);
            page.tip.setMinHeight(144);
            page.frame();
            page.controller.render(END);
            page.list.scrollBy(0, 2000);
            page.frame();
            assertEquals(END, page.controller.getState());
            page.frame();
            assertNull(page.list.getLayoutManager().findViewByPosition(59));
            assertEquals(END, page.controller.getState());
            page.frame();
            shadowOf(Looper.getMainLooper()).idleFor(2001, TimeUnit.MILLISECONDS);
            page.frame();
            page.frame();
            assertEquals(HIDDEN, page.controller.getState());
            page.controller.release();
        }
    }

    @Test public void resizingAloneCannotCountAsASecondArrival() {
        try (var host = Robolectric.buildActivity(FragmentActivity.class)) {
            host.get().setTheme(R.style.Theme_BiliClient);
            Page page = new Page(host.setup().get());
            page.rows.count = 9;
            page.rows.notifyItemRangeInserted(1, 8);
            page.frame();
            page.controller.render(END);
            page.list.scrollBy(0, 2000);
            page.frame();
            assertEquals(END, page.controller.getState());
            page.frame(368);
            assertEquals(HIDDEN, page.controller.getState());
            page.frame();
            page.frame();
            assertEquals(HIDDEN, page.controller.getState());
            page.list.scrollBy(0, -120);
            page.frame();
            page.list.scrollBy(0, 120);
            page.frame();
            assertEquals(END, page.controller.getState());
            page.controller.release();
        }
    }

    @Test public void shortPageTimesOutOnceAndPendingWorkCannotReplaceRetry() {
        try (var host = Robolectric.buildActivity(FragmentActivity.class)) {
            host.get().setTheme(R.style.Theme_BiliClient);
            Page page = new Page(host.setup().get());
            page.controller.render(END);
            page.frame();
            assertEquals(END, page.controller.getState());
            shadowOf(Looper.getMainLooper()).idleFor(1500, TimeUnit.MILLISECONDS);
            page.controller.render(END);
            shadowOf(Looper.getMainLooper()).idleFor(501, TimeUnit.MILLISECONDS);
            page.controller.render(END);
            page.frame();
            assertEquals(HIDDEN, page.controller.getState());
            page.controller.render(LOADING);
            page.controller.render(END);
            page.controller.render(ERROR);
            page.frame();
            assertEquals(ERROR, page.controller.getState());
            assertTrue(page.tip.performClick());
            assertEquals(1, page.retries.get());
            page.controller.render(END);
            host.pause();
            page.frame();
            assertEquals(HIDDEN, page.controller.getState());
            host.resume();
            page.frame();
            assertEquals(END, page.controller.getState());
            page.controller.render(HIDDEN);
            page.controller.render(END);
            page.controller.release();
            page.frame();
            assertEquals(HIDDEN, page.controller.getState());
        }
    }
}
