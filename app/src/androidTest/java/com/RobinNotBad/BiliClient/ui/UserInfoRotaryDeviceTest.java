package com.RobinNotBad.BiliClient.ui;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertSame;
import static org.junit.Assert.assertTrue;

import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;
import android.os.SystemClock;
import android.view.InputDevice;
import android.view.MotionEvent;
import android.view.View;
import android.view.ViewGroup;
import android.widget.EditText;
import android.widget.TextView;

import androidx.annotation.NonNull;
import androidx.recyclerview.widget.LinearLayoutManager;
import androidx.recyclerview.widget.RecyclerView;
import androidx.test.core.app.ActivityScenario;
import androidx.test.ext.junit.runners.AndroidJUnit4;
import androidx.test.platform.app.InstrumentationRegistry;
import androidx.viewpager.widget.ViewPager;

import com.RobinNotBad.BiliClient.R;
import com.RobinNotBad.BiliClient.activity.base.RefreshListFragment;
import com.RobinNotBad.BiliClient.activity.user.info.UserInfoActivity;
import com.RobinNotBad.BiliClient.adapter.viewpager.ViewPagerFragmentAdapter;
import com.RobinNotBad.BiliClient.helper.TutorialProgress;
import com.RobinNotBad.BiliClient.util.SharedPreferencesUtil;

import org.junit.Test;
import org.junit.runner.RunWith;

@RunWith(AndroidJUnit4.class)
public class UserInfoRotaryDeviceTest {
    @Test
    public void rotaryScrollStaysOnVisibleProfileTabAndRespectsSearchFocus() {
        Context context = InstrumentationRegistry.getInstrumentation().getTargetContext();
        SharedPreferences prefs = SharedPreferencesUtil.getSharedPreferences();
        String guideKey = TutorialProgress.guideKey(
                context.getResources().getStringArray(R.array.tutorial_list)[2]);
        String hintKey = TutorialProgress.hintKey("UserInfoActivity");
        boolean hadRotary = prefs.contains("ui_rotatory_enable");
        boolean previousRotary = prefs.getBoolean("ui_rotatory_enable", false);
        boolean hadGuide = prefs.contains(guideKey);
        int previousGuide = prefs.getInt(guideKey, 0);
        boolean hadHint = prefs.contains(hintKey);
        boolean previousHint = prefs.getBoolean(hintKey, true);
        prefs.edit().putBoolean("ui_rotatory_enable", true)
                .putInt(guideKey, Integer.MAX_VALUE).putBoolean(hintKey, false).apply();

        try (ActivityScenario<UserInfoActivity> scenario =
                     ActivityScenario.launch(new Intent(context, UserInfoActivity.class))) {
            InstrumentationRegistry.getInstrumentation().waitForIdleSync();
            scenario.onActivity(activity -> {
                ViewPager pager = activity.findViewById(R.id.viewPager);
                ViewPagerFragmentAdapter adapter = (ViewPagerFragmentAdapter) pager.getAdapter();
                pager.setCurrentItem(1, false);
                RefreshListFragment dynamicPage = (RefreshListFragment) adapter.getFragment(0);
                RefreshListFragment videoPage = (RefreshListFragment) adapter.getFragment(1);
                RecyclerView dynamic = fill(dynamicPage);
                RecyclerView video = fill(videoPage);

                View title = activity.findViewById(R.id.pageName);
                title.setFocusableInTouchMode(true);
                assertTrue("顶栏应能持有焦点", title.requestFocus());
                assertTrue("投稿列表应向下滚动", sendRotary(activity, -1f));
                assertTrue("第二页应响应表冠", video.computeVerticalScrollOffset() > 0);
                assertEquals("离屏动态页不能跟着滚", 0, dynamic.computeVerticalScrollOffset());

                int offset = video.computeVerticalScrollOffset();
                sendRotary(activity, 1f);
                assertTrue("反转表冠应向上滚动", video.computeVerticalScrollOffset() < offset);

                // 投稿页不可再往下滚时，不要转去滚仍可滚动的离屏动态页。
                ((LinearLayoutManager) video.getLayoutManager()).scrollToPositionWithOffset(59, 0);
                layOutRows(video);
                assertFalse("测试夹具应到达投稿底部", video.canScrollVertically(1));
                sendRotary(activity, -1f);
                assertEquals(0, dynamic.computeVerticalScrollOffset());

                EditText search = videoPage.requireView().findViewById(R.id.keywordInput);
                assertTrue(search.requestFocus());
                int before = video.computeVerticalScrollOffset();
                sendRotary(activity, 1f);
                assertSame("不要从正在输入的搜索框抢焦点", search, activity.getCurrentFocus());
                assertEquals(before, video.computeVerticalScrollOffset());

                pager.setCurrentItem(0, false);
                assertTrue(title.requestFocus());
                sendRotary(activity, -1f);
                assertTrue("切回动态页后应滚动动态列表", dynamic.computeVerticalScrollOffset() > 0);
                assertEquals(before, video.computeVerticalScrollOffset());

                prefs.edit().putBoolean("ui_rotatory_enable", false).apply();
                int dynamicOffset = dynamic.computeVerticalScrollOffset();
                sendRotary(activity, -1f);
                assertEquals("关闭表冠滚动后不能移动列表", dynamicOffset,
                        dynamic.computeVerticalScrollOffset());
            });
        } finally {
            SharedPreferences.Editor edit = prefs.edit();
            if (hadRotary) edit.putBoolean("ui_rotatory_enable", previousRotary);
            else edit.remove("ui_rotatory_enable");
            if (hadGuide) edit.putInt(guideKey, previousGuide);
            else edit.remove(guideKey);
            if (hadHint) edit.putBoolean(hintKey, previousHint);
            else edit.remove(hintKey);
            edit.apply();
        }
    }

