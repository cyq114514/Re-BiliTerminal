package com.RobinNotBad.BiliClient.activity.music;

import android.content.Intent;
import android.content.SharedPreferences;
import android.os.Bundle;
import android.text.Editable;
import android.text.TextWatcher;
import android.view.LayoutInflater;
import android.view.View;
import android.view.ViewGroup;
import android.widget.EditText;
import android.widget.TextView;

import androidx.annotation.NonNull;
import androidx.recyclerview.widget.RecyclerView;

import com.RobinNotBad.BiliClient.R;
import com.RobinNotBad.BiliClient.activity.base.BaseActivity;
import com.RobinNotBad.BiliClient.activity.player.AudioPlayerActivity;
import com.RobinNotBad.BiliClient.activity.video.local.DownloadListActivity;
import com.RobinNotBad.BiliClient.activity.video.local.LocalListActivity;
import com.RobinNotBad.BiliClient.service.DownloadService;
import com.RobinNotBad.BiliClient.util.AdaptiveDialog;
import com.RobinNotBad.BiliClient.model.AudioQueue;
import com.RobinNotBad.BiliClient.model.VideoCard;
import com.RobinNotBad.BiliClient.service.AudioPlayerService;
import com.RobinNotBad.BiliClient.ui.theme.ThemeApplier;
import com.RobinNotBad.BiliClient.ui.widget.recycler.CustomLinearManager;
import com.RobinNotBad.BiliClient.util.MsgUtil;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;

/** 搜索只读取本机快照。用户点击后才打开播放器。 */
public final class MusicHomeActivity extends BaseActivity {
    private final List<Row> rows = new ArrayList<>();
    private final MusicAdapter adapter = new MusicAdapter();
    private SharedPreferences favorites;
    private EditText input;

    @Override protected void onCreate(Bundle state) {
        super.onCreate(state);
        setContentView(R.layout.activity_music_home);
        findViewById(R.id.top).setOnClickListener(v -> finish());
        favorites = getSharedPreferences("music_au_favorites", MODE_PRIVATE);
        RecyclerView recycler = findViewById(R.id.recycler);
        recycler.setLayoutManager(new CustomLinearManager(this));
        recycler.setAdapter(adapter);
        recycler.requestFocus();
        input = findViewById(R.id.musicQuery);
        input.addTextChangedListener(new TextWatcher() {
            @Override public void beforeTextChanged(CharSequence s, int start, int count, int after) {}
            @Override public void onTextChanged(CharSequence s, int start, int before, int count) {}
            @Override public void afterTextChanged(Editable s) {
                refresh();
                recycler.scrollToPosition(0);
            }
        });
    }

    @Override protected void onResume() {
        super.onResume();
        refresh();
    }

