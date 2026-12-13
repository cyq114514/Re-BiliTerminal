package com.RobinNotBad.BiliClient.activity.dynamic;

import android.os.Bundle;

import com.RobinNotBad.BiliClient.activity.base.RefreshMainActivity;
import com.RobinNotBad.BiliClient.adapter.video.VideoCardAdapter;
import com.RobinNotBad.BiliClient.api.FollowVideoFeed;
import com.RobinNotBad.BiliClient.model.VideoCard;
import com.RobinNotBad.BiliClient.util.CenterThreadPool;
import com.RobinNotBad.BiliClient.util.MsgUtil;
import com.RobinNotBad.BiliClient.util.NetWorkUtil;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.Set;

public class FollowVideosActivity extends RefreshMainActivity {
    private static final int MAX_PAGES_PER_GESTURE = 3;
    private final ArrayList<VideoCard> cards = new ArrayList<>();
    private final Set<String> seen = new HashSet<>();
    private final Set<String> consumed = new HashSet<>();
    private VideoCardAdapter adapter;
    private String cursor;
    private boolean hasNext;
    private int requestId;
    private boolean loading;
    private boolean loadingRefresh;
    private long account;
    private long accountGeneration;

    @Override protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        setPageName("关注投稿");
        setMenuClick();
        account = NetWorkUtil.getLoginMid();
        accountGeneration = NetWorkUtil.getAccountGeneration();
        if (!requireAccount()) return;
        adapter = new VideoCardAdapter(this, cards);
        setAdapter(adapter);
        setOnRefreshListener(() -> load(true));
        setOnLoadMoreListener(ignored -> load(false));
        load(true);
    }

    @Override protected void onResume() {
        super.onResume();
        if (!isFinishing()) requireAccount();
    }

    private boolean requireAccount() {
        if (isFinishing() || isDestroyed()) return false;
        if (accountMatches()) return true;
        MsgUtil.showMsg("请登录后查看关注投稿");
        finish();
        return false;
    }

    private boolean accountMatches() {
        return account > 0 && accountGeneration == NetWorkUtil.getAccountGeneration()
                && account == NetWorkUtil.getLoginMid();
    }

    private void load(boolean refresh) {
        if (loading && (!refresh || loadingRefresh)) return;
        if (!requireAccount()) return;
        if (!refresh && !hasNext) {
            setRefreshing(false);
            return;
        }
        int request = ++requestId;
        loading = true;
        loadingRefresh = refresh;
        String start = refresh ? null : cursor;
        Set<String> knownIds = refresh ? new HashSet<>() : new HashSet<>(seen);
        Set<String> visited = refresh ? new HashSet<>() : new HashSet<>(consumed);
        setRefreshing(true);
        CenterThreadPool.run(() -> {
            String next = start;
            ArrayList<VideoCard> batch = new ArrayList<>();
            try {
                // A page can consist solely of forwarded or promoted items. Skip a few
                // such pages, never run an unbounded loop on an empty or cyclic feed.
                for (int i = 0; i < MAX_PAGES_PER_GESTURE && accountMatches(); i++) {
                    if (next != null) visited.add(next);
                    FollowVideoFeed.Page result = FollowVideoFeed.fetch(next);
                    for (VideoCard card : result.cards) if (knownIds.add(card.bvid)) batch.add(card);
                    next = visited.contains(result.next) ? null : result.next;
                    if (!batch.isEmpty() || next == null) break;
                }
                String following = next;
                runOnUiThread(() -> showResult(request, refresh, batch, following, visited));
            } catch (Exception ignored) {
                runOnUiThread(() -> showError(request));
            }
        });
    }

    private void showResult(int request, boolean refresh, ArrayList<VideoCard> batch,
                            String following, Set<String> visited) {
        if (request != requestId || !requireAccount()) return;
        loading = false;
        if (refresh) {
            cards.clear();
            seen.clear();
            consumed.clear();
        }
        consumed.addAll(visited);
        int oldCount = cards.size();
        cards.addAll(batch);
        for (VideoCard card : batch) seen.add(card.bvid);
        cursor = following;
        hasNext = cursor != null;
        setBottom(!hasNext);
        setRefreshing(false);
        if (refresh) adapter.notifyDataSetChanged();
        else if (!batch.isEmpty()) adapter.notifyItemRangeInserted(oldCount, batch.size());
        if (cards.isEmpty()) {
            showEmptyView(hasNext ? "暂无投稿 · 点此继续查找" : "暂无关注投稿 · 点此刷新");
            emptyView.setOnClickListener(v -> load(!hasNext));
        } else {
            hideEmptyView();
        }
    }

    private void showError(int request) {
        if (request != requestId || !requireAccount()) return;
        loading = false;
        setRefreshing(false);
        if (cards.isEmpty()) {
            showEmptyView("关注投稿加载失败 · 点此重试");
            emptyView.setOnClickListener(v -> load(!hasNext));
        } else {
            MsgUtil.showMsg("关注投稿加载失败，请重试");
        }
    }
}
