package com.RobinNotBad.BiliClient.activity.base;

import android.os.Bundle;
import android.view.LayoutInflater;
import android.view.View;
import android.view.ViewGroup;
import android.widget.TextView;

import androidx.annotation.NonNull;
import androidx.recyclerview.widget.LinearLayoutManager;
import androidx.recyclerview.widget.RecyclerView;
import androidx.swiperefreshlayout.widget.SwipeRefreshLayout;

import com.RobinNotBad.BiliClient.R;
import com.RobinNotBad.BiliClient.listener.OnLoadMoreListener;
import com.RobinNotBad.BiliClient.ui.theme.ThemeManager;
import com.RobinNotBad.BiliClient.ui.widget.recycler.CustomGridManager;
import com.RobinNotBad.BiliClient.ui.widget.recycler.CustomLinearManager;
import com.RobinNotBad.BiliClient.util.MsgUtil;
import com.RobinNotBad.BiliClient.util.SharedPreferencesUtil;
import com.RobinNotBad.BiliClient.util.view.ImageAutoLoadScrollListener;
import com.RobinNotBad.BiliClient.util.view.LoadMoreTipController;
import com.RobinNotBad.BiliClient.util.view.LoadMoreTipPolicy;

/*
跟RefreshListActivity基本相同
2024-05-02
 */

public class RefreshListFragment extends BaseFragment {
    public SwipeRefreshLayout swipeRefreshLayout;
    public RecyclerView recyclerView;
    public TextView emptyView;
    public OnLoadMoreListener listener;
    /** 已注册的刷新回调；保留引用以便 triggerRefresh()/网络恢复时程序化触发 */
    private SwipeRefreshLayout.OnRefreshListener refreshListener;
    //volatile：子类的后台加载循环读、主线程写（如 ReplyFragment 的世代守卫内落库）
    public volatile boolean bottom = false;
    public int page = 1;
    public long lastLoadTimestamp;
    public boolean force_single_column = false;

    /** 底部加载状态条（与三个列表基类共用同一套策略/控制器）。 */
    private LoadMoreTipController loadMoreTip;

    protected final void followListEnd() {
        loadMoreTip.followEnd(recyclerView, getViewLifecycleOwner());
    }

    private final Object loadStateLock = new Object();
    private volatile boolean loadingMore = false;
    private volatile boolean loadFailed = false;
    private volatile boolean emptyShowing = false;
    private volatile boolean fullRefreshing = false;
    private volatile int lastLoadPage = 0;

    @Override
    public View onCreateView(LayoutInflater inflater, ViewGroup container, Bundle savedInstanceState) {
        return inflater.inflate(R.layout.fragment_simple_refresh, container, false);
    }

    @Override
    public void onViewCreated(@NonNull View view, Bundle savedInstanceState) {
        super.onViewCreated(view, savedInstanceState);
        emptyView = view.findViewById(R.id.emptyTip);
        loadMoreTip = new LoadMoreTipController(view.findViewById(R.id.loadMoreTip), this::retryLoadMore);
        swipeRefreshLayout = view.findViewById(R.id.swipeRefreshLayout);
        swipeRefreshLayout.setEnabled(false);
        swipeRefreshLayout.setRefreshing(true);
        //新版美学：刷新指示器与氛围背景同色（与 RefreshListActivity 一致）
        if (SharedPreferencesUtil.getBoolean(SharedPreferencesUtil.NEW_UI_DESIGN, true)) {
            //刷新指示器颜色跟随主题强调色（默认主题下仍是原 #FE679A）
            swipeRefreshLayout.setColorSchemeColors(ThemeManager.getPrimary());
        }
        //初始加载期间联动宿主页面的氛围呼吸
        if (getActivity() instanceof BaseActivity) ((BaseActivity) getActivity()).setAmbientBreathing(true);
        recyclerView = view.findViewById(R.id.recyclerView);
        //列表是滚动加载内容，默认 item 动画（进场淡入/变更交叉淡入）在低配手表上开销明显，关闭
        recyclerView.setItemAnimator(null);
        recyclerView.setHasFixedSize(true);
        recyclerView.setLayoutManager(getLayoutManager());
        //页面样式：让首项/末项都能滚到屏幕正中间（基于屏幕物理中心，非列表可视区中心）
        com.RobinNotBad.BiliClient.ui.widget.recycler.ScreenCenterScroll.apply(recyclerView);
        recyclerView.addOnScrollListener(new RecyclerView.OnScrollListener() {
            @Override
            public void onScrollStateChanged(@NonNull RecyclerView recyclerView, int newState) {
                super.onScrollStateChanged(recyclerView, newState);
                if (listener != null && !recyclerView.canScrollVertically(1) && !isRefreshing()
                        && newState == RecyclerView.SCROLL_STATE_DRAGGING && !bottom && !loadFailed) {
                    goOnLoad();
                }
            }

            @Override
            public void onScrolled(@NonNull RecyclerView recyclerView, int dx, int dy) {
                super.onScrolled(recyclerView, dx, dy);
                if (listener != null) {
                    LinearLayoutManager manager = (LinearLayoutManager) recyclerView.getLayoutManager();
                    assert manager != null;
                    int lastItemPosition = manager.findLastVisibleItemPosition();  //获取最后一个显示的itemPosition
                    int itemCount = manager.getItemCount();
                    if (lastItemPosition >= (itemCount - 3) && dy > 0 && !isRefreshing()
                            && !bottom && !loadFailed) {// 滑动到倒数第三个就可以刷新了
                        goOnLoad();
                    }
                }
            }
        });
        ImageAutoLoadScrollListener.install(recyclerView);
    }

