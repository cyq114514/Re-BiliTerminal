package com.RobinNotBad.BiliClient.activity.user;

import android.os.Bundle;

import com.RobinNotBad.BiliClient.activity.base.RefreshListActivity;
import com.RobinNotBad.BiliClient.adapter.video.VideoCardAdapter;
import com.RobinNotBad.BiliClient.api.HistoryApi;
import com.RobinNotBad.BiliClient.model.ApiResult;
import com.RobinNotBad.BiliClient.model.VideoCard;
import com.RobinNotBad.BiliClient.util.CenterThreadPool;
import com.RobinNotBad.BiliClient.util.MsgUtil;

import java.util.ArrayList;

//历史记录
//2023-08-18
//2024-04-30

public class HistoryActivity extends RefreshListActivity {

    private final HistoryPageState pages = new HistoryPageState();
    private final ArrayList<VideoCard> videoList = new ArrayList<>();
    private VideoCardAdapter videoCardAdapter;

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        setPageName("历史记录");
        recyclerView.setHasFixedSize(true);
        setOnRefreshListener(() -> requestPage(true));
        requestPage(true);
    }

    // 入口（下拉刷新、滚到底、网络恢复）均由列表主线程分发。
    private void requestPage(boolean refresh) {
        if (isDestroyed() || isFinishing()) return;
        HistoryPageState.Request request = pages.begin(refresh);
        if (request == null) return;
        setRefreshing(true);
        CenterThreadPool.run(() -> {
            // 后台只构建自己的临时列表，不能修改已经被 RecyclerView 使用的数据。
            ArrayList<VideoCard> rows = new ArrayList<>();
            try {
                ApiResult result = HistoryApi.getHistory(request.cursor, rows);
                runOnUiThread(() -> deliver(request, result, rows, null));
            } catch (Exception e) {
                runOnUiThread(() -> deliver(request, null, rows, e));
            }
        });
    }

    private void deliver(HistoryPageState.Request request, ApiResult result,
                         ArrayList<VideoCard> rows, Exception failure) {
        if (isDestroyed() || isFinishing() || !pages.finish(request, result)) return;
        setRefreshing(false);
        if (failure != null || result == null || result.code != 0) {
            if (!request.refresh) page = Math.max(1, page - 1);
            if (videoList.isEmpty()) {
                String reason = result == null || result.message == null || result.message.isEmpty()
                        ? "请检查网络后下拉重试" : result.message + "\n下拉可重试";
                showEmptyView("加载失败：" + reason);
            }
            if (failure != null) report(failure);
            else if (result != null && result.message != null && !result.message.isEmpty())
                MsgUtil.showMsg(result.message);
            return;
        }

        if (request.refresh) {
            page = 1;
            videoList.clear();
        }
        int start = videoList.size();
        videoList.addAll(rows);
        setBottom(result.isBottom);
        if (videoCardAdapter == null) {
            videoCardAdapter = new VideoCardAdapter(this, videoList);
            setOnLoadMoreListener(ignored -> requestPage(false));
            setAdapter(videoCardAdapter);
        } else if (request.refresh) {
            videoCardAdapter.notifyDataSetChanged();
        } else if (!rows.isEmpty()) {
            videoCardAdapter.notifyItemRangeInserted(start, rows.size());
        }
        if (videoList.isEmpty()) showEmptyView("这里还什么都没有~");
        else hideEmptyView();
    }
}
