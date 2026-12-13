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
import java.util.HashMap;
import java.util.Map;
import java.util.Objects;
import java.util.TimeZone;

//历史记录
//2023-08-18
//2024-04-30

public class HistoryActivity extends RefreshListActivity {

    private static final String STATE_QUERY = "history_search_query";
    private static final String STATE_YEAR = "history_filter_year";
    private static final int MAX_AUTO_YEAR_PAGES = 4;
    private final HistoryPageState pages = new HistoryPageState();
    private final ArrayList<VideoCard> videoList = new ArrayList<>();
    private final ArrayList<VideoCard> loadedHistory = new ArrayList<>();
    private VideoCardAdapter videoCardAdapter;
    private String query = "";
    private TextView searchAction, yearAction, moreAction;
    private final Map<VideoCard, Integer> historyYears = new HashMap<>();
    private int selectedYear;
    private int autoYearPages;
    private boolean hasLoadedPage;
    private boolean loading;

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        setPageName("历史记录");
        recyclerView.setHasFixedSize(true);
        if (savedInstanceState != null) {
            query = savedInstanceState.getString(STATE_QUERY, "");
            selectedYear = savedInstanceState.getInt(STATE_YEAR);
        }
        findViewById(R.id.filterBar).setVisibility(View.VISIBLE);
        searchAction = findViewById(R.id.filterAll);
        searchAction.setOnClickListener(view -> showSearch());
        yearAction = findViewById(R.id.filterUnfinished);
        yearAction.setOnClickListener(view -> showYearPicker());
        yearAction.setOnLongClickListener(view -> {
            applyYear(0);
            return true;
        });
        moreAction = findViewById(R.id.clearWatched);
        moreAction.setText(R.string.history_year_more);
        moreAction.setOnClickListener(view -> requestPage(false));
        updateSearchActions();
        setOnRefreshListener(() -> requestPage(true));
        requestPage(true);
    }

    @Override
    protected void onSaveInstanceState(Bundle outState) {
        outState.putString(STATE_QUERY, query);
        outState.putInt(STATE_YEAR, selectedYear);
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
        rebuildFilteredRows();
    }

    private void showYearPicker() {
        ArrayList<Integer> years = HistoryYearFilter.availableYears(historyYears.values());
        // A persisted selection still needs a clear/checked option before older pages reload.
        if (selectedYear > 0 && !years.contains(selectedYear)) {
            years.add(selectedYear);
            java.util.Collections.sort(years, java.util.Collections.reverseOrder());
        }
        years.add(0, 0);
        String[] labels = new String[years.size()];
        for (int i = 0; i < years.size(); i++) {
            labels[i] = years.get(i) == 0 ? getString(R.string.history_year_all)
                    : getString(R.string.history_year_selected, years.get(i));
        }
        new AdaptiveDialog.Builder(this)
                .setTitle(R.string.history_year_picker)
                .setSingleChoiceItems(labels, years.indexOf(selectedYear), (dialog, which) -> {
                    applyYear(years.get(which));
                    dialog.dismiss();
                })
                .setNegativeButton(android.R.string.cancel, null)
                .show();
    }

    private void applyYear(int value) {
        if (!hasLoadedPage || selectedYear == value) return;
        selectedYear = value;
        autoYearPages = selectedYear > 0 ? MAX_AUTO_YEAR_PAGES : 0;
        rebuildFilteredRows();
        maybeLoadMoreForYear();
    }

    private void rebuildFilteredRows() {
        videoList.clear();
        HistorySearch.appendMatches(videoList, loadedHistory, query, historyYears, selectedYear);
        videoCardAdapter.notifyDataSetChanged();
        recyclerView.scrollToPosition(0);
        updateSearchActions();
        updateEmptyState();
    }

    private void updateSearchActions() {
        searchAction.setText(query.isEmpty() ? getString(R.string.history_search_entry)
                : getString(R.string.history_search_active, query));
        searchAction.setEnabled(hasLoadedPage);
        yearAction.setText(selectedYear == 0 ? getString(R.string.history_year_entry)
                : getString(R.string.history_year_selected, selectedYear));
        yearAction.setEnabled(hasLoadedPage);
        // A filter can hide every item, and an empty first page can still have more results.
        boolean more = hasLoadedPage && !bottom
                && (!query.isEmpty() || selectedYear > 0 || videoList.isEmpty());
        moreAction.setVisibility(more ? View.VISIBLE : View.GONE);
        moreAction.setEnabled(!loading);
    }

    private void updateEmptyState() {
        if (videoList.isEmpty()) {
            if (selectedYear != 0) {
                showEmptyView(getString(R.string.history_year_empty, selectedYear));
            } else {
                showEmptyView(query.isEmpty() && !bottom ? getString(R.string.history_year_more_hint)
                        : query.isEmpty() ? "这里还什么都没有~"
                        : getString(R.string.history_search_no_results, loadedHistory.size()));
            }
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
            Map<VideoCard, Long> watchedAt = new HashMap<>();
            try {
                ApiResult result = HistoryApi.getHistory(request.cursor, rows, watchedAt);
                Map<VideoCard, Integer> years = HistoryYearFilter.resolveYears(watchedAt, TimeZone.getDefault());
                runOnUiThread(() -> deliver(request, result, rows, years, null));
            } catch (Exception e) {
                runOnUiThread(() -> deliver(request, null, rows, null, e));
            }
        });
    }

    private void deliver(HistoryPageState.Request request, ApiResult result,
                         ArrayList<VideoCard> rows, Map<VideoCard, Integer> years, Exception failure) {
        if (isDestroyed() || isFinishing() || !pages.finish(request, result)) return;
        loading = false;
        setRefreshing(false);
        if (failure != null || result == null || result.code != 0) {
            autoYearPages = 0;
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
            historyYears.clear();
            if (selectedYear > 0) autoYearPages = MAX_AUTO_YEAR_PAGES;
        }
        int start = videoList.size();
        // A stagnant cursor cannot yield an older year; do not request it again automatically.
        boolean staleCursor = !request.refresh && request.cursor.timestamp == result.timestamp
                && request.cursor.offset == result.offset
                && Objects.equals(request.cursor.business, result.business);
        if (!staleCursor) {
            loadedHistory.addAll(rows);
            historyYears.putAll(years);
            HistorySearch.appendMatches(videoList, rows, query, historyYears, selectedYear);
        }
        setBottom(result.isBottom || staleCursor);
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
        maybeLoadMoreForYear();
    }

    private void maybeLoadMoreForYear() {
        if (loading || bottom || selectedYear <= 0 || autoYearPages <= 0) return;
        // Earlier years are reachable with the normal cursor; cap auto-fill to avoid surprise traffic.
        long cursorTime = pages.currentTimestamp();
        if (HistoryYearFilter.isBeforeYear(cursorTime, selectedYear, TimeZone.getDefault())) {
            autoYearPages = 0;
            return;
        }
        autoYearPages--;
        requestPage(false);
    }
}
