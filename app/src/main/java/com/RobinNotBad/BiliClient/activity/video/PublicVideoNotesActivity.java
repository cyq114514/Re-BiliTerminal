package com.RobinNotBad.BiliClient.activity.video;

import android.content.Context;
import android.content.Intent;
import android.os.Bundle;
import android.view.LayoutInflater;
import android.view.View;
import android.view.ViewGroup;
import android.widget.TextView;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;
import androidx.recyclerview.widget.RecyclerView;

import com.RobinNotBad.BiliClient.R;
import com.RobinNotBad.BiliClient.activity.base.RefreshListActivity;
import com.RobinNotBad.BiliClient.api.PublicVideoNotes;
import com.RobinNotBad.BiliClient.api.PublicVideoNotesApi;
import com.RobinNotBad.BiliClient.model.VideoInfo;

import java.io.IOException;

import okhttp3.Call;
import okhttp3.Callback;
import okhttp3.Response;

public final class PublicVideoNotesActivity extends RefreshListActivity {
    private long aid;
    private VideoInfo timeline;

    public static Intent open(Context context, VideoInfo video) {
        Intent intent = new Intent(context, PublicVideoNotesActivity.class).putExtra("aid", video.aid);
        PublicNoteTimeline.put(intent, video);
        return intent;
    }

    private Call request;
    private final PublicNotesPaging paging = new PublicNotesPaging();
    private final NotesAdapter adapter = new NotesAdapter();

    @Override protected void onCreate(@Nullable Bundle state) {
        super.onCreate(state);
        aid = getIntent().getLongExtra("aid", 0);
        timeline = PublicNoteTimeline.read(getIntent(), aid);
        setPageName(getString(R.string.public_notes_title));
        setAdapter(adapter);
        if (aid <= 0) {
            setRefreshing(false);
            showEmptyView(getString(R.string.public_notes_error));
            return;
        }
        setOnRefreshListener(() -> startBatch(paging.retry() ? paging.nextPage() : 1, true));
        setOnLoadMoreListener(ignored -> startBatch(paging.nextPage(), false));
        if (emptyView != null) emptyView.setOnClickListener(v -> startBatch(paging.nextPage(), false));
        startBatch(1, true);
    }

    private void startBatch(int number, boolean reset) {
        if (number <= 0 || (!reset && request != null)) return;
        paging.startBatch();
        load(number);
    }

    private void load(int number) {
        if (isFinishing() || isDestroyed()) return;
        if (request != null) request.cancel();
        request = null;
        page = number;
        hideEmptyView();
        setRefreshing(true);
        try {
            request = PublicVideoNotesApi.list(aid, number);
        } catch (RuntimeException unavailable) {
            showRetry(number);
            return;
        }
        request.enqueue(new Callback() {
            @Override public void onFailure(@NonNull Call call, @NonNull IOException failure) {
                publish(call, number, null);
            }

            @Override public void onResponse(@NonNull Call call, @NonNull Response response) {
                try (Response closed = response) {
                    publish(call, number, PublicVideoNotesApi.readPage(closed, number));
                } catch (IOException | RuntimeException ignored) {
                    publish(call, number, null);
                }
            }
        });
    }

    private void publish(Call call, int number, @Nullable PublicVideoNotes.Page result) {
        runOnUiThread(() -> {
            if (request != call || isFinishing() || isDestroyed()) return;
            request = null;
            if (result == null) {
                showRetry(number);
                return;
            }
            if (paging.accept(number, result)) {
                adapter.notifyDataSetChanged();
                load(paging.nextPage());
                return;
            }
            setRefreshing(false);
            setBottom(paging.nextPage() == 0);
            adapter.notifyDataSetChanged();
            if (paging.entries().isEmpty()) {
                showEmptyView(getString(result.disabled ? R.string.public_notes_disabled
                        : paging.nextPage() > 0 ? R.string.public_notes_more : R.string.public_notes_empty));
            } else hideEmptyView();
        });
    }

    private void showRetry(int number) {
        paging.failed(number);
        // Keep the existing list and display an explicit retry for this exact page.
        setBottom(true);
        setRefreshing(false);
        adapter.notifyDataSetChanged();
        if (paging.entries().isEmpty()) showEmptyView(getString(R.string.public_notes_error));
    }

    @Override protected void onDestroy() {
        if (request != null) request.cancel();
        request = null;
        super.onDestroy();
    }

    private final class NotesAdapter extends RecyclerView.Adapter<NotesAdapter.Row> {
        final class Row extends RecyclerView.ViewHolder {
            final TextView title;
            final TextView summary;
            Row(View item) {
                super(item);
                title = item.findViewById(R.id.public_note_title);
                summary = item.findViewById(R.id.public_note_summary);
            }
        }

        @NonNull @Override public Row onCreateViewHolder(@NonNull ViewGroup parent, int type) {
            return new Row(LayoutInflater.from(parent.getContext())
                    .inflate(R.layout.item_public_note, parent, false));
        }

        @Override public void onBindViewHolder(@NonNull Row holder, int position) {
            if (position == paging.entries().size()) {
                holder.title.setText(paging.retry() ? R.string.public_notes_retry : R.string.public_notes_more);
                holder.summary.setVisibility(View.GONE);
                holder.itemView.setOnClickListener(view -> startBatch(paging.nextPage(), false));
                return;
            }
            PublicVideoNotes.Entry item = paging.entries().get(position);
            holder.title.setText(item.title.isEmpty() ? getString(R.string.public_note_untitled) : item.title);
            holder.summary.setText(item.summary);
            holder.summary.setVisibility(item.summary.isEmpty() ? View.GONE : View.VISIBLE);
            holder.itemView.setOnClickListener(view -> startActivity(NoteActivity.publicDetail(
                    PublicVideoNotesActivity.this, aid, item.cvid, timeline)));
        }

        @Override public int getItemCount() {
            int size = paging.entries().size();
            return size + (size > 0 && paging.nextPage() > 0 ? 1 : 0);
        }
    }
}
