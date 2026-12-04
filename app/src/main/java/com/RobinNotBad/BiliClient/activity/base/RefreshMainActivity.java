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
import com.RobinNotBad.BiliClient.util.ScreenProfile;
import com.RobinNotBad.BiliClient.util.SharedPreferencesUtil;
import com.RobinNotBad.BiliClient.util.view.ImageAutoLoadScrollListener;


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

    //帮你findView和设置滚动监测器，自动显示转圈动画
    @Override
    protected void onCreate(@Nullable Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        setContentView(R.layout.activity_simple_main_refresh);
        emptyView = findViewById(R.id.emptyTip);
        swipeRefreshLayout = findViewById(R.id.swipeRefreshLayout);
        swipeRefreshLayout.setEnabled(false);
        swipeRefreshLayout.setRefreshing(true);
        recyclerView = findViewById(R.id.recyclerView);
        //圆屏：底部安全余量移进列表，卡片铺进弧区不再有水平裁切线（见 BaseActivity 注释）
        applyRoundListEdgeToEdge(recyclerView);
        recyclerView.setLayoutManager(getLayoutManager());
        //与 RefreshListActivity 同口径：低配设备滚动减负（默认 ItemAnimator 在动态页每行增删都在跑）
        recyclerView.setItemAnimator(null);
        recyclerView.setHasFixedSize(true);
        recyclerView.addOnScrollListener(new RecyclerView.OnScrollListener() {
            @Override
            public void onScrollStateChanged(@NonNull RecyclerView recyclerView, int newState) {
                super.onScrollStateChanged(recyclerView, newState);
                if (listener != null && !recyclerView.canScrollVertically(1) && !swipeRefreshLayout.isRefreshing() && newState == RecyclerView.SCROLL_STATE_DRAGGING && !bottom) {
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
                    if (lastItemPosition >= (itemCount - 3) && dy > 0 && !swipeRefreshLayout.isRefreshing() && !isRefreshing && !bottom) {// 滑动到倒数第三个就可以刷新了
                        goOnLoad();
                    }
                }
            }
        });
        ImageAutoLoadScrollListener.install(recyclerView);

        //顶栏一键刷新按钮：与下拉刷新等价，另外把列表滚回顶部。
        //用户诉求原文：推荐流往下翻多了没有想看的内容，得先点别的入口再切回首页才有新内容
        refreshButton = findViewById(R.id.btn_refresh);
        pageTitle = findViewById(R.id.pageName);
        if (refreshButton != null) {
            refreshButton.setOnClickListener(v -> triggerRefresh());
            //显示口径统一走 resolveShowRefresh()（用户开关 ∧ 非圆屏），关闭后长按顶栏时间仍是刷新入口
            boolean showRefresh = resolveShowRefresh();
            refreshButton.setVisibility(showRefresh ? View.VISIBLE : View.GONE);
            syncTitleMargin(showRefresh);
        }
        //长按右上角时间 = 一键刷新（与刷新按钮等价）：按钮隐藏后仍有入口，也不再占地方
        View timeText = findViewById(R.id.timeText);
        if (timeText != null) timeText.setOnLongClickListener(v -> {
            triggerRefresh();
            return true;
        });
    }

    private View refreshButton;
    private View pageTitle;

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
        refreshListener = listener;
        swipeRefreshLayout.setOnRefreshListener(listener);
        swipeRefreshLayout.setEnabled(true);
        //注册了刷新回调才露出按钮：没注册的页面点了不会有任何反应；
        //显隐同时吃「显示主页刷新按钮」开关，避免开关关闭后被这里重新亮回来。
        //必须与 init 同口径：DynamicActivity 等页面在 onCreate 后段才注册回调，
        //这里只查开关的话会把 init 阶段已按圆屏隐藏的按钮重新点亮（2026-11-28 实测踩过）
        if (refreshButton != null) {
            boolean showRefresh = resolveShowRefresh();
            refreshButton.setVisibility(showRefresh ? View.VISIBLE : View.GONE);
            syncTitleMargin(showRefresh);
        }
    }

    /**
     * 顶栏刷新按钮的最终显示口径：用户开关 ∧ 非圆屏。
     *
     * <p>圆屏上顶栏两端的刷新胶囊必出圆，会被 BaseActivity 收进底部常驻「⋮」；
     * 而刷新已有下拉（SwipeRefresh）与长按顶栏时间两个入口，⋮ 为它常驻不值得
     * （2026-11-28 反馈「刷新按钮太占空间」）。圆屏直接不显示；方屏/手机不变。
     */
    private boolean resolveShowRefresh() {
        if (!SharedPreferencesUtil.getBoolean(SharedPreferencesUtil.TOPBAR_REFRESH_ENABLE, true)) return false;
        try {
            return !ScreenProfile.isRoundUi(this);
        } catch (Throwable t) {
            //形态判定异常时按方屏处理：宁多显示一个按钮，不要丢刷新入口
            return true;
        }
    }

    public void setRefreshing(boolean bool) {
        runOnUiThread(() -> swipeRefreshLayout.setRefreshing(bool));
        isRefreshing = bool;
    }

    public void setOnLoadMoreListener(OnLoadMoreListener loadMore) {
        listener = loadMore;
    }

    //自动
    private void goOnLoad() {
        synchronized (this) {
            long timeCurrent = System.currentTimeMillis();
            if (timeCurrent - lastLoadTimestamp > 100) {
                swipeRefreshLayout.setRefreshing(true);
                page++;
                listener.onLoad(page);
                lastLoadTimestamp = timeCurrent;
            }
        }
    }

    public void setBottom(boolean bool) {
        bottom = bool;
    }

    //空态/错误态（与 RefreshListActivity 同口径）；此前布局节点从未接线，失败时纯空白
    public void showEmptyView() {
        if (emptyView != null) {
            runOnUiThread(() -> {
                recyclerView.setVisibility(View.GONE);
                emptyView.setVisibility(View.VISIBLE);
            });
        }
    }

    /** 带文案的空态/错误态，线程安全 */
    public void showEmptyView(String message) {
        if (emptyView != null) {
            runOnUiThread(() -> {
                emptyView.setText(message);
                recyclerView.setVisibility(View.GONE);
                emptyView.setVisibility(View.VISIBLE);
            });
        }
    }

    public void hideEmptyView() {
        if (emptyView != null) {
            runOnUiThread(() -> {
                recyclerView.setVisibility(View.VISIBLE);
                emptyView.setVisibility(View.GONE);
            });
        }
    }

    public void loadFail() {
        page--;
        MsgUtil.showMsgLong("加载失败");
        setRefreshing(false);
    }

    public void loadFail(Exception e) {
        page--;
        report(e);
        setRefreshing(false);
    }
}
