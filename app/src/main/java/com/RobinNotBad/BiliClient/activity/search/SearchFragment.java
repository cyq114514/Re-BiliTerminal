package com.RobinNotBad.BiliClient.activity.search;

import android.app.Activity;
import android.os.Bundle;
import android.view.LayoutInflater;
import android.view.MotionEvent;
import android.view.View;
import android.view.ViewGroup;
import android.widget.TextView;

import androidx.annotation.NonNull;
import androidx.fragment.app.Fragment;
import androidx.recyclerview.widget.LinearLayoutManager;
import androidx.recyclerview.widget.RecyclerView;
import androidx.swiperefreshlayout.widget.SwipeRefreshLayout;

import com.RobinNotBad.BiliClient.R;
import com.RobinNotBad.BiliClient.listener.OnLoadMoreListener;
import com.RobinNotBad.BiliClient.ui.widget.recycler.CustomGridManager;
import com.RobinNotBad.BiliClient.ui.widget.recycler.CustomLinearManager;
import com.RobinNotBad.BiliClient.ui.widget.recycler.ScreenCenterScroll;
import com.RobinNotBad.BiliClient.util.MsgUtil;
import com.RobinNotBad.BiliClient.util.SharedPreferencesUtil;
import com.RobinNotBad.BiliClient.util.ToolsUtil;
import com.RobinNotBad.BiliClient.util.view.ImageAutoLoadScrollListener;

public class SearchFragment extends Fragment {
    public SwipeRefreshLayout swipeRefreshLayout;
    public RecyclerView recyclerView;
    public TextView emptyView;
    public OnLoadMoreListener listener;
    public SwipeRefreshLayout.OnRefreshListener refreshListener;
    public String keyword;
    public boolean bottom = false;
    public int page = 1;
    //列表代际：换关键词/刷新时自增，在途的旧请求凭代际整体作废，
    //避免旧关键词的迟到响应 addAll 进新列表（此前仅 ReplyFragment 有此守卫）
    public volatile int loadGeneration = 0;
    public long lastLoadTimestamp;
    public boolean refreshable = false;

    //A2：列表顶部的"下拉唤出头部"判定。按下时记录起点，移动超过 24dp 才展开
    private float pullStartY;
    private boolean pullArmed;

    @Override
    public View onCreateView(LayoutInflater inflater, ViewGroup container, Bundle savedInstanceState) {
        return inflater.inflate(R.layout.fragment_simple_refresh, container, false);
    }

