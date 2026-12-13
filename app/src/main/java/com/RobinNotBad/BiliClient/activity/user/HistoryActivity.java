package com.RobinNotBad.BiliClient.activity.user;

import android.app.Dialog;
import android.os.Bundle;
import android.text.InputType;
import android.view.View;
import android.view.WindowManager;
import android.view.inputmethod.EditorInfo;
import android.widget.EditText;
import android.widget.TextView;

import com.RobinNotBad.BiliClient.R;

import com.RobinNotBad.BiliClient.activity.base.RefreshListActivity;
import com.RobinNotBad.BiliClient.adapter.video.VideoCardAdapter;
import com.RobinNotBad.BiliClient.api.HistoryApi;
import com.RobinNotBad.BiliClient.model.ApiResult;
import com.RobinNotBad.BiliClient.model.VideoCard;
import com.RobinNotBad.BiliClient.util.AdaptiveDialog;
import com.RobinNotBad.BiliClient.util.CenterThreadPool;
import com.RobinNotBad.BiliClient.util.MsgUtil;

import java.util.ArrayList;

//历史记录
//2023-08-18
//2024-04-30

public class HistoryActivity extends RefreshListActivity {

    private static final String STATE_QUERY = "history_search_query";
    private final HistoryPageState pages = new HistoryPageState();
    private final ArrayList<VideoCard> videoList = new ArrayList<>();
    private final ArrayList<VideoCard> loadedHistory = new ArrayList<>();
    private VideoCardAdapter videoCardAdapter;
    private String query = "";
    private TextView searchAction, moreAction;
    private boolean hasLoadedPage;
    private boolean loading;

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        setPageName("历史记录");
        recyclerView.setHasFixedSize(true);
        if (savedInstanceState != null) query = savedInstanceState.getString(STATE_QUERY, "");
        findViewById(R.id.filterBar).setVisibility(View.VISIBLE);
        searchAction = findViewById(R.id.filterAll);
        searchAction.setOnClickListener(view -> showSearch());
        moreAction = findViewById(R.id.filterUnfinished);
        moreAction.setText(R.string.history_search_more);
        moreAction.setOnClickListener(view -> requestPage(false));
        updateSearchActions();
        setOnRefreshListener(() -> requestPage(true));
        requestPage(true);
    }

    @Override
    protected void onSaveInstanceState(Bundle outState) {
        outState.putString(STATE_QUERY, query);
        super.onSaveInstanceState(outState);
    }

    private void showSearch() {
        EditText input = new EditText(this);
        input.setSingleLine(true);
        input.setInputType(InputType.TYPE_CLASS_TEXT);
        input.setImeOptions(EditorInfo.IME_ACTION_SEARCH | EditorInfo.IME_FLAG_NO_EXTRACT_UI);
        input.setHint(R.string.history_search_hint);
        input.setText(query);
        input.setSelection(input.length());
        AdaptiveDialog.Builder builder = new AdaptiveDialog.Builder(this)
                .setTitle(getString(R.string.history_search_scope, loadedHistory.size()))
                .setView(input)
                .setPositiveButton(R.string.history_search_action,
                        (d, w) -> applyQuery(input.getText().toString().trim()))
                .setNegativeButton(android.R.string.cancel, null);
        if (!query.isEmpty()) {
            builder.setNeutralButton(R.string.history_search_clear, (d, w) -> applyQuery(""));
        }
        Dialog dialog = builder.create();
        input.setOnEditorActionListener((view, action, event) -> {
            if (action != EditorInfo.IME_ACTION_SEARCH) return false;
            applyQuery(input.getText().toString().trim());
            dialog.dismiss();
            return true;
        });
        input.requestFocus();
        if (dialog.getWindow() != null) {
            dialog.getWindow().setSoftInputMode(WindowManager.LayoutParams.SOFT_INPUT_ADJUST_RESIZE
                    | WindowManager.LayoutParams.SOFT_INPUT_STATE_ALWAYS_VISIBLE);
        }
        dialog.show();
    }

    private void applyQuery(String value) {
        if (!hasLoadedPage || query.equals(value)) return;
        query = value;
        videoList.clear();
        HistorySearch.appendMatches(videoList, loadedHistory, query);
        videoCardAdapter.notifyDataSetChanged();
        recyclerView.scrollToPosition(0);
        updateSearchActions();
        updateEmptyState();
    }

    private void updateSearchActions() {
        searchAction.setText(query.isEmpty() ? getString(R.string.history_search_entry)
                : getString(R.string.history_search_active, query));
        searchAction.setEnabled(hasLoadedPage);
        // A search can hide every item and prevent the list's scroll-to-load trigger.
        moreAction.setVisibility(!query.isEmpty() && hasLoadedPage && !bottom ? View.VISIBLE : View.GONE);
        moreAction.setEnabled(!loading);
    }

    private void updateEmptyState() {
        if (videoList.isEmpty()) {
            showEmptyView(query.isEmpty() ? "这里还什么都没有~"
                    : getString(R.string.history_search_no_results, loadedHistory.size()));
        } else {
            hideEmptyView();
        }
    }

    // 入口（下拉刷新、滚到底、网络恢复）均由列表主线程分发。
    private void requestPage(boolean refresh) {
        if (isDestroyed() || isFinishing() || (!refresh && bottom)) return;
        HistoryPageState.Request request = pages.begin(refresh);
        if (request == null) return;
        loading = true;
        updateSearchActions();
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
        loading = false;
        setRefreshing(false);
        if (failure != null || result == null || result.code != 0) {
            if (!request.refresh) page = Math.max(1, page - 1);
            if (!hasLoadedPage) {
                String reason = result == null || result.message == null || result.message.isEmpty()
                        ? "请检查网络后下拉重试" : result.message + "\n下拉可重试";
                showEmptyView("加载失败：" + reason);
            }
            updateSearchActions();
            if (failure != null) report(failure);
            else if (result != null && result.message != null && !result.message.isEmpty())
                MsgUtil.showMsg(result.message);
            return;
        }

        hasLoadedPage = true;
        if (request.refresh) {
            page = 1;
            videoList.clear();
            loadedHistory.clear();
        }
        int start = videoList.size();
        loadedHistory.addAll(rows);
        HistorySearch.appendMatches(videoList, rows, query);
        setBottom(result.isBottom);
        if (videoCardAdapter == null) {
            videoCardAdapter = new VideoCardAdapter(this, videoList);
            setOnLoadMoreListener(ignored -> requestPage(false));
            setAdapter(videoCardAdapter);
        } else if (request.refresh) {
            videoCardAdapter.notifyDataSetChanged();
        } else if (videoList.size() > start) {
            videoCardAdapter.notifyItemRangeInserted(start, videoList.size() - start);
        }
        updateSearchActions();
        updateEmptyState();
    }
}
