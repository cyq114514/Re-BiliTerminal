package com.RobinNotBad.BiliClient.ui.widget.recycler;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import android.app.Activity;
import android.content.Context;
import android.content.SharedPreferences;
import android.os.Looper;
import android.view.View;
import android.view.ViewGroup;
import android.widget.FrameLayout;
import android.widget.ScrollView;

import androidx.annotation.NonNull;
import androidx.recyclerview.widget.LinearLayoutManager;
import androidx.recyclerview.widget.RecyclerView;

import com.RobinNotBad.BiliClient.R;
import com.RobinNotBad.BiliClient.util.SharedPreferencesUtil;

import org.junit.After;
import org.junit.Before;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.Robolectric;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.Shadows;
import org.robolectric.annotation.Config;

/** 内缩稳定性：外部改写 padding / clip 后在滚动中自愈；restore 后不再反向覆盖。 */
@RunWith(RobolectricTestRunner.class)
@Config(sdk = 33)
public class ScreenCenterScrollStabilityTest {

    private SharedPreferences previous;
    private SharedPreferences prefs;
    private Activity activity;

    @Before
    public void setUp() {
        activity = Robolectric.buildActivity(Activity.class).setup().get();
        previous = SharedPreferencesUtil.sharedPreferences;
        prefs = activity.getSharedPreferences("screen-center-stability-test", Context.MODE_PRIVATE);
        prefs.edit().clear()
                .putBoolean(SharedPreferencesUtil.SCREEN_CENTER_SCROLL_ENABLE, true)
                .putInt(SharedPreferencesUtil.SCREEN_CENTER_GAP_DP, 40)
                .putBoolean(SharedPreferencesUtil.PAGE_ECHO_TIPS, false)
                .commit();
        SharedPreferencesUtil.sharedPreferences = prefs;
    }

    @After
    public void tearDown() {
        SharedPreferencesUtil.sharedPreferences = previous;
    }

    @Test
    public void recyclerViewRestoresInsetWhenPaddingIsClearedMidScroll() {
        RecyclerView list = new RecyclerView(activity);
        list.setLayoutManager(new LinearLayoutManager(activity));
        list.setAdapter(new FixedAdapter());
        activity.setContentView(list);
        layout(list);

        ScreenCenterScroll.apply(list);
        Shadows.shadowOf(Looper.getMainLooper()).idle();
        int gap = ScreenCenterScroll.gapPixels(list.getResources());
        assertEquals(gap, list.getPaddingTop());
        assertEquals(gap, list.getPaddingBottom());
        assertFalse(list.getClipToPadding());

        // 模拟页面/外部代码在滚动期间误改 padding 与裁剪（内缩消失、内容又被裁）
        list.setPadding(0, 0, 0, 0);
        list.setClipToPadding(true);
        list.scrollBy(0, 10);
        list.getViewTreeObserver().dispatchOnPreDraw();
        Shadows.shadowOf(Looper.getMainLooper()).idle();

        assertEquals("滚动中应自动补回顶部内缩", gap, list.getPaddingTop());
        assertEquals("滚动中应自动补回底部内缩", gap, list.getPaddingBottom());
        assertFalse("clipToPadding 应恢复为 false", list.getClipToPadding());

        // restore 后监听必须摘除：再被改 padding 不应被旧监听覆盖
        ScreenCenterScroll.restore(list);
        assertEquals(0, list.getPaddingTop());
        list.setPadding(0, 0, 0, 0);
        list.scrollBy(0, 10);
        Shadows.shadowOf(Looper.getMainLooper()).idle();
        assertEquals("restore 后不应再自动施加内缩", 0, list.getPaddingTop());
    }

    @Test
    public void scrollViewRestoresInsetWhenPaddingIsClearedMidScroll() {
        ScrollView scroll = new ScrollView(activity);
        View content = new View(activity);
        content.setLayoutParams(new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, 2000));
        scroll.addView(content);
        activity.setContentView(scroll);
        layout(scroll);

        ScreenCenterScroll.applyScrollView(scroll);
        Shadows.shadowOf(Looper.getMainLooper()).idle();
        int gap = ScreenCenterScroll.gapPixels(scroll.getResources());
        assertEquals(gap, scroll.getPaddingTop());
        assertEquals(gap, scroll.getPaddingBottom());
        assertFalse(scroll.getClipToPadding());

        scroll.setPadding(0, 0, 0, 0);
        scroll.setClipToPadding(true);
        scroll.scrollTo(0, 20);
        scroll.getViewTreeObserver().dispatchOnPreDraw();
        Shadows.shadowOf(Looper.getMainLooper()).idle();

        assertEquals("滚动中 ScrollView 顶部内缩应自愈", gap, scroll.getPaddingTop());
        assertEquals("滚动中 ScrollView 底部内缩应自愈", gap, scroll.getPaddingBottom());
        assertFalse(scroll.getClipToPadding());

