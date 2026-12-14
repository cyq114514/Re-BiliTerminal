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
import com.RobinNotBad.BiliClient.ui.widget.ScrollRefreshHelper;
import com.RobinNotBad.BiliClient.util.MsgUtil;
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

        //顶栏固定刷新按钮已由「嵌入列表顶部、随页面滚动的刷新 chip」取代：
        //两者同时显示会造成刷新按钮重复（动态/推荐等主页），这里强制隐藏固定按钮，
        //仍保留长按顶栏时间这一刷新入口。
        refreshButton = findViewById(R.id.btn_refresh);
        pageTitle = findViewById(R.id.pageName);
        if (refreshButton != null) refreshButton.setVisibility(View.GONE);
        syncTitleMargin(false);
        //长按时钟与刷新按钮等价：从列表顶部重新加载。
        View timeText = findViewById(R.id.timeText);
        if (timeText != null) timeText.setOnLongClickListener(v -> {
            triggerRefresh();
            return true;
        });
        //嵌入列表顶部、随页面滚动的刷新按钮：点击等价于一次下拉刷新
        scrollRefreshChip = findViewById(R.id.scroll_refresh_chip);
        ScrollRefreshHelper.attach(scrollRefreshChip, recyclerView, this::triggerRefresh);
    }

    private View refreshButton;
    private View pageTitle;
    private View scrollRefreshChip;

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

    /** 顶栏刷新按钮显示开关（上游主线保留；本地随滚动 chip 方案下仍用于长按入口判定）。 */
    protected boolean shouldShowRefreshButton() {
        return SharedPreferencesUtil.getBoolean(SharedPreferencesUtil.TOPBAR_REFRESH_ENABLE, true);
    }

    /**
     * 绑定顶栏/时钟的长按刷新入口（上游主线工具方法）。
     * 本地主页改为随滚动 chip 承载点击刷新，但圆屏长按标题栏、方屏长按时钟的刷新入口仍由此判定。
     */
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
        if (round && titleBar != null) setRefreshLongClick(titleBar, action);
        if (clock != null) setRefreshLongClick(clock, action);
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
        refreshListener = listener;
        swipeRefreshLayout.setOnRefreshListener(listener);
        swipeRefreshLayout.setEnabled(true);
        //固定刷新按钮已让位给随滚动 chip，此处不再把它重新亮回来（避免刷新按钮重复）
        //随滚动刷新按钮：注册了回调且开关打开才显示
        boolean show = refreshListener != null
                && SharedPreferencesUtil.getBoolean(SharedPreferencesUtil.REFRESH_SCROLL_BUTTON_ENABLE, true);
        ScrollRefreshHelper.setShown(scrollRefreshChip, show);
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
