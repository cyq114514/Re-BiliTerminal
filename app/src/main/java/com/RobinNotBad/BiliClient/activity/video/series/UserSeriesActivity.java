package com.RobinNotBad.BiliClient.activity.video.series;

import android.os.Bundle;

import com.RobinNotBad.BiliClient.activity.base.RefreshListActivity;
import com.RobinNotBad.BiliClient.adapter.video.SeriesCardAdapter;
import com.RobinNotBad.BiliClient.api.SeriesApi;
import com.RobinNotBad.BiliClient.model.Series;
import com.RobinNotBad.BiliClient.util.CenterThreadPool;

import java.util.ArrayList;

//用户的视频系列列表
//2024-06-13

//我宣布：
//在此之后：series统一叫系列，collection统一叫合集
//我看b站他们自己都没搞明白，全都叫合集，请允许我在此问候下他们的开发者……
//2024-10-20

public class UserSeriesActivity extends RefreshListActivity {

    private long mid;
    private ArrayList<Series> seriesList;
    private SeriesCardAdapter adapter;

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);

        setPageName("投稿的系列");

        seriesList = new ArrayList<>();
        adapter = new SeriesCardAdapter(this, seriesList);
        setAdapter(adapter);
        mid = getIntent().getLongExtra("mid", 0);
        setOnLoadMoreListener(this::loadPage);
        loadPage(1);
    }

    private void loadPage(int requestedPage) {
        CenterThreadPool.run(() -> {
            ArrayList<Series> fetched = new ArrayList<>();
            try {
                int result = SeriesApi.getUserSeries(mid, requestedPage, fetched);
                if (result < 0) throw new java.io.IOException("获取投稿系列失败");
                boolean atEnd = result == 1;
                runOnUiThread(() -> {
                    if (isFinishing() || isDestroyed()) return;
                    int start = seriesList.size();
                    seriesList.addAll(fetched);
                    if (!fetched.isEmpty()) adapter.notifyItemRangeInserted(start, fetched.size());
                    setBottom(atEnd);
                    setRefreshing(false);
                    if (atEnd && seriesList.isEmpty()) showEmptyView();
                    else hideEmptyView();
                });
            } catch (Exception e) {
                runOnUiThread(() -> {
                    if (!isFinishing() && !isDestroyed()) loadFail(e);
                });
            }
        });
    }
}
