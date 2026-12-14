package com.RobinNotBad.BiliClient.activity.reply;

import android.annotation.SuppressLint;
import android.content.Context;
import android.content.Intent;
import android.os.Build;
import android.os.Bundle;
import android.util.DisplayMetrics;
import android.util.Log;
import android.view.Display;
import android.view.WindowManager;

import androidx.annotation.NonNull;
import androidx.recyclerview.widget.LinearLayoutManager;
import androidx.recyclerview.widget.RecyclerView;
import androidx.swiperefreshlayout.widget.SwipeRefreshLayout;

import com.RobinNotBad.BiliClient.R;
import com.RobinNotBad.BiliClient.activity.base.BaseActivity;
import com.RobinNotBad.BiliClient.adapter.ReplyAdapter;
import com.RobinNotBad.BiliClient.api.ReplyApi;
import com.RobinNotBad.BiliClient.event.ReplyEvent;
import com.RobinNotBad.BiliClient.model.ContentType;
import com.RobinNotBad.BiliClient.model.Reply;
import com.RobinNotBad.BiliClient.ui.widget.recycler.CustomLinearManager;
import com.RobinNotBad.BiliClient.ui.widget.recycler.ScreenCenterScroll;
import com.RobinNotBad.BiliClient.util.CenterThreadPool;
import com.RobinNotBad.BiliClient.util.MsgUtil;
import com.RobinNotBad.BiliClient.util.SharedPreferencesUtil;
import com.RobinNotBad.BiliClient.util.TerminalContext;
import com.RobinNotBad.BiliClient.util.ToolsUtil;

import org.greenrobot.eventbus.Subscribe;
import org.greenrobot.eventbus.ThreadMode;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.concurrent.Future;

//评论详细信息
//2023-07-22

public class ReplyInfoActivity extends BaseActivity {

    private long oid, rpid, up_mid;
    private int sort = 0;
    private boolean isManager;
    private ContentType type;
    private RecyclerView recyclerView;
    private SwipeRefreshLayout refreshLayout;
    private ArrayList<Reply> replyList;
    private ReplyAdapter replyAdapter;
    private volatile boolean bottom = false;
    private volatile int page = 1;
    private volatile boolean refreshing = false;
    //代际守卫：refresh()/排序切换自增，在途的"加载更多"结果凭代际作废——
    //否则旧页的子评论会在 refresh 清空列表后被 addAll 进新列表
    private volatile int loadGeneration = 0;
    //已加载子评论的 rpid 集合，作为分页兜底去重，避免重复评论
    private final Set<Long> loadedRpids = new HashSet<>();

    @SuppressLint("MissingInflatedId")
    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        setContentView(R.layout.activity_simple_refresh);

        Intent intent = getIntent();
        rpid = intent.getLongExtra("rpid", 0);
        oid = intent.getLongExtra("oid", 0);
        try {
            type = ContentType.getContentType(intent.getIntExtra("type", 1));
        } catch (ContentType.TerminalIllegalTypeCodeException e) {
            //非法 type（残留/恶意 intent）不再直接崩：提示后退出（批次8）
            MsgUtil.showMsg("评论类型无效");
            finish();
            return;
        }
        up_mid = intent.getLongExtra("up_mid", -1);
        isManager = intent.getBooleanExtra("is_manager", false);

        refreshLayout = findViewById(R.id.swipeRefreshLayout);
        recyclerView = findViewById(R.id.recyclerView);
        refreshLayout.setOnRefreshListener(this::refresh);

        setPageName("评论详情");

        if (SharedPreferencesUtil.getBoolean("ui_landscape", false)) {
            WindowManager windowManager = (WindowManager) getSystemService(Context.WINDOW_SERVICE);
            Display display = windowManager.getDefaultDisplay();
            DisplayMetrics metrics = new DisplayMetrics();
            if (Build.VERSION.SDK_INT >= 17) display.getRealMetrics(metrics);
            else display.getMetrics(metrics);
            int paddings = metrics.widthPixels / 6;
            recyclerView.setPadding(paddings, 0, paddings, 0);
        }