    public void setAdapter(RecyclerView.Adapter<?> adapter) {
        runOnUiThread(() -> recyclerView.setAdapter(adapter));
    }

    public void setOnRefreshListener(SwipeRefreshLayout.OnRefreshListener listener) {
        this.refreshListener = listener == null ? null : () -> {
            synchronized (loadStateLock) {
                fullRefreshing = true;
                loadingMore = false;
                loadFailed = false;
                page = 1;
                lastLoadPage = 0;
            }
            renderLoadMoreTip();
            listener.onRefresh();
        };
        swipeRefreshLayout.setOnRefreshListener(this.refreshListener);
        swipeRefreshLayout.setEnabled(true);
    }

    /**
     * 程序化触发一次刷新：滚动到顶部并回调刷新监听。供按键绑定/网络恢复使用。
     * 没有注册监听时返回 false。
     */
    public boolean triggerRefresh() {
        if (refreshListener == null) return false;
        if (getActivity() == null) return false;
        getActivity().runOnUiThread(() -> {
            if (recyclerView != null) recyclerView.scrollToPosition(0);
            swipeRefreshLayout.setRefreshing(true);
            refreshListener.onRefresh();
        });
        return true;
    }

    public void setRefreshing(boolean bool) {
        if (bool) {
            synchronized (loadStateLock) {
                if (!loadingMore) {
                    fullRefreshing = true;
                    loadFailed = false;
                    emptyShowing = false;
                }
            }
        } else {
            synchronized (loadStateLock) {
                loadingMore = false;
                fullRefreshing = false;
            }
        }
        runOnUiThread(() -> {
            swipeRefreshLayout.setRefreshing(bool);
            //Fragment 宿主若是 BaseActivity，把列表加载态联动到氛围呼吸
            if (getActivity() instanceof BaseActivity) ((BaseActivity) getActivity()).setAmbientBreathing(bool);
            renderLoadMoreTipNow();
        });
    }

    public void setOnLoadMoreListener(OnLoadMoreListener loadMore) {
        listener = loadMore;
    }

    private void goOnLoad() {
        int requestPage;
        long timeCurrent = System.currentTimeMillis();
        synchronized (loadStateLock) {
            if (listener == null || fullRefreshing || loadingMore || loadFailed || bottom) return;
            if (timeCurrent - lastLoadTimestamp <= 100) return;
            loadingMore = true;
            fullRefreshing = false;
            loadFailed = false;
            page++;
            requestPage = page;
            lastLoadPage = requestPage;
            lastLoadTimestamp = timeCurrent;
        }
        renderLoadMoreTipNow();
        swipeRefreshLayout.setRefreshing(true);
        listener.onLoad(requestPage);
    }

    /** 点击底部「加载失败，点击重试」：只重发失败页，不整表刷新。 */
    public boolean retryLoadMore() {
        final int requestPage;
        final LoadMoreTipPolicy.RetryAction action;
        synchronized (loadStateLock) {
            requestPage = lastLoadPage;
            action = LoadMoreTipPolicy.retryAction(loadFailed, loadingMore || fullRefreshing,
                    requestPage, refreshListener != null, listener != null);
            if (action == LoadMoreTipPolicy.RetryAction.NONE) return false;
            page = requestPage;
            loadingMore = action == LoadMoreTipPolicy.RetryAction.PAGE;
            fullRefreshing = !loadingMore;
            loadFailed = false;
            lastLoadTimestamp = System.currentTimeMillis();
        }
        renderLoadMoreTipNow();
        runOnUiThread(() -> {
            if (swipeRefreshLayout != null) swipeRefreshLayout.setRefreshing(true);
        });
        if (action == LoadMoreTipPolicy.RetryAction.FIRST) refreshListener.onRefresh();
        else listener.onLoad(requestPage);
        return true;
    }

