package com.RobinNotBad.BiliClient.activity.live;

import android.annotation.SuppressLint;
import android.os.Bundle;

import com.RobinNotBad.BiliClient.activity.base.RefreshMainActivity;
import com.RobinNotBad.BiliClient.adapter.LiveCardAdapter;
import com.RobinNotBad.BiliClient.api.LiveApi;
import com.RobinNotBad.BiliClient.model.LiveRoom;
import com.RobinNotBad.BiliClient.util.CenterThreadPool;

import java.util.ArrayList;
import java.util.List;

public class RecommendLiveActivity extends RefreshMainActivity {
    private final List<LiveRoom> roomList = new ArrayList<>();
    private LiveCardAdapter adapter;
    private int loadGeneration;

    @SuppressLint("MissingInflatedId")
    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        setPageName("推荐直播");
        setMenuClick();
        adapter = new LiveCardAdapter(this, roomList);
        setAdapter(adapter);
        setOnLoadMoreListener(this::continueLoading);
        setOnRefreshListener(this::refreshRooms);
        refreshRooms();
    }

    private void refreshRooms() {
        if (isRefreshing) return;
        int requestGeneration = ++loadGeneration;
        setRefreshing(true);
        CenterThreadPool.run(() -> {
            try {
                List<LiveRoom> list = LiveApi.getRecommend(1);
                if (list == null) throw new Exception("直播间列表获取失败");
                runOnUiThread(() -> {
                    if (!accept(requestGeneration)) return;
                    roomList.clear();
                    roomList.addAll(list);
                    adapter.notifyDataSetChanged();
                    page = 1;
                    setBottom(list.isEmpty());
                    setRefreshing(false);
                });
            } catch (Exception e) {
                runOnUiThread(() -> {
                    if (!accept(requestGeneration)) return;
                    // Keep the old results, but do not concatenate stale pagination after a failed reset.
                    setBottom(true);
                    setRefreshing(false);
                    report(e);
                });
            }
        });
    }

    private boolean accept(int requestGeneration) {
        return requestGeneration == loadGeneration && !isFinishing() && !isDestroyed();
    }

    private void continueLoading(int nextPage) {
        int requestGeneration = loadGeneration;
        CenterThreadPool.run(() -> {
            try {
                List<LiveRoom> list = LiveApi.getRecommend(nextPage);
                if (list == null) throw new Exception("下一页加载失败");
                runOnUiThread(() -> {
                    if (!accept(requestGeneration)) return;
                    int start = roomList.size();
                    roomList.addAll(list);
                    adapter.notifyItemRangeInserted(start, list.size());
                    setBottom(list.isEmpty());
                    setRefreshing(false);
                });
            } catch (Exception e) {
                runOnUiThread(() -> {
                    if (accept(requestGeneration)) loadFail(e);
                });
            }
        });
    }
}