    @Override
    public void onViewCreated(@NonNull View view, Bundle savedInstanceState) {
        super.onViewCreated(view, savedInstanceState);
        //视图重建（旋屏/切页/返回）后列表是新的，但 Fragment 实例与在途请求还在；
        //不推进代际的话，旧请求的 appendPage 会写进刚重建的空列表
        loadGeneration++;
        emptyView = view.findViewById(R.id.emptyTip);

        swipeRefreshLayout = view.findViewById(R.id.swipeRefreshLayout);
        swipeRefreshLayout.setEnabled(false);

        recyclerView = view.findViewById(R.id.recyclerView);
        recyclerView.setLayoutManager(getLayoutManager());
        //搜索结果列表：异步加载数据，接入屏幕正中滚动（数据到达后监听自愈重算）
        ScreenCenterScroll.apply(recyclerView);
        recyclerView.addOnScrollListener(new RecyclerView.OnScrollListener() {
            @Override
            public void onScrollStateChanged(@NonNull RecyclerView recyclerView, int newState) {
                super.onScrollStateChanged(recyclerView, newState);
                //滚动状态边界转发：Activity 头部翻转的"一次手势一次机会"靠 DRAGGING/IDLE 解锁
                if (requireActivity() instanceof SearchActivity) {
                    ((SearchActivity) requireActivity()).onRecyclerViewScrollState(newState);
                }

                if (newState != RecyclerView.SCROLL_STATE_DRAGGING) return;

                //到顶不再"一按下就展开"（2026-11-22）：原来这里无条件强制展开，
                //快速滑动/轻触屏幕顶部都会把刚收起的头部弹回来。改由下面的触摸监听判断
                //用户是否真的向下拖过一段距离（A2）
                if (recyclerView.canScrollVertically(-1)) {
                    if (listener != null && !recyclerView.canScrollVertically(1) && !swipeRefreshLayout.isRefreshing() && !bottom) {
                        goOnLoad();
                    }
                }
            }

            @Override
            public void onScrolled(@NonNull RecyclerView recyclerView, int dx, int dy) {
                super.onScrolled(recyclerView, dx, dy);
                if (listener != null) {
                    RecyclerView.LayoutManager lm = recyclerView.getLayoutManager();
                    int lastItemPosition = -1;
                    int itemCount = 0;
                    if (lm instanceof LinearLayoutManager) {
                        LinearLayoutManager manager = (LinearLayoutManager) lm;
                        lastItemPosition = manager.findLastVisibleItemPosition();
                        itemCount = manager.getItemCount();
                    }
                    if (lastItemPosition >= (itemCount - 3) && dy > 0 && !swipeRefreshLayout.isRefreshing() && !bottom) {// 滑动到倒数第三个就可以刷新了
                        goOnLoad();
                    }

                    if (requireActivity() instanceof SearchActivity) {
                        SearchActivity activity = (SearchActivity) requireActivity();
                        activity.onScrolled(dy);
                    }
                }
            }
        });

        //A2：列表已在顶部、头部已收起时，手指向下拖过 24dp 才展开头部。
        //原来在 DRAGGING 一进来就强制展开，轻触屏幕顶部（列表本来就在顶）也会弹头。
        //返回 false 不拦截：RecyclerView 的滚动、长按、点击全部照常
        recyclerView.setOnTouchListener((v, event) -> {
            Activity host = getActivity();
            if (!(host instanceof SearchActivity)) return false;
            SearchActivity activity = (SearchActivity) host;
            switch (event.getActionMasked()) {
                case MotionEvent.ACTION_DOWN:
                    pullStartY = event.getY();
                    pullArmed = !activity.isSearchBarVisible() && !recyclerView.canScrollVertically(-1);
                    break;
                case MotionEvent.ACTION_MOVE:
                    if (pullArmed && event.getY() - pullStartY >= ToolsUtil.dp2px(24f)) {
                        pullArmed = false;
                        activity.showHeaderOnPull();
                    }
                    break;
                case MotionEvent.ACTION_UP:
                case MotionEvent.ACTION_CANCEL:
                    pullArmed = false;
                    break;
            }
            return false;
        });
        ImageAutoLoadScrollListener.install(recyclerView);
    }

    public void setAdapter(RecyclerView.Adapter<?> adapter) {
        runOnUiThread(() -> recyclerView.setAdapter(adapter));
    }

    public void setOnRefreshListener(SwipeRefreshLayout.OnRefreshListener listener) {
        this.refreshListener = listener;
    }

    public void setRefreshing(boolean bool) {
        runOnUiThread(() -> swipeRefreshLayout.setRefreshing(bool));
    }

    public void setOnLoadMoreListener(OnLoadMoreListener loadMore) {
        listener = loadMore;
    }

    private void goOnLoad() {
        long timeCurrent = System.currentTimeMillis();
        if (timeCurrent - lastLoadTimestamp > 100) {
            swipeRefreshLayout.setRefreshing(true);
            page++;
            listener.onLoad(page);
            lastLoadTimestamp = timeCurrent;
        }
    }

    public void setBottom(boolean bool) {
        bottom = bool;
        if (page == 1) showEmptyView(bool);
        else if (bool && isAdded()) {
            MsgUtil.showMsg("已经到底啦OwO");
        }
    }

    public void runOnUiThread(Runnable runnable) {
        if (isAdded()) requireActivity().runOnUiThread(runnable);
    }

