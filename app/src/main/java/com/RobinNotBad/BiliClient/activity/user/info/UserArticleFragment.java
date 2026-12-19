package com.RobinNotBad.BiliClient.activity.user.info;

import android.annotation.SuppressLint;
import android.os.Bundle;
import android.view.View;

import androidx.annotation.NonNull;

import com.RobinNotBad.BiliClient.activity.base.RefreshListFragment;
import com.RobinNotBad.BiliClient.adapter.article.ArticleCardAdapter;
import com.RobinNotBad.BiliClient.api.UserInfoApi;
import com.RobinNotBad.BiliClient.model.ArticleCard;
import com.RobinNotBad.BiliClient.util.CenterThreadPool;

import java.util.ArrayList;

//用户专栏
//2023-09-30
//2024-05-03

public class UserArticleFragment extends RefreshListFragment {

    private int generation;
    private long mid;
    private ArrayList<ArticleCard> articleList;
    private ArticleCardAdapter adapter;

    public UserArticleFragment() {
    }

    public static UserArticleFragment newInstance(long mid) {
        UserArticleFragment fragment = new UserArticleFragment();
        Bundle args = new Bundle();
        args.putLong("mid", mid);
        fragment.setArguments(args);
        return fragment;
    }

    @Override
    public void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        if (getArguments() != null) {
            mid = getArguments().getLong("mid");
        }
    }

    @Override
    public void onViewCreated(@NonNull View view, Bundle savedInstanceState) {
        super.onViewCreated(view, savedInstanceState);

        articleList = new ArrayList<>();
        adapter = new ArticleCardAdapter(requireContext(), articleList);
        setAdapter(adapter);
        setOnLoadMoreListener(this::loadPage);
        setOnRefreshListener(this::loadFirstPage);
        loadFirstPage();
    }

    private void loadFirstPage() {
        generation++;
        page = 1;
        setBottom(false);
        setRefreshing(true);
        loadPage(1);
    }

    @SuppressLint("NotifyDataSetChanged")
    private void loadPage(int requestedPage) {
        final int epoch = generation;
        CenterThreadPool.run(() -> {
            final ArrayList<ArticleCard> batch = new ArrayList<>();
            try {
                int result = UserInfoApi.getUserArticles(mid, requestedPage, batch);
                if (result < 0) throw new java.io.IOException("获取用户专栏失败");
                CenterThreadPool.runOnUiThread(() -> {
                    if (epoch != generation || !isAdded() || getView() == null) return;
                    int start = articleList.size();
                    if (requestedPage == 1) articleList.clear();
                    articleList.addAll(batch);
                    if (requestedPage == 1) adapter.notifyDataSetChanged();
                    else if (!batch.isEmpty()) adapter.notifyItemRangeInserted(start, batch.size());
                    setBottom(result == 1);
                    setRefreshing(false);
                    if (bottom && articleList.isEmpty()) showEmptyView("TA 还没有发布过专栏~");
                    else hideEmptyView();
                });
            } catch (Exception e) {
                CenterThreadPool.runOnUiThread(() -> {
                    if (epoch != generation || !isAdded() || getView() == null) return;
                    loadFail(e);
                    if (articleList.isEmpty()) showEmptyView("加载失败，请下拉重试");
                });
            }
        });
    }

    @Override
    public void onDestroyView() {
        generation++;
        super.onDestroyView();
    }
}
