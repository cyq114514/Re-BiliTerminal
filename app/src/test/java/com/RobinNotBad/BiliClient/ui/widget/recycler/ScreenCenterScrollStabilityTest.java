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
        Activity round = Robolectric.buildActivity(Activity.class).setup().get();
        RecyclerView list = new RecyclerView(round);
        list.setLayoutManager(new LinearLayoutManager(round));
        list.setAdapter(new FixedAdapter());
        round.setContentView(list);

        layoutAt(list, 384, 600);
        ScreenCenterScroll.applyWithRoundEdge(list, 0);
        Shadows.shadowOf(Looper.getMainLooper()).idle();
        int roundTop = list.getPaddingTop();
        int roundBottom = list.getPaddingBottom();
        assertTrue("圆屏应得到上下安全内缩", roundTop > 0 && roundBottom > 0);

        // 模拟表冠触底后底部加载状态条出现/消失，列表高度变化（600 → 560）
        layoutAt(list, 384, 560);
        Shadows.shadowOf(Looper.getMainLooper()).idle();
        assertEquals("高度变化不应改变顶部圆屏内缩", roundTop, list.getPaddingTop());
        assertEquals("高度变化不应改变底部圆屏内缩", roundBottom, list.getPaddingBottom());

        // 表冠滚动中若外部改写 padding/clip，仍应自愈回同一组圆屏内缩
        list.setPadding(0, 0, 0, 0);
        list.setClipToPadding(true);
        list.scrollBy(0, 12);
        Shadows.shadowOf(Looper.getMainLooper()).idle();
        assertEquals(roundTop, list.getPaddingTop());
        assertEquals(roundBottom, list.getPaddingBottom());
        assertFalse(list.getClipToPadding());
    }

    private static void layoutAt(View view, int width, int height) {
        view.measure(View.MeasureSpec.makeMeasureSpec(width, View.MeasureSpec.EXACTLY),
                View.MeasureSpec.makeMeasureSpec(height, View.MeasureSpec.EXACTLY));
        view.layout(0, 0, width, height);
    }
}
