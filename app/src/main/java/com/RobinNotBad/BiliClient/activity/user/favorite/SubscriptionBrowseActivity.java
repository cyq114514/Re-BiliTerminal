package com.RobinNotBad.BiliClient.activity.user.favorite;

import android.annotation.SuppressLint;
import android.content.Intent;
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
import com.RobinNotBad.BiliClient.api.SubscriptionBrowseApi;
import com.RobinNotBad.BiliClient.api.SubscriptionBrowseData;
import com.RobinNotBad.BiliClient.util.CenterThreadPool;
import com.RobinNotBad.BiliClient.util.GlideUtil;
import com.RobinNotBad.BiliClient.util.MsgUtil;
import com.RobinNotBad.BiliClient.util.NetWorkUtil;
import com.RobinNotBad.BiliClient.util.PressFeedback;
import com.RobinNotBad.BiliClient.util.TerminalContext;
import com.bumptech.glide.Glide;
import com.bumptech.glide.load.engine.DiskCacheStrategy;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.Set;

/** Separate unsaved, read-only subscription browser with a screen scoped to one login. */
public final class SubscriptionBrowseActivity extends RefreshListActivity {
    private static final String EXTRA_MID = "subscription_account";
    private static final String EXTRA_GENERATION = "subscription_account_generation";
    private static final String EXTRA_TYPE = "subscription_type";
    private static final String EXTRA_ID = "subscription_id";
    private static final String EXTRA_TITLE = "subscription_title";

    private final ArrayList<SubscriptionBrowseData.Item> items = new ArrayList<>();
    private final Set<String> keys = new HashSet<>();
    private RecyclerView.Adapter<Row> adapter;
    private TextView nextPage;
    private long account, accountGeneration, contentId;
    private int contentType;
    private int next = 1, requestGeneration;
    private boolean loading, failed, retryRefresh;

