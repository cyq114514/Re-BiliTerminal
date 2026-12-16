package com.RobinNotBad.BiliClient.activity.live;

import android.content.Context;
import android.content.Intent;
import android.os.Bundle;
import android.view.LayoutInflater;
import android.view.View;
import android.view.ViewGroup;
import android.widget.TextView;
import android.widget.Toast;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;
import androidx.recyclerview.widget.RecyclerView;

import com.RobinNotBad.BiliClient.R;
import com.RobinNotBad.BiliClient.activity.base.RefreshListActivity;
import com.RobinNotBad.BiliClient.api.LiveGuardRank;
import com.RobinNotBad.BiliClient.api.LiveGuardRankApi;

import java.io.IOException;
import java.util.Collections;
import java.util.List;

import okhttp3.Call;
import okhttp3.Callback;
import okhttp3.Response;

public final class LiveGuardRankActivity extends RefreshListActivity {
    private static final String ROOM = "room";
    private static final String ANCHOR = "anchor";

    static Intent newIntent(Context context, long roomId, long anchorId) {
        return new Intent(context, LiveGuardRankActivity.class)
                .putExtra(ROOM, roomId).putExtra(ANCHOR, anchorId);
    }

    private long roomId;
    private long anchorId;
    private Call request;
    private final RankAdapter adapter = new RankAdapter();

    @Override protected void onCreate(@Nullable Bundle state) {
        super.onCreate(state);
        setPageName(getString(R.string.live_guard_title));
        roomId = getIntent().getLongExtra(ROOM, 0L);
        anchorId = getIntent().getLongExtra(ANCHOR, 0L);
        setAdapter(adapter);
        if (roomId <= 0 || anchorId <= 0) {
            setRefreshing(false);
            showEmptyView(getString(R.string.live_guard_room_missing));
            return;
        }
        setOnRefreshListener(this::load);
        if (emptyView != null) emptyView.setOnClickListener(view -> load());
        load();
    }

    private void load() {
        if (isDestroyed() || isFinishing()) return;
        if (request != null) request.cancel();
        request = null;
        setRefreshing(true);
        hideEmptyView();
        try {
            request = LiveGuardRankApi.firstPage(roomId, anchorId);
        } catch (RuntimeException invalid) {
            publish(null, null);
            return;
        }
        request.enqueue(new Callback() {
            @Override public void onFailure(@NonNull Call call, @NonNull IOException error) {
                publish(call, null);
            }

            @Override public void onResponse(@NonNull Call call, @NonNull Response response) {
                try (Response closed = response) {
                    publish(call, closed.isSuccessful() ? LiveGuardRankApi.read(closed.body()) : null);
                } catch (IOException | RuntimeException invalid) {
                    publish(call, null);
                }
            }
        });
    }

    private void publish(Call call, @Nullable List<LiveGuardRank.Entry> result) {
        runOnUiThread(() -> {
            if (request != call || isDestroyed() || isFinishing()) return;
            request = null;
            setRefreshing(false);
            if (result == null) {
                // Keep existing data during transient failures; allow retry from the empty state.
                if (adapter.entries.isEmpty()) {
                    showEmptyView(getString(R.string.live_guard_error));
                } else {
                    Toast.makeText(this, R.string.live_guard_refresh_error, Toast.LENGTH_SHORT).show();
                }
                return;
            }
            adapter.entries = result;
            adapter.notifyDataSetChanged();
            if (result.isEmpty()) showEmptyView(getString(R.string.live_guard_empty));
            else hideEmptyView();
        });
    }

    @Override protected void onDestroy() {
        if (request != null) request.cancel();
        request = null;
        super.onDestroy();
    }

    private static final class RankAdapter extends RecyclerView.Adapter<RankAdapter.Row> {
        private List<LiveGuardRank.Entry> entries = Collections.emptyList();

        static final class Row extends RecyclerView.ViewHolder {
            final TextView name;
            final TextView days;
            Row(View view) {
                super(view);
                name = view.findViewById(R.id.guard_rank_name);
                days = view.findViewById(R.id.guard_rank_days);
            }
        }

        @NonNull @Override public Row onCreateViewHolder(@NonNull ViewGroup parent, int type) {
            return new Row(LayoutInflater.from(parent.getContext())
                    .inflate(R.layout.item_live_guard_rank, parent, false));
        }

        @Override public void onBindViewHolder(@NonNull Row holder, int position) {
            LiveGuardRank.Entry item = entries.get(position);
            Context context = holder.itemView.getContext();
            holder.name.setText(context.getString(R.string.live_guard_name, item.rank, item.name));
            holder.days.setText(context.getString(R.string.live_guard_days, item.days));
            holder.days.setVisibility(item.days > 0 ? View.VISIBLE : View.GONE);
        }

        @Override public int getItemCount() { return entries.size(); }
    }
}