        refreshLayout.setRefreshing(true);
        TerminalContext.getInstance().getReply(type, oid, rpid).observe(this, (rootReplyResult) -> {
            if (!ToolsUtil.isHostAlive(this)) return;
            replyList = new ArrayList<>();
            rootReplyResult.onSuccess((rootReply) -> {
                Future<Integer> future = CenterThreadPool.supplyAsyncWithFuture(() -> ReplyApi.getReplies(oid, rpid, page, type, sort, replyList));
                CenterThreadPool.observe(future, (result) -> {
                    //无回复的评论：楼中楼接口对空回复返回 -1（resp/data 缺失）或 1（到底）。
                    //旧代码把整套 adapter 初始化包在 if(result != -1) 里，result==-1 时什么都没做，
                    //刷新圈一直转、列表空着——用户看到的就是"卡在加载状态"。
                    //无论 result 为何都要先把根评论装进 adapter 并停掉刷新，至少把这条评论显示出来。
                    loadedRpids.clear();
                    loadedRpids.add(rootReply.rpid);   //排除根评论本身，避免其重复出现在子评论列表
                    ReplyApi.filterDuplicateReplies(replyList, loadedRpids);
                    if (replyList.isEmpty() || replyList.get(0) != rootReply) replyList.add(0, rootReply);
                    replyAdapter = new ReplyAdapter(this, replyList, oid, rpid, type.getTypeCode(), sort, up_mid);
                    replyAdapter.isManager = isManager;
                    replyAdapter.isDetail = true;
                    setOnSortSwitch();
                    recyclerView.setLayoutManager(new CustomLinearManager(this));
                    //评论详情是异步加载页面：数据/布局就绪后必须显式接入屏幕正中滚动，
                    //否则 BaseActivity 在 setContentView 早期 apply 时列表尚未就绪，首屏不居中
                    ScreenCenterScroll.apply(recyclerView);
                    recyclerView.setAdapter(replyAdapter);
                    recyclerView.addOnScrollListener(new RecyclerView.OnScrollListener() {
                        @Override
                        public void onScrollStateChanged(@NonNull RecyclerView recyclerView, int newState) {
                            super.onScrollStateChanged(recyclerView, newState);
                        }

                        @Override
                        public void onScrolled(@NonNull RecyclerView recyclerView, int dx, int dy) {
                            super.onScrolled(recyclerView, dx, dy);
                            LinearLayoutManager manager = (LinearLayoutManager) recyclerView.getLayoutManager();
                            assert manager != null;
                            int lastItemPosition = manager.findLastVisibleItemPosition();  //获取最后一个显示的itemPosition
                            int itemCount = manager.getItemCount();
                            if (lastItemPosition >= (itemCount - 3) && dy > 0 && !refreshing && !bottom) {// 滑动到倒数第三个就可以刷新了
                                refreshing = true;
                                CenterThreadPool.run(() -> continueLoading()); //加载第二页
                            }
                        }
                    });
                    refreshLayout.setRefreshing(false);
                    if (result == 1 || result == -1) {
                        //-1 与 1 都视作到底：无回复时不再反复触发翻页请求
                        Log.e("debug", "到底了");
                        bottom = true;
                    }
                }, (error) -> onPullDataFailed(new Exception(error)));
            }).onFailure((error) -> onPullDataFailed(new Exception(error)));
        });
    }


    private void onPullDataFailed(Exception e) {
        MsgUtil.err(e);
        refreshLayout.setRefreshing(false);
    }

    private void continueLoading() {
        if (bottom) return;   //到底拦截，避免无效请求
        final int myGeneration = loadGeneration;
        runOnUiThread(() -> refreshLayout.setRefreshing(true));
        page++;
        try {
            List<Reply> list = new ArrayList<>();
            int result = ReplyApi.getReplies(oid, rpid, page, type, sort, list);
            if (myGeneration != loadGeneration) {
                //在途期间发生了 refresh/排序切换：结果整体过期，丢弃且不回滚 page（已被 refresh 重置）
                refreshing = false;
                runOnUiThread(() -> refreshLayout.setRefreshing(false));
                return;
            }
            if (result != -1) {
                Log.e("debug", "下一页");
                //兜底去重，避免分页边界返回重复子评论
                ReplyApi.filterDuplicateReplies(list, loadedRpids);
                runOnUiThread(() -> {
                    replyList.addAll(list);
                    //数据末位 i 对应 adapter 位 i+1（详情模式头部只有根评论+回复框一个额外格）
                    //旧代码写成 +2，插入位比实际多 1，第二批数据开始通知与数据错位导致列表卡死
                    //排序是本地做的：追加后要按当前档位整体重排，保证热度序不被新页打断
                    applySort();
                    refreshLayout.setRefreshing(false);
                });
                if (result == 1) {
                    //runOnUiThread(()-> MsgUtil.showMsg("到底啦QwQ",this));
                    Log.e("debug", "到底了");
                    bottom = true;
                }
            } else {
                page--;   //翻页失败大概率是到底了（B站-404等），静默结束不弹窗
                bottom = true;
                runOnUiThread(() -> refreshLayout.setRefreshing(false));
            }
            refreshing = false;
        } catch (Exception e) {
            page--;
            refreshing = false;
            runOnUiThread(() -> {
                MsgUtil.err(e);
                refreshLayout.setRefreshing(false);
            });
        }
    }

    @SuppressLint("NotifyDataSetChanged")
    private void refresh() {
        loadGeneration++;   //作废在途的"加载更多"，其结果不得写入清空后的新列表
        page = 1;
        bottom = false;
        loadedRpids.clear();
        refreshLayout.setRefreshing(true);

        TerminalContext.getInstance().getReply(type, oid, rpid).observe(this, (rootReplyResult) -> rootReplyResult.onSuccess((rootReply) -> {
            if (!ToolsUtil.isHostAlive(this)) return;
            List<Reply> list = new ArrayList<>();
            Future<Integer> future = CenterThreadPool.supplyAsyncWithFuture(() -> ReplyApi.getReplies(oid, rpid, page, type, sort, list));
            CenterThreadPool.observe(future, (result) -> {
                if (result != -1) {
                    loadedRpids.add(rootReply.rpid);
                    ReplyApi.filterDuplicateReplies(list, loadedRpids);
                    runOnUiThread(() -> {
                        replyList.clear();
                        replyList.add(0, rootReply);
                        replyList.addAll(list);
                        if (replyAdapter == null) {
                            replyAdapter = new ReplyAdapter(this, replyList, oid, rpid, type.getTypeCode(), sort, up_mid);
                            replyAdapter.isDetail = true;
                            setOnSortSwitch();
                            recyclerView.setAdapter(replyAdapter);
                        }
                        //刷新拿到的是服务端顺序；本地排序档位可能是热度，重排一次保证一致
                        applySort();
                        refreshLayout.setRefreshing(false);
                    });
                    if (result == 1) {
                        Log.e("debug", "到底了");
                        bottom = true;
                    } else bottom = false;
                }
            }, (error) -> {
                this.onPullDataFailed(new Exception(error));
            });
        }).onFailure((error) -> {
            this.onPullDataFailed(new Exception(error));
        }));
    }

    /**
     * 楼中楼排序开关。
     *
     * <p>服务端楼中楼接口没有 sort 参数，传了也不生效，所以这里不重新请求，
     * 只对已加载的评论本地重排：0=按时间，1=按点赞数。
     */
    private void setOnSortSwitch() {
        replyAdapter.setOnSortSwitchListener(position -> {
            sort = (sort == Reply.SORT_TIME ? Reply.SORT_LIKE : Reply.SORT_TIME);
            //适配器里另有一份 sort，用来显示排序按钮文案，必须一起改
            replyAdapter.sort = sort;
            applySort();
        });
    }

    /**
     * 按当前排序重排已加载的楼中楼并刷新列表。
     *
     * <p>第 0 位是根评论，不能参与排序，所以 fromIndex = 1。
     */
    @SuppressLint("NotifyDataSetChanged")
    private void applySort() {
        if (replyList == null || replyList.isEmpty()) return;
        Reply.sortReplies(replyList, sort, 1);
        if (replyAdapter != null) replyAdapter.notifyDataSetChanged();
    }

    @Override
    protected boolean eventBusEnabled() {
        return true;
    }

    //必须留在主线程：直接改 replyList 并通知 RecyclerView，后台线程回调会与布局并发冲突
    @Subscribe(threadMode = ThreadMode.MAIN)
    public void onEvent(ReplyEvent event) {
        if (event.getOid() != oid) return;
        if (replyAdapter == null || replyList == null) return;
        Reply reply = event.getMessage();
        if (reply == null) return;
        //楼中楼详情页：新回复追加到子评论末尾（数据末位 i 对应 adapter 位 i+1，头部固定项是根评论+回复框）
        replyList.add(reply);
        //新回复也要落进当前排序口径：时间序排在末尾，热度序按点赞数落位
        applySort();
        LinearLayoutManager layoutManager = (LinearLayoutManager) recyclerView.getLayoutManager();
        if (layoutManager != null)
            layoutManager.scrollToPositionWithOffset(replyList.size(), 0);
    }
}