    private void refresh() {
        rows.clear();
        MusicQuery query = new MusicQuery(input.getText().toString());
        Map<String, ?> saved = favorites.getAll();
        if (query.sid > 0) {
            rows.add(new Row("▶", "音频 au" + query.sid, "长按收藏或取消", () -> {
                AudioPlayerService.startSingleAudio(this, query.sid);
                openPlayer();
            }, query.sid));
            rows.add(new Row("↓", "缓存 au" + query.sid, "仅限有权保存的免费音频",
                    () -> confirmCache(query.sid), 0));
        }
        List<VideoCard> matches = new ArrayList<>();
        for (Map.Entry<String, ?> entry : new TreeMap<>(saved).entrySet()) {
            long id = MusicQuery.parseId(entry.getKey());
            if (id == 0 || !(entry.getValue() instanceof String)) continue;
            String title = (String) entry.getValue();
            if (!query.matches(id, title, null)) continue;
            VideoCard song = new VideoCard();
            song.aid = id;
            song.type = "audio";
            song.title = title;
            int index = matches.size();
            matches.add(song);
            rows.add(new Row("★", title, "本机收藏 · au" + id + " · 长按取消", () -> {
                AudioPlayerService.startQueue(this, matches, -1, "", "本机收藏", index, 0);
                openPlayer();
            }, id));
        }
        for (VideoCard item : AudioQueue.get().getItems()) {
            long id = "audio".equals(item.type) ? item.aid : 0;
            if (!query.matches(id, item.title, item.upName)) continue;
            String hint = id == 0 ? "" : saved.containsKey(String.valueOf(id)) ? " · 长按取消收藏" : " · 长按收藏";
            rows.add(new Row("♫", item.title, "队列 " + (item.upName == null ? "" : item.upName) + hint, () -> {
                // 翻页或切换队列后不能复用旧下标。
                int index = AudioQueue.get().getItems().indexOf(item);
                if (index < 0) {
                    refresh();
                    MsgUtil.showMsg("播放队列已更新");
                    return;
                }
                if (index != AudioQueue.get().getIndex() || !AudioPlayerService.isActive()) {
                    AudioPlayerService.playIndex(this, index);
                }
                openPlayer();
            }, id));
        }
        rows.add(new Row("↓", "本地音频", rows.isEmpty() ? "暂无匹配，打开缓存或输入 au 号" : "打开缓存列表",
                () -> startActivity(new Intent(this, LocalListActivity.class)
                        .putExtra(LocalListActivity.EXTRA_AUDIO_ONLY, true)), 0));
        rows.add(new Row("≡", "下载管理", "查看进度、取消或重试",
                () -> startActivity(new Intent(this, DownloadListActivity.class)), 0));
        adapter.notifyDataSetChanged();
    }

    private void confirmCache(long sid) {
        new AdaptiveDialog.Builder(this)
                .setTitle("缓存 au" + sid)
                .setMessage("请确认有权保存这首音频。将使用网络下载到本地，付费与试听音频不缓存。")
                .setPositiveButton("开始缓存", (dialog, which) ->
                        DownloadService.startDownloadAuAudio("音频 au" + sid, sid, ""))
                .setNegativeButton("取消", null)
                .show();
    }

    private void openPlayer() {
        startActivity(new Intent(this, AudioPlayerActivity.class));
    }

    private void toggle(Row row) {
        String key = String.valueOf(row.sid);
        if (favorites.contains(key)) {
            favorites.edit().remove(key).apply();
            MsgUtil.showMsg("已取消收藏");
        } else {
            favorites.edit().putString(key, row.title).apply();
            MsgUtil.showMsg("已收藏到本机");
        }
        refresh();
    }

    private static final class Row {
        final String icon, title, hint;
        final Runnable action;
        final long sid;

        Row(String icon, String title, String hint, Runnable action, long sid) {
            this.icon = icon;
            this.title = title == null || title.isEmpty() ? "au" + sid : title;
            this.hint = hint;
            this.action = action;
            this.sid = sid;
        }
    }

    private final class MusicAdapter extends RecyclerView.Adapter<RecyclerView.ViewHolder> {
        @NonNull @Override public RecyclerView.ViewHolder onCreateViewHolder(@NonNull ViewGroup parent, int type) {
            View view = LayoutInflater.from(parent.getContext()).inflate(R.layout.cell_audio_queue, parent, false);
            ThemeApplier.apply(view);
            return new RecyclerView.ViewHolder(view) {};
        }

        @Override public void onBindViewHolder(@NonNull RecyclerView.ViewHolder holder, int position) {
            Row row = rows.get(position);
            View view = holder.itemView;
            ((TextView) view.findViewById(R.id.indexText)).setText(row.icon);
            ((TextView) view.findViewById(R.id.titleText)).setText(row.title);
            ((TextView) view.findViewById(R.id.upNameText)).setText(row.hint);
            view.setOnClickListener(v -> row.action.run());
            view.setOnLongClickListener(row.sid <= 0 ? null : v -> {
                toggle(row);
                return true;
            });
            view.setLongClickable(row.sid > 0);
        }

        @Override public int getItemCount() { return rows.size(); }
    }
}
