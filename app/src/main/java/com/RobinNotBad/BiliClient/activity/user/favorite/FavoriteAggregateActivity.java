package com.RobinNotBad.BiliClient.activity.user.favorite;

import android.annotation.SuppressLint;
import android.os.Bundle;
import android.view.LayoutInflater;
import android.view.View;
import android.view.ViewGroup;
import android.widget.ImageView;
import android.widget.TextView;

import androidx.annotation.NonNull;
import androidx.recyclerview.widget.RecyclerView;

import com.RobinNotBad.BiliClient.R;
import com.RobinNotBad.BiliClient.activity.base.RefreshListActivity;
import com.RobinNotBad.BiliClient.api.FavoriteAggregateApi;
import com.RobinNotBad.BiliClient.api.FavoriteAggregateData;
import com.RobinNotBad.BiliClient.util.AdaptiveDialog;
import com.RobinNotBad.BiliClient.util.CenterThreadPool;
import com.RobinNotBad.BiliClient.util.GlideUtil;
import com.RobinNotBad.BiliClient.util.MsgUtil;
import com.RobinNotBad.BiliClient.util.NetWorkUtil;
import com.RobinNotBad.BiliClient.util.PressFeedback;
import com.RobinNotBad.BiliClient.util.SharedPreferencesUtil;
import com.RobinNotBad.BiliClient.util.TerminalContext;
import com.bumptech.glide.Glide;
import com.bumptech.glide.load.engine.DiskCacheStrategy;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.Map;

/** On-demand read-only snapshot of a bounded number of the current account's favorite folders. */
public final class FavoriteAggregateActivity extends RefreshListActivity {
    private final Map<Long, FavoriteAggregateData.Item> collected = new LinkedHashMap<>();
    private final Map<Long, Integer> nextPages = new LinkedHashMap<>();
    private final ArrayList<FavoriteAggregateData.Item> visible = new ArrayList<>();
    private long owner, accountGeneration;
    private volatile int generation;
    private boolean loading, catalogLoaded, scopeLimited;
    private int folders, failed;
    private RecyclerView.Adapter<Row> adapter;
    private TextView summary, more;

    @Override
    protected void onCreate(Bundle state) {
        super.onCreate(state);
        owner = currentOwner();
        accountGeneration = NetWorkUtil.getAccountGeneration();
        setPageName(getString(R.string.favorite_aggregate_title));
        fitRoundEmptyTip();
        findViewById(R.id.filterBar).setVisibility(View.VISIBLE);
        summary = findViewById(R.id.filterAll);
        summary.setOnClickListener(view -> showScope());
        more = findViewById(R.id.filterUnfinished);
        more.setOnClickListener(view -> load(!catalogLoaded));
        adapter = new RecyclerView.Adapter<Row>() {
            @NonNull
            @Override
            public Row onCreateViewHolder(@NonNull ViewGroup parent, int viewType) {
                return new Row(LayoutInflater.from(FavoriteAggregateActivity.this)
                        .inflate(R.layout.cell_favorite_folder_list, parent, false));
            }

            @Override
            public void onBindViewHolder(@NonNull Row row, int position) {
                FavoriteAggregateData.Item item = visible.get(position);
                row.title.setText(item.title.isEmpty() ? getString(R.string.favorite_aggregate_untitled) : item.title);
                row.subtitle.setText(item.unavailable ? getString(R.string.favorite_aggregate_unavailable) : item.author);
                row.itemView.setAlpha(item.unavailable ? 0.55f : 1f);
                String cover = item.cover.startsWith("//") ? "https:" + item.cover : item.cover;
                if (!cover.startsWith("http://") && !cover.startsWith("https://")) cover = "";
                Glide.with(row.cover).load(GlideUtil.url(cover)).placeholder(R.mipmap.placeholder)
                        .skipMemoryCache(true).diskCacheStrategy(DiskCacheStrategy.NONE).into(row.cover);
                row.itemView.setOnClickListener(view -> open(item));
            }

            @Override
            public void onViewRecycled(@NonNull Row row) {
                Glide.with(row.cover).clear(row.cover);
                super.onViewRecycled(row);
            }

            @Override
            public int getItemCount() {
                return visible.size();
            }
        };
        setAdapter(adapter);
        setOnRefreshListener(() -> load(true));
        load(true);
    }

    @Override
    protected void onResume() {
        super.onResume();
        if (!isCurrentAccount()) invalidate();
    }

    @Override
    protected void onDestroy() {
        generation++;
        super.onDestroy();
    }

    private static long currentOwner() {
        // Do not trust cached UID alone: the service can expose private folders to otherwise anonymous calls.
        String cookie = SharedPreferencesUtil.getString(SharedPreferencesUtil.cookies, "");
        if (NetWorkUtil.getInfoFromCookie("SESSDATA", cookie).isEmpty()) return 0;
        try {
            return Long.parseLong(NetWorkUtil.getInfoFromCookie("DedeUserID", cookie));
        } catch (NumberFormatException ignored) {
            return 0;
        }
    }

    private boolean isCurrentAccount() {
        return owner > 0 && owner == currentOwner() && accountGeneration == NetWorkUtil.getAccountGeneration();
    }

    private void invalidate() {
        generation++;
        recyclerView.setAdapter(null);
        collected.clear();
        nextPages.clear();
        visible.clear();
        setRefreshing(false);
        findViewById(R.id.filterBar).setVisibility(View.GONE);
        showEmptyView(getString(R.string.favorite_aggregate_require_account));
    }