    private static boolean sendRotary(UserInfoActivity activity, float axis) {
        MotionEvent.PointerProperties pointer = new MotionEvent.PointerProperties();
        pointer.id = 0;
        MotionEvent.PointerCoords coordinates = new MotionEvent.PointerCoords();
        coordinates.setAxisValue(MotionEvent.AXIS_SCROLL, axis);
        long now = SystemClock.uptimeMillis();
        MotionEvent event = MotionEvent.obtain(now, now, MotionEvent.ACTION_SCROLL, 1,
                new MotionEvent.PointerProperties[]{pointer},
                new MotionEvent.PointerCoords[]{coordinates}, 0, 0, 1f, 1f, 0, 0,
                InputDevice.SOURCE_ROTARY_ENCODER, 0);
        try {
            return activity.dispatchGenericMotionEvent(event);
        } finally {
            event.recycle();
        }
    }

    // 在主线程一次性放入假数据并断言，不受线上投稿、账号或异步结果影响。
    private static RecyclerView fill(RefreshListFragment fragment) {
        assertNotNull(fragment);
        RecyclerView recycler = fragment.recyclerView;
        assertNotNull(recycler);
        fragment.setOnLoadMoreListener(null);
        fragment.emptyView.setVisibility(View.GONE);
        fragment.swipeRefreshLayout.setRefreshing(false);
        recycler.setVisibility(View.VISIBLE);
        recycler.setLayoutManager(new LinearLayoutManager(recycler.getContext()));
        recycler.setAdapter(new RecyclerView.Adapter<RecyclerView.ViewHolder>() {
            @NonNull
            @Override
            public RecyclerView.ViewHolder onCreateViewHolder(@NonNull ViewGroup parent, int type) {
                TextView row = new TextView(parent.getContext());
                row.setLayoutParams(new RecyclerView.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT,
                        Math.round(48f * row.getResources().getDisplayMetrics().density)));
                return new RecyclerView.ViewHolder(row) {};
            }

            @Override
            public void onBindViewHolder(@NonNull RecyclerView.ViewHolder holder, int position) {
                ((TextView) holder.itemView).setText("测试条目 " + position);
            }

            @Override
            public int getItemCount() {
                return 60;
            }
        });
        layOutRows(fragment.requireView());
        assertTrue("fixture list must be scrollable", recycler.canScrollVertically(1));
        return recycler;
    }

    private static void layOutRows(View recycler) {
        int width = recycler.getWidth();
        int height = recycler.getHeight();
        assertTrue("fixture list must be laid out", width > 0 && height > 0);
        recycler.measure(View.MeasureSpec.makeMeasureSpec(width, View.MeasureSpec.EXACTLY),
                View.MeasureSpec.makeMeasureSpec(height, View.MeasureSpec.EXACTLY));
        recycler.layout(recycler.getLeft(), recycler.getTop(), recycler.getRight(), recycler.getBottom());
    }
}
