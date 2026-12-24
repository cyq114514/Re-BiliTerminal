package com.RobinNotBad.BiliClient.activity.base;

import android.os.Bundle;
import android.view.InputDevice;
import android.view.MotionEvent;
import android.view.View;
import android.view.ViewGroup;

import androidx.annotation.NonNull;
import androidx.recyclerview.widget.LinearLayoutManager;
import androidx.recyclerview.widget.RecyclerView;

import com.RobinNotBad.BiliClient.R;

import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.Robolectric;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.annotation.Config;

import static org.junit.Assert.assertTrue;

/**
 * 表冠滚到列表底部时的分页兜底（收藏夹等分页列表）。
 *
 * <p>旧行为：列表已经到底后，表冠事件被基类定位不到可滚目标而吃掉，不产生 onScrolled，
 * 页面收不到加载更多回调。新行为：RefreshListActivity 在表冠到底时补触发一次 goOnLoad。
 */
@RunWith(RobolectricTestRunner.class)
@Config(sdk = 33)
public class CrownLoadMoreTest {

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
            return new RecyclerView.ViewHolder(item) {
            };
        }

        @Override
        public void onBindViewHolder(@NonNull RecyclerView.ViewHolder holder, int position) {
        }

        @Override
        public int getItemCount() {
            return count;
        }
    }

    public static class ProbeListActivity extends RefreshListActivity {
        @Override
        protected void onCreate(Bundle savedInstanceState) {
            setTheme(R.style.Theme_BiliClient);
            super.onCreate(savedInstanceState);
        }
    }

    private static MotionEvent crownEvent(long eventTimeMs, float axis) {
        MotionEvent.PointerProperties props = new MotionEvent.PointerProperties();
        props.id = 0;
        props.toolType = MotionEvent.TOOL_TYPE_UNKNOWN;
        MotionEvent.PointerCoords coords = new MotionEvent.PointerCoords();
        coords.setAxisValue(MotionEvent.AXIS_SCROLL, axis);
        return MotionEvent.obtain(0L, eventTimeMs, MotionEvent.ACTION_SCROLL, 1,
                new MotionEvent.PointerProperties[]{props},
                new MotionEvent.PointerCoords[]{coords}, 0, 0, 1f, 1f, 0, 0,
                InputDevice.SOURCE_ROTARY_ENCODER, 0);
    }

    @Test
    public void crownAtBottomTriggersLoadMoreEvenWithoutScrollCallback() {
        ProbeListActivity activity = Robolectric.buildActivity(ProbeListActivity.class)
                .create().start().resume().visible().get();
        activity.recyclerView.setAdapter(new FixedAdapter(30));
        activity.setRefreshing(false);
        activity.recyclerView.measure(
                View.MeasureSpec.makeMeasureSpec(400, View.MeasureSpec.EXACTLY),
                View.MeasureSpec.makeMeasureSpec(600, View.MeasureSpec.EXACTLY));
        activity.recyclerView.layout(0, 0, 400, 600);

        // 先滚到底（此时还没挂分页监听，不会触发加载），模拟列表停在底部。
        for (int i = 0; i < 100 && activity.recyclerView.canScrollVertically(1); i++) {
            activity.recyclerView.scrollBy(0, 2000);
        }
        assertTrue(!activity.recyclerView.canScrollVertically(1));

        final int[] loads = {0};
        activity.setOnLoadMoreListener(page -> loads[0]++);

        MotionEvent first = crownEvent(1000L, -1f);
        assertTrue(activity.dispatchGenericMotionEvent(first));
        first.recycle();
        assertTrue("表冠在列表底部应触发加载更多", loads[0] == 1);

        // loadingMore 已置位：持续转动不重复请求。
        MotionEvent second = crownEvent(1200L, -1f);
        activity.dispatchGenericMotionEvent(second);
        second.recycle();
        assertTrue(loads[0] == 1);
    }
}