    private void open(FavoriteAggregateData.Item item) {
        if (!isCurrentAccount()) {
            invalidate();
        } else if (item.unavailable) {
            MsgUtil.showMsg(getString(R.string.favorite_aggregate_unavailable));
        } else {
            TerminalContext.getInstance().enterVideoDetailPage(this, item.aid, item.bvid, "video");
        }
    }

    private void showScope() {
        String status = getString(R.string.favorite_aggregate_status, visible.size(), folders, failed);
        new AdaptiveDialog.Builder(this)
                .setTitle(R.string.favorite_aggregate_scope)
                .setMessage(status + "\n\n" + getString(R.string.favorite_aggregate_bounds,
                        FavoriteAggregateData.FOLDER_CAP, FavoriteAggregateData.PAGES_PER_FOLDER,
                        FavoriteAggregateData.VISIBLE_CAP))
                .setPositiveButton(android.R.string.ok, null)
                .show();
    }

    private void load(boolean refresh) {
        if (isDestroyed() || isFinishing()) return;
        if (!isCurrentAccount()) {
            invalidate();
            return;
        }
        if (loading || (!refresh && nextPages.isEmpty())) return;
        final int token = ++generation;
        final Map<Long, Integer> cursors = new LinkedHashMap<>(nextPages);
        loading = true;
        setRefreshing(true);
        updateControls();
        CenterThreadPool.run(() -> {
            FavoriteAggregateData.Catalog catalog = null;
            if (refresh) {
                try {
                    if (!isCurrentAccount() || token != generation) {
                        runOnUiThread(() -> catalogFailed(token));
                        return;
                    }
                    catalog = FavoriteAggregateApi.listOwnFolders(owner);
                    cursors.clear();
                    for (Long folder : catalog.ids) cursors.put(folder, 1);
                } catch (Exception ignored) {
                    runOnUiThread(() -> catalogFailed(token));
                    return;
                }
            }
            final Map<Long, FavoriteAggregateData.Page> results = new LinkedHashMap<>();
            for (Map.Entry<Long, Integer> cursor : cursors.entrySet()) {
                if (!isCurrentAccount() || token != generation) {
                    runOnUiThread(() -> catalogFailed(token));
                    return;
                }
                try {
                    results.put(cursor.getKey(), FavoriteAggregateApi.listVideos(cursor.getKey(), cursor.getValue()));
                } catch (Exception ignored) {
                    // Separately report incomplete folders; retry the same page on a later tap.
                }
            }
            final FavoriteAggregateData.Catalog received = catalog;
            runOnUiThread(() -> deliver(token, received, cursors, results));
        });
    }

    private void catalogFailed(int token) {
        if (isFinishing() || isDestroyed() || token != generation) return;
        if (!isCurrentAccount()) {
            invalidate();
            return;
        }
        loading = false;
        setRefreshing(false);
        if (visible.isEmpty()) showEmptyView(getString(R.string.favorite_aggregate_failed));
        else MsgUtil.showMsg(getString(R.string.favorite_aggregate_failed));
        updateControls();
    }

    @SuppressLint("NotifyDataSetChanged")
    private void deliver(int token, FavoriteAggregateData.Catalog catalog, Map<Long, Integer> cursors,
                         Map<Long, FavoriteAggregateData.Page> results) {
        if (isFinishing() || isDestroyed() || token != generation) return;
        if (!isCurrentAccount()) {
            invalidate();
            return;
        }

        loading = false;
        setRefreshing(false);
        if (catalog != null) {
            catalogLoaded = true;
            collected.clear();
            nextPages.clear();
            folders = catalog.ids.size();
            scopeLimited = catalog.limited;
        }
        failed = cursors.size() - results.size();
        for (Map.Entry<Long, Integer> cursor : cursors.entrySet()) {
            long folder = cursor.getKey();
            FavoriteAggregateData.Page result = results.get(folder);
            if (result == null) {
                nextPages.put(folder, cursor.getValue());
                continue;
            }
            FavoriteAggregateData.merge(collected, result);
            int next = FavoriteAggregateData.nextPage(cursor.getValue(), result.more);
            if (next > 0) nextPages.put(folder, next);
            else {
                nextPages.remove(folder);
                if (result.more) scopeLimited = true;
            }
        }

        visible.clear();
        visible.addAll(FavoriteAggregateData.visible(collected));
        adapter.notifyDataSetChanged();
        if (visible.isEmpty()) showEmptyView(getString(failed > 0 ? R.string.favorite_aggregate_failed
                : R.string.favorite_aggregate_empty));
        else hideEmptyView();
        updateControls();
    }

    private void updateControls() {
        summary.setText(scopeLimited || collected.size() > FavoriteAggregateData.VISIBLE_CAP
                ? R.string.favorite_aggregate_partial : R.string.favorite_aggregate_scope);
        boolean canContinue = !catalogLoaded || !nextPages.isEmpty();
        more.setVisibility(canContinue ? View.VISIBLE : View.GONE);
        more.setText(loading ? R.string.favorite_aggregate_loading
                : !catalogLoaded || failed > 0 ? R.string.favorite_aggregate_retry
                : R.string.favorite_aggregate_more);
        more.setEnabled(!loading);
    }

    private static final class Row extends RecyclerView.ViewHolder {
        final TextView title, subtitle;
        final ImageView cover;
        Row(@NonNull View view) {
            super(view);
            title = view.findViewById(R.id.text_title);
            subtitle = view.findViewById(R.id.text_itemcount);
            cover = view.findViewById(R.id.img_cover);
            view.findViewById(R.id.icon_count).setVisibility(View.INVISIBLE);
            PressFeedback.install(view);
        }
    }
}
