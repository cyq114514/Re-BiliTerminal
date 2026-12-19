package com.RobinNotBad.BiliClient.activity.user.favorite;

import android.os.Bundle;

import com.RobinNotBad.BiliClient.activity.base.RefreshListActivity;
import com.RobinNotBad.BiliClient.adapter.article.OpusAdapter;
import com.RobinNotBad.BiliClient.api.FavoriteApi;
import com.RobinNotBad.BiliClient.model.Opus;
import com.RobinNotBad.BiliClient.util.CenterThreadPool;

import java.util.ArrayList;

public class FavouriteOpusListActivity extends RefreshListActivity {
    ArrayList<Opus> list;
    OpusAdapter adapter;

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        setPageName("图文收藏夹");

        list = new ArrayList<>();
        adapter = new OpusAdapter(this, list);
        setAdapter(adapter);
        setOnLoadMoreListener(this::loadPage);
        loadPage(1);
    }

    private void loadPage(int requestedPage) {
        CenterThreadPool.run(() -> {
            ArrayList<Opus> fetched = new ArrayList<>();
            try {
                boolean atEnd = !FavoriteApi.getFavouriteOpus(fetched, requestedPage);
                runOnUiThread(() -> {
                    if (isFinishing() || isDestroyed()) return;
                    int start = list.size();
                    list.addAll(fetched);
                    if (!fetched.isEmpty()) adapter.notifyItemRangeInserted(start, fetched.size());
                    setBottom(atEnd);
                    setRefreshing(false);
                    if (atEnd && list.isEmpty()) showEmptyView();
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
