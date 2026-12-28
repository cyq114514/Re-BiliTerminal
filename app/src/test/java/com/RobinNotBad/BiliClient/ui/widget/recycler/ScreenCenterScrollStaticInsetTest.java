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

import com.RobinNotBad.BiliClient.util.SharedPreferencesUtil;

import org.junit.After;
import org.junit.Before;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.Robolectric;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.Shadows;
import org.robolectric.annotation.Config;

/**
 * 静态内嵌回归：固定内缩在首帧布局前就进入 padding，快速滚到顶/底、内缩变化、
 * 加载提示条改变列表高度时，首尾内缩空白都要完整可见，不能被滚动偏移吞掉或只露一截。
 */
@RunWith(RobolectricTestRunner.class)
@Config(sdk = 33)
public class ScreenCenterScrollStaticInsetTest {

    private SharedPreferences previous;
    private SharedPreferences prefs;
    private Activity activity;

    @Before
    public void setUp() {
        activity = Robolectric.buildActivity(Activity.class).setup().get();
        previous = SharedPreferencesUtil.sharedPreferences;
        prefs = activity.getSharedPreferences("screen-center-static-test", Context.MODE_PRIVATE);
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
    public void fixedInsetIsWrittenBeforeFirstLayout() {
        RecyclerView list = newList(30);
        activity.setContentView(list);
        int gap = ScreenCenterScroll.gapPixels(list.getResources());
        ScreenCenterScroll.apply(list);
        // 还没 measure/layout，内缩已经静态写入 padding，不依赖后续监听补洞
        assertEquals(gap, list.getPaddingTop());
        assertEquals(gap, list.getPaddingBottom());
        assertFalse(list.getClipToPadding());
        assertTrue(list.getTag(com.RobinNotBad.BiliClient.R.id.screen_center_applied) != null);

        layout(list, 400, 600);
        idle();
        assertEquals(gap, list.getPaddingTop());
        assertEquals(gap, list.getPaddingBottom());
        assertEquals(0, list.computeVerticalScrollOffset());
        assertEquals(gap, firstChildTop(list));
    }

    @Test
    public void applyAfterLayoutDoesNotSwallowTopInset() {
        RecyclerView list = newList(30);
        activity.setContentView(list);
        layout(list, 400, 600);
        idle();
        assertEquals(0, list.getPaddingTop());

        ScreenCenterScroll.apply(list);
        layout(list, 400, 600);
        idle();
        int gap = ScreenCenterScroll.gapPixels(list.getResources());
        assertEquals(gap, list.getPaddingTop());
        assertEquals(gap, list.getPaddingBottom());
        assertEquals("贴在顶部时新增上内缩不能被滚动偏移吞掉", 0, list.computeVerticalScrollOffset());
        assertEquals(gap, firstChildTop(list));
        assertFalse(list.canScrollVertically(-1));
    }

    @Test
    public void fastScrollToTopAndBottomShowsFullInset() {
        RecyclerView list = newList(30);
        activity.setContentView(list);
        ScreenCenterScroll.apply(list);
        layout(list, 400, 600);
        idle();
        int gap = ScreenCenterScroll.gapPixels(list.getResources());

        // 快速滚到底：末项下边缘应停在底部内缩之上，底部留白完整可见
        list.scrollBy(0, 100000);
        layout(list, 400, 600);
        idle();
        assertEquals(gap, list.getPaddingBottom());
        assertEquals(600 - gap, lastChildBottom(list));
        assertFalse(list.canScrollVertically(1));

        // 快速滚回顶：首项上边缘应停在顶部内缩之下，顶部留白完整可见
        list.scrollBy(0, -100000);
        layout(list, 400, 600);
        idle();
        assertEquals(gap, list.getPaddingTop());
        assertEquals(gap, firstChildTop(list));
        assertEquals(0, list.computeVerticalScrollOffset());
        assertFalse(list.canScrollVertically(-1));
    }

    @Test
    public void growingInsetAtBottomKeepsBlankFullyVisible() {
        RecyclerView list = newList(30);
        activity.setContentView(list);
        ScreenCenterScroll.apply(list);
        layout(list, 400, 600);
        idle();
        list.scrollBy(0, 100000);
        layout(list, 400, 600);
        idle();

        prefs.edit().putInt(SharedPreferencesUtil.SCREEN_CENTER_GAP_DP, 80).commit();
        ScreenCenterScroll.apply(list);
        idle();
        layout(list, 400, 600);
        idle();
        int gap = ScreenCenterScroll.gapPixels(list.getResources());
        assertEquals(80, gap);
        assertEquals(gap, list.getPaddingTop());
        assertEquals(gap, list.getPaddingBottom());
        assertEquals("贴底时底部内缩增大后应仍完整露出", 600 - gap, lastChildBottom(list));
        assertFalse(list.canScrollVertically(1));
    }

    @Test
    public void listShrinkAtBottomKeepsBottomInsetFullyVisible() {
        RecyclerView list = newList(30);
        activity.setContentView(list);
        ScreenCenterScroll.apply(list);
        layout(list, 400, 600);
        idle();
        int gap = ScreenCenterScroll.gapPixels(list.getResources());
        list.scrollBy(0, 100000);
        layout(list, 400, 600);
        idle();
        assertEquals(600 - gap, lastChildBottom(list));

        // 模拟底部加载提示条显隐：列表高度 600 -> 540，末项原本贴底
        layout(list, 400, 540);
        idle();
        assertEquals(gap, list.getPaddingBottom());
        assertEquals("列表变矮后底部内缩不能只剩一截", 540 - gap, lastChildBottom(list));
        assertFalse(list.canScrollVertically(1));
    }

    @Test
    public void scrollViewPrimedInsetAndBottomGrowthStayVisible() {
        ScrollView scroll = new ScrollView(activity);
        View content = new View(activity) {
            @Override
            protected void onMeasure(int widthMeasureSpec, int heightMeasureSpec) {
                setMeasuredDimension(MeasureSpec.getSize(widthMeasureSpec), 2000);
            }
        };
        content.setLayoutParams(new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, 2000));
        scroll.addView(content);
        int gap = ScreenCenterScroll.gapPixels(scroll.getResources());
        ScreenCenterScroll.applyScrollView(scroll);
        assertEquals(gap, scroll.getPaddingTop());
        assertEquals(gap, scroll.getPaddingBottom());
        assertFalse(scroll.getClipToPadding());

        layout(scroll, 400, 600);
        idle();
        scroll.scrollBy(0, 100000);
        idle();
        assertEquals(gap, scroll.getPaddingTop());
        assertEquals(gap, scroll.getPaddingBottom());
        assertEquals(600 - gap, content.getBottom() - scroll.getScrollY());

        prefs.edit().putInt(SharedPreferencesUtil.SCREEN_CENTER_GAP_DP, 80).commit();
        ScreenCenterScroll.applyScrollView(scroll);
        idle();
        layout(scroll, 400, 600);
        idle();
        int grown = ScreenCenterScroll.gapPixels(scroll.getResources());
        assertEquals(80, grown);
        assertEquals(grown, scroll.getPaddingBottom());
        assertEquals("ScrollView 贴底时底部内缩增大后末项仍应贴住新留白",
                600 - grown, content.getBottom() - scroll.getScrollY());
    }

    private RecyclerView newList(int count) {
        RecyclerView list = new RecyclerView(activity);
        list.setLayoutManager(new LinearLayoutManager(activity));
        list.setAdapter(new FixedAdapter(count));
        return list;
    }

    private static void layout(View view, int width, int height) {
        view.measure(View.MeasureSpec.makeMeasureSpec(width, View.MeasureSpec.EXACTLY),
                View.MeasureSpec.makeMeasureSpec(height, View.MeasureSpec.EXACTLY));
        view.layout(0, 0, width, height);
    }

    private static void idle() {
        Shadows.shadowOf(Looper.getMainLooper()).idle();
    }

    private static int firstChildTop(RecyclerView list) {
        return list.getChildAt(0).getTop();
    }

    private static int lastChildBottom(RecyclerView list) {
        return list.getChildAt(list.getChildCount() - 1).getBottom();
    }

    private static final class FixedAdapter extends RecyclerView.Adapter<RecyclerView.ViewHolder> {
        private final int count;

        FixedAdapter(int count) {
            this.count = count;
        }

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
            return count;
        }
    }
}
