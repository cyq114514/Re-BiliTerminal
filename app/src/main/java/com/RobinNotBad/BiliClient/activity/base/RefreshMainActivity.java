package com.RobinNotBad.BiliClient.activity.base;

import android.os.Bundle;
import android.view.View;
import android.widget.TextView;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;
import androidx.recyclerview.widget.LinearLayoutManager;
import androidx.recyclerview.widget.RecyclerView;
import androidx.swiperefreshlayout.widget.SwipeRefreshLayout;

import com.RobinNotBad.BiliClient.R;
import com.RobinNotBad.BiliClient.listener.OnLoadMoreListener;
import com.RobinNotBad.BiliClient.util.MsgUtil;
import com.RobinNotBad.BiliClient.util.SharedPreferencesUtil;
import com.RobinNotBad.BiliClient.util.view.ImageAutoLoadScrollListener;
import com.RobinNotBad.BiliClient.util.view.LoadMoreTipController;
import com.RobinNotBad.BiliClient.util.view.LoadMoreTipPolicy;


/*
尝试造轮子以减少代码量
2024-05-02
 */

public class RefreshMainActivity extends InstanceActivity {
    public SwipeRefreshLayout swipeRefreshLayout;
    public RecyclerView recyclerView;
    public OnLoadMoreListener listener;
    public boolean bottom = false;
    public int page = 1;
    public long lastLoadTimestamp;
    protected boolean isRefreshing;
    //布局里一直有 emptyTip 节点但从未接线：空数据/失败时列表区纯空白（批次2/X-02）
    public TextView emptyView;

    /** 底部加载状态条（与 RefreshListActivity 共用同一套策略/控制器）。 */
    private LoadMoreTipController loadMoreTip;

    protected final void followListEnd() {
        loadMoreTip.followEnd(recyclerView, this);
    }

    private final Object loadStateLock = new Object();
    private volatile boolean loadingMore = false;
    private volatile boolean loadFailed = false;
    private volatile boolean emptyShowing = false;
    private volatile boolean fullRefreshing = false;
    private volatile int lastLoadPage = 0;

    //帮你findView和设置滚动监测器，自动显示转圈动画
    @Override
    protected void onCreate(@Nullable Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        setContentView(R.layout.activity_simple_main_refresh);
        emptyView = findViewById(R.id.emptyTip);
        loadMoreTip = new LoadMoreTipController(findViewById(R.id.loadMoreTip), this::retryLoadMore);
        swipeRefreshLayout = findViewById(R.id.swipeRefreshLayout);
        swipeRefreshLayout.setEnabled(false);
        swipeRefreshLayout.setRefreshing(true);
        recyclerView = findViewById(R.id.recyclerView);
        recyclerView.setLayoutManager(getLayoutManager());
        //页面样式：让首项/末项都能滚到屏幕正中间（基于屏幕物理中心，非列表可视区中心）
        com.RobinNotBad.BiliClient.ui.widget.recycler.ScreenCenterScroll.apply(recyclerView);
        //与 RefreshListActivity 同口径：低配设备滚动减负（默认 ItemAnimator 在动态页每行增删都在跑）
        recyclerView.setItemAnimator(null);
        recyclerView.setHasFixedSize(true);
        recyclerView.addOnScrollListener(new RecyclerView.OnScrollListener() {
            @Override
            public void onScrollStateChanged(@NonNull RecyclerView recyclerView, int newState) {
                super.onScrollStateChanged(recyclerView, newState);
                if (listener != null && !recyclerView.canScrollVertically(1) && !swipeRefreshLayout.isRefreshing()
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
                    int lastItemPosition = manager.findLastCompletelyVisibleItemPosition();  //获取最后一个完全显示的itemPosition
                    int itemCount = manager.getItemCount();
                    if (lastItemPosition >= (itemCount - 3) && dy > 0 && !swipeRefreshLayout.isRefreshing()
                            && !isRefreshing && !bottom && !loadFailed) {// 滑动到倒数第三个就可以刷新了
                        goOnLoad();
                    }
                }
            }
        });
        ImageAutoLoadScrollListener.install(recyclerView);

        refreshButton = findViewById(R.id.btn_refresh);
        pageTitle = findViewById(R.id.pageName);
        bindRefreshActions();
    }

    private View refreshButton;
    private View pageTitle;

    protected boolean shouldShowRefreshButton() {
        return SharedPreferencesUtil.getBoolean(SharedPreferencesUtil.TOPBAR_REFRESH_ENABLE, true);
    }