        ScreenCenterScroll.restore(scroll);
        scroll.setPadding(0, 0, 0, 0);
        scroll.scrollTo(0, 40);
        Shadows.shadowOf(Looper.getMainLooper()).idle();
        assertEquals("restore 后 ScrollView 不应再自动施加内缩", 0, scroll.getPaddingTop());
    }

    private static void layout(View view) {
        view.measure(View.MeasureSpec.makeMeasureSpec(400, View.MeasureSpec.EXACTLY),
                View.MeasureSpec.makeMeasureSpec(400, View.MeasureSpec.EXACTLY));
        view.layout(0, 0, 400, 400);
    }

    private static final class FixedAdapter extends RecyclerView.Adapter<RecyclerView.ViewHolder> {
        @NonNull
        @Override
        public RecyclerView.ViewHolder onCreateViewHolder(@NonNull ViewGroup parent, int viewType) {
            View item = new View(parent.getContext());
            item.setLayoutParams(new RecyclerView.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, 200));
            return new RecyclerView.ViewHolder(item) {};
        }

        @Override
        public void onBindViewHolder(@NonNull RecyclerView.ViewHolder holder, int position) {
        }

        @Override
        public int getItemCount() {
            return 10;
        }
    }

    @Test
    @Config(qualifiers = "w192dp-h320dp-round-xhdpi")
    public void roundEdgeInsetDoesNotJumpWhenCrownLoadMoreChangesListHeight() {
        prefs.edit().putBoolean(com.RobinNotBad.BiliClient.util.ScreenProfile.KEY_ROUND_ENABLED, true)
                .commit();
        android.widget.LinearLayout group = new android.widget.LinearLayout(activity);
        group.setOrientation(android.widget.LinearLayout.VERTICAL);
        FrameLayout frame = new FrameLayout(activity);
        group.addView(frame, new android.widget.LinearLayout.LayoutParams(-1, 0, 1));
        FrameLayout swipe = new FrameLayout(activity);
        swipe.setId(R.id.swipeRefreshLayout);
        frame.addView(swipe);
        RecyclerView list = new RecyclerView(activity);
        list.setId(R.id.recyclerView);
        list.setLayoutManager(new LinearLayoutManager(activity));
        list.setAdapter(new FixedAdapter());
        swipe.addView(list);
        View tip = new View(activity);
        tip.setId(R.id.loadMoreTip);
        group.addView(tip, -1, 40);
        tip.setVisibility(View.GONE);
        activity.setContentView(group);
        layoutAt(group, 384, 640);
        ScreenCenterScroll.applyWithRoundEdge(list, 0);
        int top = list.getPaddingTop(), bottom = list.getPaddingBottom();
        assertTrue(bottom > ScreenCenterScroll.gapPixels(list.getResources()));
        tip.setVisibility(View.VISIBLE);
        layoutAt(group, 384, 640);
        assertEquals(600, list.getHeight());
        assertEquals(top, list.getPaddingTop());
        assertEquals(bottom, list.getPaddingBottom());
        tip.setVisibility(View.GONE);
        layoutAt(group, 384, 640);
        assertEquals(640, list.getHeight());
        assertEquals(bottom, list.getPaddingBottom());
    }

    @Test public void restoreBeforeLayoutRetiresOwnerEvenWithNullAdapter() {
        RecyclerView list = new RecyclerView(activity);
        list.setLayoutManager(new LinearLayoutManager(activity));
        list.setAdapter(new FixedAdapter());
        ScreenCenterScroll.apply(list);
        list.setAdapter(null);
        ScreenCenterScroll.restore(list);
        activity.setContentView(list);
        layout(list);
        list.getViewTreeObserver().dispatchOnPreDraw();
        assertEquals(0, list.getPaddingTop());
        assertTrue(list.getTag(R.id.screen_center_retry_count) == null);
    }

    @Test public void bottomOnlySurvivesRootPassAndRestoreKeepsUpdatedSystemPadding() {
        ScrollView scroll = new ScrollView(activity);
        scroll.setId(R.id.scrollView);
        scroll.setPadding(3, 5, 7, 9);
        scroll.setClipToPadding(false);
        activity.setContentView(scroll);
        layout(scroll);
        ScreenCenterScroll.applyScrollView(scroll);
        ScreenCenterScroll.applyScrollViewBottomOnly(scroll);
        ScreenCenterScroll.applyFromRoot(scroll);
        scroll.setPadding(3, 5, 7, 112);
        scroll.getViewTreeObserver().dispatchOnPreDraw();
        assertEquals(5, scroll.getPaddingTop());
        assertEquals(112 + ScreenCenterScroll.gapPixels(scroll.getResources()), scroll.getPaddingBottom());
        ScreenCenterScroll.restore(scroll);
        scroll.getViewTreeObserver().dispatchOnPreDraw();
        assertEquals(112, scroll.getPaddingBottom());
        assertFalse(scroll.getClipToPadding());
    }

    @Test public void viewPagerDetailGetsFirstLayoutBeforeWindowButNotAfterDetachOrRestore() {
        ScrollView detail = new ScrollView(activity);
        detail.setClipToPadding(true);
        ScreenCenterScroll.applyDetailScrollView(detail);
        assertFalse(detail.isAttachedToWindow());
        layoutAt(detail, 280, 280);
        int gap = ScreenCenterScroll.gapPixels(detail.getResources());
        assertTrue(gap > 0);
        assertEquals(gap, detail.getPaddingTop());
        assertEquals(gap, detail.getPaddingBottom());
        assertFalse(detail.getClipToPadding());
        FrameLayout parent = new FrameLayout(activity);
        activity.setContentView(parent);
        parent.addView(detail);
        layoutAt(parent, 280, 280);
        assertEquals(gap, detail.getPaddingBottom());
        parent.removeView(detail);
        detail.setPadding(0, 0, 0, 0);
        layoutAt(detail, 300, 300);
        assertEquals(0, detail.getPaddingBottom());
        parent.addView(detail);
        layoutAt(parent, 300, 300);
        assertEquals(gap, detail.getPaddingTop());
        ScreenCenterScroll.restore(detail);
        layoutAt(detail, 280, 280);
        assertEquals(0, detail.getPaddingTop());
        assertEquals(0, detail.getPaddingBottom());
        assertTrue(detail.getClipToPadding());
    }

    @Test public void sameSizeOrientationAndManagerChangesRetireAndRestoreOnlyOurGap() {
        RecyclerView list = new RecyclerView(activity);
        LinearLayoutManager manager = new LinearLayoutManager(activity);
        list.setLayoutManager(manager);
        list.setPadding(2, 4, 6, 8);
        activity.setContentView(list);
        layout(list);
        ScreenCenterScroll.apply(list);
        int gap = ScreenCenterScroll.gapPixels(list.getResources());
        assertEquals(4 + gap, list.getPaddingTop());
        manager.setOrientation(RecyclerView.HORIZONTAL);
        list.getViewTreeObserver().dispatchOnPreDraw();
        assertEquals(4, list.getPaddingTop());
        assertTrue(list.getClipToPadding());
        manager.setOrientation(RecyclerView.VERTICAL);
        list.getViewTreeObserver().dispatchOnPreDraw();
        assertEquals(8 + gap, list.getPaddingBottom());
        list.setLayoutManager(null);
        list.getViewTreeObserver().dispatchOnPreDraw();
        assertEquals(8, list.getPaddingBottom());
        list.setLayoutManager(manager);
        list.getViewTreeObserver().dispatchOnPreDraw();
        for (int i = 0; i < 3; i++) {
            // System rewrites bottom as an absolute baseline. Top still carries our gap.
            list.setPadding(2, list.getPaddingTop(), 6, 112);
            list.getViewTreeObserver().dispatchOnPreDraw();
            assertEquals(112 + gap, list.getPaddingBottom());
            assertEquals(4 + gap, list.getPaddingTop());
        }
        ScreenCenterScroll.restore(list);
        assertEquals(112, list.getPaddingBottom());
        assertEquals(4, list.getPaddingTop());
    }

    @Test public void initialBusyPassDefersExactlyUntilIdleEvenWithoutAppliedTag() {
        class BusyList extends RecyclerView {
            boolean computing;
            BusyList(Context context) { super(context); }
            @Override public boolean isComputingLayout() { return computing || super.isComputingLayout(); }
        }
        BusyList list = new BusyList(activity);
        list.setLayoutManager(new LinearLayoutManager(activity));
        activity.setContentView(list);
        layout(list);
        list.computing = true;
        ScreenCenterScroll.apply(list);
        list.getViewTreeObserver().dispatchOnPreDraw();
        assertEquals(0, list.getPaddingTop());
        list.computing = false;
        list.getViewTreeObserver().dispatchOnPreDraw();
        assertEquals(ScreenCenterScroll.gapPixels(list.getResources()), list.getPaddingTop());
        ScreenCenterScroll.restore(list);
        list.computing = true;
        ScreenCenterScroll.apply(list);
        ScreenCenterScroll.restore(list);
        list.computing = false;
        list.getViewTreeObserver().dispatchOnPreDraw();
        assertEquals(0, list.getPaddingTop());
        assertTrue(list.getClipToPadding());
    }

    @Test public void detachedListCannotBeChangedByOldWindow() {
        FrameLayout parent = new FrameLayout(activity);
        activity.setContentView(parent);
        RecyclerView list = new RecyclerView(activity);
        list.setLayoutManager(new LinearLayoutManager(activity));
        parent.addView(list);
        layout(parent);
        ScreenCenterScroll.apply(list);
        parent.removeView(list);
        list.setPadding(0, 0, 0, 0);
        parent.getViewTreeObserver().dispatchOnPreDraw();
        assertEquals(0, list.getPaddingTop());
        parent.addView(list);
        layout(parent);
        assertEquals(ScreenCenterScroll.gapPixels(list.getResources()), list.getPaddingTop());
        ScreenCenterScroll.restore(list);
        assertTrue(list.getClipToPadding());
    }

    private static void layoutAt(View view, int width, int height) {
        view.measure(View.MeasureSpec.makeMeasureSpec(width, View.MeasureSpec.EXACTLY),
                View.MeasureSpec.makeMeasureSpec(height, View.MeasureSpec.EXACTLY));
        view.layout(0, 0, width, height);
    }
}
