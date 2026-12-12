package com.RobinNotBad.BiliClient.ui.widget;

import android.view.View;

import androidx.annotation.NonNull;
import androidx.recyclerview.widget.RecyclerView;

/**
 * 嵌入列表顶部、随页面滚动的刷新按钮。
 *
 * <p>与固定在顶栏的刷新按钮不同：本 chip 叠在 RecyclerView 之上，
 * 列表向下滚时它随内容一起上移直至滚出屏幕，回到顶部时归位。
 * 点击等价于一次下拉刷新（由调用方传入回调）。未注册刷新回调的页面不显示。
 */
public final class ScrollRefreshHelper {

    private ScrollRefreshHelper() {
    }

    /**
     * 把 chip 绑到列表：点击触发 onRefresh，滚动时跟随平移。
     * 累计上滚距离存在 chip 的 tag 里（int[]），setShown(true) 时归零。
     */
    public static void attach(View chip, RecyclerView recyclerView, Runnable onRefresh) {
        if (chip == null || recyclerView == null) return;
        chip.setTag(new int[]{0}); // offset[0] = 已上滚距离
        chip.setOnClickListener(v -> onRefresh.run());
        recyclerView.addOnScrollListener(new RecyclerView.OnScrollListener() {
            @Override
            public void onScrolled(@NonNull RecyclerView rv, int dx, int dy) {
                if (chip.getVisibility() != View.VISIBLE) return;
                Object tag = chip.getTag();
                if (!(tag instanceof int[])) return;
                int[] offset = (int[]) tag;
                offset[0] = Math.max(0, offset[0] + dy);
                chip.setTranslationY(-offset[0]);
            }
        });
    }

    /** 是否显示 chip（未注册刷新回调 / 开关关闭时隐藏），显示时把滚动偏移归零 */
    public static void setShown(View chip, boolean show) {
        if (chip == null) return;
        Object tag = chip.getTag();
        if (tag instanceof int[]) ((int[]) tag)[0] = 0;
        chip.setTranslationY(0f);
        chip.setVisibility(show ? View.VISIBLE : View.GONE);
    }
}