    /**标题右留白随刷新按钮显隐：按钮在→预留芯片宽度；按钮不在→标题吃满宽度
     * （1.3.3 反馈：热门/热搜没有刷新按钮，标题却被布局里写死的 80dp 预留压窄）*/
    private int dp(int value) {
        return (int) (value * getResources().getDisplayMetrics().density + 0.5f);
    }

    private void syncTitleMargin(boolean showRefresh) {
        if (pageTitle == null) return;
        android.view.ViewGroup.LayoutParams lp = pageTitle.getLayoutParams();
        if (lp instanceof android.view.ViewGroup.MarginLayoutParams) {
            ((android.view.ViewGroup.MarginLayoutParams) lp).setMarginEnd(dp(showRefresh ? 80 : 8));
            pageTitle.setLayoutParams(lp);
        }
    }
    private void bindRefreshActions() {
        boolean round = getScreenProfile().specialPagesRound;
        boolean show = bindRefreshActions(refreshButton, findViewById(R.id.top),
                findViewById(R.id.timeText), round, shouldShowRefreshButton(),
                refreshListener == null ? null : this::triggerRefresh);
        if (refreshButton != null) syncTitleMargin(show);
    }

    static boolean bindRefreshActions(View button, View titleBar, View clock,
                                      boolean round, boolean showButton, Runnable refresh) {
        boolean show = refresh != null && !round && showButton;
        if (button != null) {
            button.setVisibility(show ? View.VISIBLE : View.GONE);
            button.setOnClickListener(show ? v -> refresh.run() : null);
        }
        View.OnLongClickListener action = refresh == null ? null : v -> {
            refresh.run();
            return true;
        };
        // Bind only the long click; a tap still uses the page's existing menu/back handler.
        if (round && titleBar != null) setRefreshLongClick(titleBar, action);
        // Preserve the old clock shortcut on both shapes, including when the button is disabled.
        if (clock != null) {
            setRefreshLongClick(clock, action);
            // 长按监听会消费短按，显式转给当前页面的菜单或返回动作。
            if (titleBar != null && !clock.hasOnClickListeners())
                clock.setOnClickListener(v -> titleBar.performClick());
        }
        return show;
    }

    private static void setRefreshLongClick(View view, View.OnLongClickListener action) {
        view.setOnLongClickListener(action);
        view.setLongClickable(action != null);
        if (action != null) {
            androidx.core.view.ViewCompat.replaceAccessibilityAction(view,
                    androidx.core.view.accessibility.AccessibilityNodeInfoCompat.AccessibilityActionCompat.ACTION_LONG_CLICK,
                    view.getResources().getString(R.string.refresh), (v, args) -> action.onLongClick(v));
        } else {
            androidx.core.view.ViewCompat.removeAccessibilityAction(view,
                    androidx.core.view.accessibility.AccessibilityNodeInfoCompat.ACTION_LONG_CLICK);
        }
    }

    private SwipeRefreshLayout.OnRefreshListener refreshListener;

    /**
     * 一键刷新：先把列表滚回顶部，再触发与下拉刷新完全相同的回调。
     * 页面没注册刷新回调时按钮不会显示（见 setOnRefreshListener），因此不存在点了没反应的死按钮。
     */
    public void triggerRefresh() {
        if (refreshListener == null) return;
        if (recyclerView != null) recyclerView.scrollToPosition(0);
        swipeRefreshLayout.setRefreshing(true);
        refreshListener.onRefresh();
    }

    @Override
    protected void onNetworkRestored() {
        //网络恢复：主页列表自动重新加载（修复前事件无人消费，纯空转）
        triggerRefresh();
        super.onNetworkRestored();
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
        swipeRefreshLayout.setEnabled(listener != null);
        bindRefreshActions();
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
        isRefreshing = bool;
        runOnUiThread(() -> {
            swipeRefreshLayout.setRefreshing(bool);
            renderLoadMoreTipNow();
        });
    }

    public void setOnLoadMoreListener(OnLoadMoreListener loadMore) {
        listener = loadMore;
    }

    //自动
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
            if (bool) {
                loadingMore = false;
            }
            loadFailed = false;
        }
        renderLoadMoreTip();
    }

    //空态/错误态（与 RefreshListActivity 同口径）；此前布局节点从未接线，失败时纯空白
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

    /** 带文案的空态/错误态，线程安全 */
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

    private void failCurrentLoad(Exception failure, boolean toast) {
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

    public void loadFail(Exception e) {
        failCurrentLoad(e, false);
    }

    private void renderLoadMoreTip() {
        runOnUiThread(this::renderLoadMoreTipNow);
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
        controller.render(state);
    }

    @Override
    protected void onDestroy() {
        if (loadMoreTip != null) loadMoreTip.release();
        loadMoreTip = null;
        super.onDestroy();
    }
}
