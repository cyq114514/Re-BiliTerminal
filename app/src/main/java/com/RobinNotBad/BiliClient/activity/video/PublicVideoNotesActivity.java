package com.RobinNotBad.BiliClient.activity.video;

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
import com.RobinNotBad.BiliClient.api.PublicVideoNotes;
import com.RobinNotBad.BiliClient.api.PublicVideoNotesApi;
import com.RobinNotBad.BiliClient.model.VideoInfo;

import java.io.IOException;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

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
    private final List<PublicVideoNotes.Entry> items = new ArrayList<>();
    private final Set<Long> seen = new HashSet<>();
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
        setOnRefreshListener(() -> load(1));
        setOnLoadMoreListener(this::load);
        if (emptyView != null) emptyView.setOnClickListener(v -> load(1));
        load(1);
    }

    private void load(int number) {
        if (isFinishing() || isDestroyed()) return;
        if (request != null) request.cancel();
        if (number == 1) {
            page = 1;
            hideEmptyView();
        }
        setRefreshing(true);
        request = PublicVideoNotesApi.list(aid, number);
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
            setRefreshing(false);
            if (result == null) {
                setBottom(true);
                if (items.isEmpty()) showEmptyView(getString(R.string.public_notes_error));
                else Toast.makeText(this, R.string.public_notes_retry, Toast.LENGTH_SHORT).show();
                return;
            }
            if (number == 1 || result.disabled) {
                items.clear();
                seen.clear();
            }
            int before = items.size();
            for (PublicVideoNotes.Entry item : result.entries) {
                if (seen.add(item.cvid)) items.add(item);
            }
            setBottom(!result.hasMore || before == items.size());
            adapter.notifyDataSetChanged();
            if (items.isEmpty()) {
                showEmptyView(getString(result.disabled ? R.string.public_notes_disabled
                        : R.string.public_notes_empty));
            } else hideEmptyView();
        });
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
            PublicVideoNotes.Entry item = items.get(position);
            holder.title.setText(item.title.isEmpty() ? getString(R.string.public_note_untitled) : item.title);
            holder.summary.setText(item.summary);
            holder.summary.setVisibility(item.summary.isEmpty() ? View.GONE : View.VISIBLE);
            holder.itemView.setOnClickListener(view -> startActivity(NoteActivity.publicDetail(
                    PublicVideoNotesActivity.this, aid, item.cvid, timeline)));
        }

        @Override public int getItemCount() { return items.size(); }
    }
}
