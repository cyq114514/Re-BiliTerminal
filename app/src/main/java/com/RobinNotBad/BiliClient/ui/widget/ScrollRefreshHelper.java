package com.RobinNotBad.BiliClient.ui.widget;

import android.view.View;

import androidx.annotation.NonNull;
import androidx.core.widget.NestedScrollView;
import androidx.recyclerview.widget.RecyclerView;

/**
 * 嵌入列表/页面顶部、随滚动的刷新按钮。
 *
 * <p>与固定在顶栏的刷新按钮不同：本 chip 叠在顶部（悬浮层），页面向下滚时它随内容
 * 一起上移直至滚出屏幕，回到顶部时归位。点击等价于一次下拉刷新（回调由调用方传入）。
 *
 * <p>定位用「真实滚动偏移相对首次校准值」而非累加 dy：数据刷新（submit）或
 * scrollToPosition 会让滚动位置跳变、dy 事件不对称，累加值会与真实位置失同步，
 * 导致 chip 停在屏幕外再也回不来（用户反馈的「滚回来刷新按钮消失」）。
 * 改用真实偏移后，滚回顶部偏移回到基准值，chip 必然归位。
 */
public final class ScrollRefreshHelper {

    private ScrollRefreshHelper() {
    }

    /**
     * 把 chip 绑到 RecyclerView：点击触发 onRefresh，滚动时按真实偏移平移。
     * 首次 onScrolled 记录基准偏移（屏幕正中滚动会给列表加 paddingTop，基准未必是 0），
     * 之后 chip 位移 = 当前偏移 - 基准，滚回基准时归位。
     */
    public static void attach(View chip, RecyclerView recyclerView, Runnable onRefresh) {
        if (chip == null || recyclerView == null) return;
        chip.setOnClickListener(v -> onRefresh.run());
        final int[] baseline = new int[]{-1}; // -1 = 尚未校准
        recyclerView.addOnScrollListener(new RecyclerView.OnScrollListener() {
            @Override
            public void onScrolled(@NonNull RecyclerView rv, int dx, int dy) {
                if (chip.getVisibility() != View.VISIBLE) return;
                int cur = rv.computeVerticalScrollOffset();
                if (baseline[0] < 0) baseline[0] = cur;
                chip.setTranslationY(-Math.max(0, cur - baseline[0]));
            }
        });
    }

    /**
     * 把 chip 绑到 NestedScrollView（消息主页这类「ScrollView 内嵌列表」的页面）：
     * 点击触发 onRefresh，滚动时按真实 scrollY 平移。NestedScrollView 的 getScrollY()
     * 天然从 0 起算、不受本身 padding 影响，直接用即可。
     * 用 ViewTreeObserver 监听滚动以兼容 minSdk 19（OnScrollChangeListener 需 API 23）。
     */
    public static void attachNested(View chip, NestedScrollView scrollView, Runnable onRefresh) {
        if (chip == null || scrollView == null) return;
        chip.setOnClickListener(v -> onRefresh.run());
        scrollView.getViewTreeObserver().addOnScrollChangedListener(
                () -> {
                    if (chip.getVisibility() != View.VISIBLE) return;
                    chip.setTranslationY(-Math.max(0, scrollView.getScrollY()));
                });
    }

    /** 是否显示 chip（未注册刷新回调 / 开关关闭时隐藏），显示时归位。 */
    public static void setShown(View chip, boolean show) {
        if (chip == null) return;
        chip.setTranslationY(0f);
        chip.setVisibility(show ? View.VISIBLE : View.GONE);
    }
}