    public void setBottom(boolean bool) {
        synchronized (loadStateLock) {
            bottom = bool;
            if (bool) loadingMore = false;
            loadFailed = false;
        }
        renderLoadMoreTip();
    }

    public void showEmptyView() {
        if (emptyView != null) {
            synchronized (loadStateLock) {
                emptyShowing = true;
            }
            renderLoadMoreTip();
            runOnUiThread(() -> {
                recyclerView.setVisibility(View.GONE);
                emptyView.setVisibility(View.VISIBLE);
            });
        }
    }

    /** 带文案的空态/错误态（与 RefreshListActivity 同口径），线程安全 */
    public void showEmptyView(String message) {
        if (emptyView != null) {
            synchronized (loadStateLock) {
                emptyShowing = true;
            }
            renderLoadMoreTip();
            runOnUiThread(() -> {
                emptyView.setText(message);
                recyclerView.setVisibility(View.GONE);
                emptyView.setVisibility(View.VISIBLE);
            });
        }
    }

    public void hideEmptyView() {
        if (emptyView != null) {
            synchronized (loadStateLock) {
                emptyShowing = false;
            }
            renderLoadMoreTip();
            runOnUiThread(() -> {
                recyclerView.setVisibility(View.VISIBLE);
                emptyView.setVisibility(View.GONE);
            });
        }
    }

    public boolean isRefreshing() {
        if (swipeRefreshLayout != null) return swipeRefreshLayout.isRefreshing();
        return false;
    }

    public void report(Throwable e) {
        MsgUtil.err(e);
    }

    /** 自定义失败路径：恢复页码到失败请求页并显示底部重试条。 */
    public void markLoadFailed(int requestedPage) {
        int failedPage = Math.max(1, requestedPage);
        synchronized (loadStateLock) {
            lastLoadPage = failedPage;
            page = failedPage > 1 ? failedPage - 1 : 1;
            loadingMore = false;
            fullRefreshing = false;
            loadFailed = true;
        }
        renderLoadMoreTip();
        runOnUiThread(() -> {
            if (swipeRefreshLayout != null) swipeRefreshLayout.setRefreshing(false);
        });
    }

    private void failCurrentLoad(Throwable failure, boolean toast) {
        int failedPage;
        synchronized (loadStateLock) {
            failedPage = Math.max(1, page);
            lastLoadPage = failedPage;
            page = failedPage > 1 ? failedPage - 1 : 1;
            loadingMore = false;
            fullRefreshing = false;
            loadFailed = true;
        }
        if (toast) MsgUtil.showMsgLong("加载失败");
        if (failure != null) report(failure);
        renderLoadMoreTip();
        runOnUiThread(() -> {
            if (swipeRefreshLayout != null) swipeRefreshLayout.setRefreshing(false);
        });
    }

    public void loadFail() {
        failCurrentLoad(null, true);
    }

    public void loadFail(Throwable e) {
        failCurrentLoad(e, false);
    }

    private void renderLoadMoreTip() {
        runOnUiThread(this::renderLoadMoreTipNow);
    }

    /** 预取时可只保留刷新动画，不影响失败重试和末页提示。 */
    protected boolean showLoadingFooter() {
        return true;
    }

    private void renderLoadMoreTipNow() {
        LoadMoreTipController controller = loadMoreTip;
        if (controller == null) return;
        LoadMoreTipPolicy.State state;
        synchronized (loadStateLock) {
            if (listener == null || fullRefreshing) {
                state = LoadMoreTipPolicy.State.HIDDEN;
            } else {
                state = LoadMoreTipPolicy.stateOf(loadingMore, loadFailed, bottom, emptyShowing);
            }
        }
        if (state == LoadMoreTipPolicy.State.LOADING && !showLoadingFooter()) {
            state = LoadMoreTipPolicy.State.HIDDEN;
        }
        controller.render(state);
    }

    @Override
    public void onDestroyView() {
        if (loadMoreTip != null) loadMoreTip.release();
        loadMoreTip = null;
        super.onDestroyView();
    }

    public RecyclerView.LayoutManager getLayoutManager() {
        return SharedPreferencesUtil.getBoolean("ui_landscape", false) && !force_single_column
                ? new CustomGridManager(requireContext(), 3)
                : new CustomLinearManager(requireContext());
    }

    public void setForceSingleColumn() {
        force_single_column = true;
    }
}
