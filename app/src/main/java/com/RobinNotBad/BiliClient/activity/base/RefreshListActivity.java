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
import com.RobinNotBad.BiliClient.ui.theme.ThemeManager;
import com.RobinNotBad.BiliClient.util.MsgUtil;
import com.RobinNotBad.BiliClient.util.SharedPreferencesUtil;
import com.RobinNotBad.BiliClient.util.view.LoadMoreTipController;
import com.RobinNotBad.BiliClient.util.view.LoadMoreTipPolicy;


/*
尝试造轮子以减少代码量
2024-05-01
 */

public class RefreshListActivity extends BaseActivity {
    public SwipeRefreshLayout swipeRefreshLayout;
    public RecyclerView recyclerView;
    public TextView emptyView;
    public OnLoadMoreListener listener;
    /** 已注册的刷新回调；保留引用以便 triggerRefresh()/网络恢复时程序化触发 */
    private SwipeRefreshLayout.OnRefreshListener refreshListener;
    //加载更多监听器在子类里于后台线程写、滚动监听在主线程读，必须 volatile 保证可见性（与 RefreshListFragment.bottom 保持一致）
    public volatile boolean bottom = false;
    public int page = 1;
    public long lastLoadTimestamp;

    /**
     * 底部加载状态条：四个列表基类共用同一份策略/控制器（见 LoadMoreTipPolicy）。
     * 分页状态用独立锁保护；UI 渲染统一 post 到主线程。
     */
    private LoadMoreTipController loadMoreTip;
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
        setContentView(R.layout.activity_simple_refresh);
        emptyView = findViewById(R.id.emptyTip);
        loadMoreTip = new LoadMoreTipController(findViewById(R.id.loadMoreTip), this::retryLoadMore);
        swipeRefreshLayout = findViewById(R.id.swipeRefreshLayout);
        swipeRefreshLayout.setEnabled(false);
        swipeRefreshLayout.setRefreshing(true);
        //新版美学：刷新指示器与氛围背景同色；初始加载期间氛围呼吸
        if (SharedPreferencesUtil.getBoolean(SharedPreferencesUtil.NEW_UI_DESIGN, true)) {
            //刷新指示器颜色跟随主题强调色（默认主题下仍是原 #FE679A）
            swipeRefreshLayout.setColorSchemeColors(ThemeManager.getPrimary());
            setAmbientBreathing(true);
        }
        recyclerView = findViewById(R.id.recyclerView);
        recyclerView.setHasFixedSize(true);
        //列表是滚动加载内容，默认 item 动画在低配手表上开销明显，关闭
        recyclerView.setItemAnimator(null);
        recyclerView.setLayoutManager(getLayoutManager());
        //页面样式：让首项/末项都能滚到屏幕正中间（基于屏幕物理中心，非列表可视区中心）
        com.RobinNotBad.BiliClient.ui.widget.recycler.ScreenCenterScroll.apply(recyclerView);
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
                            && !bottom && !loadFailed) {// 滑动到倒数第三个就可以刷新了
                        goOnLoad();
                    }
                }
            }
        });
    }

    /**
     * 表冠滚到列表底部时的加载更多兜底。
     *
     * <p>表冠滚动由 {@link BaseActivity#dispatchGenericMotionEvent} 直接调
     * {@code scrollBy}，页面只能靠 {@link RecyclerView.OnScrollListener#onScrolled}
     * 触发分页；一旦已经滚到最底（{@code canScrollVertically(1)} 为 false），基类找不到
     * 可继续滚的目标就会直接吃掉事件，不再产生滚动回调，表现为「滚到底不自动加载」。
     * 这里在事件被消费后补一次到底触发；{@link #goOnLoad()} 自带
     * listener/bottom/loadFailed/loadingMore/100ms 节流保护，连续转动不会重复请求。
     */
    @Override
    public boolean dispatchGenericMotionEvent(android.view.MotionEvent ev) {
        boolean handled = super.dispatchGenericMotionEvent(ev);
        if (!handled || ev == null || listener == null || recyclerView == null
                || !recyclerView.isShown() || bottom || loadFailed || loadingMore) {
            return handled;
        }
        if (!com.RobinNotBad.BiliClient.util.RotaryScrollHelper.isRotaryScroll(ev)
                || !com.RobinNotBad.BiliClient.util.RotaryScrollHelper.isRotaryEnabled(this)) {
            return handled;
        }
        //与 BaseActivity 同一换算口径：轴值 < 0 → dy > 0 → 向列表末尾滚动。
        if (com.RobinNotBad.BiliClient.util.RotaryScrollHelper.rotaryAxisValue(ev) < 0f
                && !recyclerView.canScrollVertically(1)) {
            goOnLoad();
        }
        return handled;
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
     * 程序化触发一次刷新：滚动到顶部并回调已注册的刷新监听，等价于一次下拉。
     *
     * <p>公开入口，供按键绑定/网络恢复等场景使用；没有注册监听时返回 false，
     * 调用方可据此决定是否给出提示，避免"点了没反应"。
     */
    public boolean triggerRefresh() {
        if (refreshListener == null) return false;
        runOnUiThread(() -> {
            if (recyclerView != null) recyclerView.scrollToPosition(0);
            swipeRefreshLayout.setRefreshing(true);
            refreshListener.onRefresh();
        });
        return true;
    }

    @Override
    protected void onNetworkRestored() {
        //网络恢复：先让宿主页自己的列表刷新，再交给基类递归处理内嵌的 RefreshListFragment
        triggerRefresh();
        super.onNetworkRestored();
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

    /**
     * 带文案的空态/错误态：空数据与加载失败共用同一控件，但必须能靠文案区分——
     * 此前失败态复用默认「啥都木有~」，把"加载失败"伪装成"没有记录"（批次2/X-32）。
     * 线程安全：任意线程调用，内部切主线程。
     */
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

    /**
     * 整页刷新与加载更多的转圈都走这里：loadingMore 由 goOnLoad 先置位，因此
     * 分页请求内部调用 setRefreshing(true) 不会被误判为整页刷新（底部条仍显示“正在加载…”）。
     */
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
            //加载态与氛围呼吸联动：数据到位即停，与 WearBili 的加载呼吸一致
            setAmbientBreathing(bool);
            renderLoadMoreTipNow();
        });
    }

    public void setOnLoadMoreListener(OnLoadMoreListener loadMore) {
        listener = loadMore;
    }

    /**
     * 从「设置项搜索」跳进来时，把列表滚到命中的那一条。
     *
     * <p>只滚不highlight：设置项没有统一的"命中"样式，高亮要改每个 cell 的渲染。
     * 命中项落在屏幕顶端已经足够——用户是照着搜索结果点进来的。
     */
    public void scrollToSettingTitle(java.util.List<com.RobinNotBad.BiliClient.model.SettingSection> sections) {
        if (sections == null || getIntent() == null) return;
        String target = getIntent().getStringExtra(
                com.RobinNotBad.BiliClient.activity.settings.SettingSearchActivity.EXTRA_SCROLL_TITLE);
        if (target == null || target.isEmpty()) return;
        int index = -1;
        for (int i = 0; i < sections.size(); i++) {
            if (target.equals(sections.get(i).name)) {
                index = i;
                break;
            }
        }
        if (index < 0) return;
        final int position = index;
        recyclerView.post(() -> {
            RecyclerView.LayoutManager manager = recyclerView.getLayoutManager();
            if (manager instanceof LinearLayoutManager)
                ((LinearLayoutManager) manager).scrollToPositionWithOffset(position, 0);
            else
                recyclerView.scrollToPosition(position);
        });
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

    /**
     * 点击底部「加载失败，点击重试」：只重发失败的下一页，不清空/不整表刷新，
     * 恢复页码到失败那一页后回调 listener。
     */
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
                loadFailed = false;
            } else {
                loadFailed = false;
            }
        }
        renderLoadMoreTip();
    }

    /** 自定义失败路径（不降级弹 toast/不重复扣页码）：按失败请求页恢复分页并显示底部重试条。 */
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
            setAmbientBreathing(false);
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
            setAmbientBreathing(false);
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

    /** 主线程渲染当前底部状态；listener 为空（非分页列表）时不显示。 */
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
        super.onDestroy();
    }
}