    @SuppressLint("NotifyDataSetChanged")
    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        account = getIntent().getLongExtra(EXTRA_MID, NetWorkUtil.getLoginMid());
        accountGeneration = getIntent().getLongExtra(EXTRA_GENERATION, NetWorkUtil.getAccountGeneration());
        contentType = getIntent().getIntExtra(EXTRA_TYPE, 0);
        contentId = getIntent().getLongExtra(EXTRA_ID, 0);
        String title = getIntent().getStringExtra(EXTRA_TITLE);
        setPageName(title == null || title.isEmpty() ? getString(R.string.subscription_title) : title);
        fitRoundEmptyTip();
        adapter = new RecyclerView.Adapter<Row>() {
            @NonNull
            @Override
            public Row onCreateViewHolder(@NonNull ViewGroup parent, int viewType) {
                return new Row(LayoutInflater.from(SubscriptionBrowseActivity.this)
                        .inflate(R.layout.cell_favorite_folder_list, parent, false));
            }

            @Override
            public void onBindViewHolder(@NonNull Row row, int position) {
                SubscriptionBrowseData.Item item = items.get(position);
                row.title.setText(item.title.isEmpty() ? getString(R.string.subscription_untitled) : item.title);
                row.icon.setVisibility(View.INVISIBLE);
                row.subtitle.setText(item.unavailable ? getString(R.string.subscription_unavailable)
                        : item.type == SubscriptionBrowseData.VIDEO ? getString(R.string.subscription_video)
                        : getString(item.type == SubscriptionBrowseData.FOLDER
                                ? R.string.subscription_folder_count : R.string.subscription_season_count, item.count));
                row.itemView.setAlpha(item.unavailable ? 0.55f : 1f);
                // Signed-in lists must not persist account-related cover entries in a shared disk cache.
                String cover = item.cover.startsWith("//") ? "https:" + item.cover : item.cover;
                if (!cover.startsWith("https://") && !cover.startsWith("http://")) cover = "";
                Glide.with(row.cover).load(GlideUtil.url(cover)).placeholder(R.mipmap.placeholder)
                        .diskCacheStrategy(DiskCacheStrategy.NONE).skipMemoryCache(true).into(row.cover);
                row.itemView.setOnClickListener(view -> open(item));
            }

            @Override
            public void onViewRecycled(@NonNull Row row) {
                Glide.with(row.cover).clear(row.cover);
                super.onViewRecycled(row);
            }

            @Override
            public int getItemCount() {
                return items.size();
            }
        };
        setAdapter(adapter);
        nextPage = findViewById(R.id.filterAll);
        nextPage.setOnClickListener(view -> requestPage(failed && retryRefresh));
        findViewById(R.id.filterUnfinished).setVisibility(View.GONE);
        setOnRefreshListener(() -> requestPage(true));
        setOnLoadMoreListener(ignored -> requestPage(false));
        requestPage(true);
    }

    @Override
    protected void onResume() {
        super.onResume();
        if (adapter != null && !sameAccount()) invalidateAccount();
    }

    private boolean sameAccount() {
        return account > 0 && account == NetWorkUtil.getLoginMid()
                && accountGeneration == NetWorkUtil.getAccountGeneration();
    }

    @SuppressLint("NotifyDataSetChanged")
    private void invalidateAccount() {
        requestGeneration++;
        loading = false;
        // Detach private rows immediately, rather than waiting for the next RecyclerView layout.
        recyclerView.setAdapter(null);
        items.clear();
        keys.clear();
        setRefreshing(false);
        setBottom(true);
        findViewById(R.id.filterBar).setVisibility(View.GONE);
        showEmptyView(getString(R.string.subscription_account_changed));
    }

    private void open(SubscriptionBrowseData.Item item) {
        if (!sameAccount()) {
            invalidateAccount();
            return;
        }
        if (item.unavailable) {
            MsgUtil.showMsg(getString(R.string.subscription_unavailable));
            return;
        }
        if (item.type == SubscriptionBrowseData.VIDEO) {
            TerminalContext.getInstance().enterVideoDetailPage(this, item.id, item.bvid, "video");
            return;
        }
        startActivity(new Intent(this, SubscriptionBrowseActivity.class)
                .putExtra(EXTRA_MID, account).putExtra(EXTRA_GENERATION, accountGeneration)
                .putExtra(EXTRA_TYPE, item.type).putExtra(EXTRA_ID, item.id)
                .putExtra(EXTRA_TITLE, item.title));
    }

    private void requestPage(boolean refresh) {
        if (isDestroyed() || isFinishing()) return;
        if (!sameAccount()) {
            invalidateAccount();
            return;
        }
        if (!refresh && (loading || bottom || !SubscriptionBrowseData.canRequest(next))) return;
        if (refresh && loading && next == 1) return;

        final int pageNumber = refresh ? 1 : next;
        final int generation = ++requestGeneration;
        loading = true;
        failed = false;
        setRefreshing(true);
        nextPage.setEnabled(false);
        CenterThreadPool.run(() -> {
            SubscriptionBrowseData.Page result = null;
            try {
                if (sameAccount()) result = SubscriptionBrowseApi.readPage(account, contentType, contentId, pageNumber);
            } catch (Exception ignored) {
                // Fail closed, with a retry prompt, rather than returning a different account's data.
            }
            final SubscriptionBrowseData.Page received = result;
            runOnUiThread(() -> deliver(generation, pageNumber, refresh, received));
        });
    }

    @SuppressLint("NotifyDataSetChanged")
    private void deliver(int generation, int pageNumber, boolean refresh, SubscriptionBrowseData.Page result) {
        if (isDestroyed() || isFinishing() || generation != requestGeneration) return;
        if (!sameAccount()) {
            invalidateAccount();
            return;
        }
        loading = false;
        setRefreshing(false);
        nextPage.setEnabled(true);
        if (result == null) {
            failed = true;
            retryRefresh = refresh;
            if (items.isEmpty()) showEmptyView(getString(R.string.subscription_failed));
            else MsgUtil.showMsg(getString(R.string.subscription_failed));
            updateMoreAction();
            return;
        }

        if (refresh) {
            page = 1;
            items.clear();
            keys.clear();
        }
        int first = items.size();
        for (SubscriptionBrowseData.Item item : result.items) {
            if (keys.add(item.key())) items.add(item);
        }
        if (refresh) adapter.notifyDataSetChanged();
        else if (items.size() > first) adapter.notifyItemRangeInserted(first, items.size() - first);

        next = pageNumber + 1;
        boolean capped = result.hasMore && !SubscriptionBrowseData.canRequest(next);
        setBottom(!result.hasMore || capped);
        if (items.isEmpty()) {
            showEmptyView(getString(bottom ? R.string.subscription_empty : R.string.subscription_empty_page));
        } else {
            hideEmptyView();
        }
        if (capped) MsgUtil.showMsg(getString(R.string.subscription_limit));
        updateMoreAction();
    }

    private void updateMoreAction() {
        boolean show = failed || (!bottom && items.isEmpty());
        findViewById(R.id.filterBar).setVisibility(show ? View.VISIBLE : View.GONE);
        nextPage.setText(failed ? R.string.subscription_retry : R.string.subscription_more);
    }

    private static final class Row extends RecyclerView.ViewHolder {
        final TextView title, subtitle;
        final ImageView cover, icon;

        Row(@NonNull View view) {
            super(view);
            title = view.findViewById(R.id.text_title);
            subtitle = view.findViewById(R.id.text_itemcount);
            cover = view.findViewById(R.id.img_cover);
            icon = view.findViewById(R.id.icon_count);
            PressFeedback.install(view);
        }
    }
}