    public void showEmptyView(boolean empty) {
        if (emptyView != null) {
            runOnUiThread(() -> {
                emptyView.setOnClickListener(null);
                emptyView.setVisibility(empty ? View.VISIBLE : View.GONE);
            });
        }
    }

    /** 带文案的空态/失败态：失败与「真没结果」必须能区分（X-10），线程安全 */
    public void showEmptyView(String message) {
        if (emptyView != null) {
            runOnUiThread(() -> {
                emptyView.setOnClickListener(null);
                emptyView.setText(message);
                emptyView.setVisibility(View.VISIBLE);
            });
        }
    }

    /**
     * 失败态：文案 + 点击重试。
     *
     * <p>原来失败只弹一句 toast 与静态文案，用户唯一的出口是退出重搜；
     * 这里把空态本身变成重试入口。pages 只有搜索页在用，其他列表的失败态不受影响。
     */
    public void showRetryView(String message) {
        if (emptyView == null) return;
        runOnUiThread(() -> {
            emptyView.setText(message);
            emptyView.setVisibility(View.VISIBLE);
            emptyView.setOnClickListener(v -> retryRefresh());
        });
    }

    /**
     * 失败态重试：绕开 refreshable 状态机。
     *
     * <p>{@link #refresh()} 在第一次加载后就把 refreshable 置 false，失败时再点会被直接挡掉，
     * 用户看到的是"点了没反应"。这里先把它放回可刷新态再走同一条链路。
     */
    public void retryRefresh() {
        if (refreshListener == null) return;
        refreshable = true;
        refresh();
    }

    public boolean isRefreshing() {
        if (swipeRefreshLayout != null) return swipeRefreshLayout.isRefreshing();
        return false;
    }

    public void report(Throwable e) {
        MsgUtil.err(e);
    }

    public void loadFail() {
        page--;
        MsgUtil.showMsgLong("加载失败");
        setRefreshing(false);
    }

    public void loadFail(Throwable e) {
        page--;
        report(e);
        setRefreshing(false);
    }

    public RecyclerView.LayoutManager getLayoutManager() {
        return SharedPreferencesUtil.getBoolean("ui_landscape", false)
                ? new CustomGridManager(requireContext(), 3)
                : new CustomLinearManager(requireContext());
    }

    public void update(String keyword) {
        loadGeneration++;   //关键词变了，旧关键词的在途请求全部作废
        this.page = 1;
        this.keyword = keyword;
        this.refreshable = true;
        setBottom(false);
    }

    //当前排序档位（B站 search/type 的 order 参数值，totalrank=综合排序）。
    //volatile：档位在主线程写、加载在 CenterThreadPool 后台线程读，没有 happens-before 边界时
    //后台可能读到旧值——表现为"点了排序但拉回来的还是旧排序的结果"
    public volatile String sortOrder = "totalrank";

    /**
     * 本分类支持的排序档位，每项为 {显示名, order 参数值}；空数组 = 该分类不支持排序
     * （番剧/用户/直播的排序键与视频不通用，不硬套）。
     */
    public String[][] sortOptions() {
        return new String[0][];
    }

    public String getSortOrder() {
        return sortOrder;
    }

    /**
     * 切换排序档位：同值短路；否则作废在途请求（loadGeneration 自增，连同排序快照一起兜住
     * 迟到响应）、清列表重拉第一页。由 SearchActivity 的排序弹窗调用，
     * 只对 sortOptions 非空的分类可用。
     */
    public void selectSort(String order) {
        if (order == null || order.equals(sortOrder)) return;
        sortOrder = order;
        loadGeneration++;
        page = 1;
        bottom = false;
        refreshable = true; //走 refresh() 的正常消费路径，保持"页面切换才刷新"的状态机一致
        refresh();
    }

    public void refresh() {
        if (!refreshable) return;
        refreshable = false;
        setRefreshing(true);
        refreshListener.onRefresh();
    }

    protected void refreshInternal() {
    }
}
