package com.RobinNotBad.BiliClient.activity.video;

import android.os.Bundle;
import android.view.View;

import androidx.annotation.NonNull;
import androidx.recyclerview.widget.LinearLayoutManager;
import androidx.recyclerview.widget.RecyclerView;
import androidx.swiperefreshlayout.widget.SwipeRefreshLayout;

import com.RobinNotBad.BiliClient.R;
import com.RobinNotBad.BiliClient.activity.base.InstanceActivity;
import com.RobinNotBad.BiliClient.activity.base.RefreshMainActivity;
import com.RobinNotBad.BiliClient.adapter.TimelineAdapter;
import com.RobinNotBad.BiliClient.api.TimelineApi;
import com.RobinNotBad.BiliClient.model.Timeline;
import com.RobinNotBad.BiliClient.util.CenterThreadPool;
import com.RobinNotBad.BiliClient.util.MsgUtil;

import java.util.ArrayList;
import java.util.List;

public class TimelineActivity extends RefreshMainActivity {

    private List<Timeline.DayInfo> dayInfoList;
    private TimelineAdapter adapter;
    private String types = "1";

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        // 菜单跳转会关闭原页面。只有从子页进入才可直接 finish。
        if ("timeline".equals(getIntent().getStringExtra("from")) || isTaskRoot()) {
            setMenuClick();
        } else {
            setTopbarExit();
            android.widget.TextView title = findViewById(R.id.pageName);
            title.setCompoundDrawablesRelativeWithIntrinsicBounds(R.drawable.arrow_back, 0, 0, 0);
        }
        setPageName("时间线");

        dayInfoList = new ArrayList<>();

        setOnRefreshListener(() -> {
            dayInfoList.clear();
            loadTimeline();
        });

        loadTimeline();
    }

    private void loadTimeline() {
        swipeRefreshLayout.setRefreshing(true);
        CenterThreadPool.run(() -> {
            try {
                List<Timeline.DayInfo> result = TimelineApi.getTimeline(types, 7, 7);
                runOnUiThread(() -> {
                    dayInfoList.addAll(result);
                    if (adapter == null) {
                        adapter = new TimelineAdapter(this, dayInfoList);
                        recyclerView.setAdapter(adapter);
                    } else {
                        adapter.notifyDataSetChanged();
                    }
                    swipeRefreshLayout.setRefreshing(false);
                    if (dayInfoList.isEmpty()) {
                        recyclerView.setVisibility(View.GONE);
                    } else {
                        recyclerView.setVisibility(View.VISIBLE);
                    }
                });
            } catch (Exception e) {
                runOnUiThread(() -> {
                    swipeRefreshLayout.setRefreshing(false);
                    report(e);
                    MsgUtil.showMsgLong("加载失败");
                });
            }
        });
    }
}
