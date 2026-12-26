package com.RobinNotBad.BiliClient.adapter;

import android.view.LayoutInflater;
import android.view.View;
import android.view.ViewGroup;
import android.widget.ImageView;
import android.widget.TextView;

import androidx.annotation.NonNull;
import androidx.recyclerview.widget.RecyclerView;

import com.RobinNotBad.BiliClient.R;
import com.RobinNotBad.BiliClient.model.KuwoSong;
import com.RobinNotBad.BiliClient.util.GlideUtil;

import java.util.List;
import java.util.Locale;

/**
 * 酷我音乐列表通用适配器：单曲 / 歌手 / 专辑 / 歌单统一成一行（封面 + 标题 + 副标题 + 尾部信息）。
 *
 * <p>行数据由各页面把自己模型转成 {@link Row}，{@link Row#tag} 保留原始对象用于点击分发。
 */
public class KuwoListAdapter extends RecyclerView.Adapter<KuwoListAdapter.Holder> {

    /** 一行展示数据 */
    public static class Row {
        public String title = "";
        public String subtitle = "";
        public String cover = "";
        /** 末尾弱提示：歌曲时长 / 歌曲数等，空串隐藏 */
        public String trailing = "";
        /** 原始模型（KuwoSong / KuwoArtist / KuwoAlbum / KuwoPlaylist 等） */
        public Object tag;

        public Row() {
        }

        public Row(String title, String subtitle, String cover, String trailing, Object tag) {
            this.title = title == null ? "" : title;
            this.subtitle = subtitle == null ? "" : subtitle;
            this.cover = cover == null ? "" : cover;
            this.trailing = trailing == null ? "" : trailing;
            this.tag = tag;
        }
    }

    public interface OnRowClickListener {
        void onRowClick(Row row);
    }

    /** 长按回调；返回 true 表示已处理 */
    public interface OnRowLongClickListener {
        boolean onRowLongClick(Row row);
    }

    private final List<Row> rows;
    private final OnRowClickListener listener;
    private final OnRowLongClickListener longClickListener;

    public KuwoListAdapter(List<Row> rows, OnRowClickListener listener) {
        this(rows, listener, null);
    }

    public KuwoListAdapter(List<Row> rows, OnRowClickListener listener,
                           OnRowLongClickListener longClickListener) {
        this.rows = rows;
        this.listener = listener;
        this.longClickListener = longClickListener;
    }

    /** 歌曲行统一构造（列表页 / 收藏夹共用）。 */
    public static Row songRow(KuwoSong song) {
        String subtitle = song.artist == null ? "" : song.artist;
        if (song.album != null && !song.album.isEmpty()) {
            subtitle = subtitle.isEmpty() ? song.album : subtitle + " · " + song.album;
        }
        return new Row(song.name, subtitle, song.coverUrl, formatDuration(song.durationSec), song);
    }

    /** 时长秒 → mm:ss（0 返回空串） */
    public static String formatDuration(int seconds) {
        if (seconds <= 0) return "";
        return String.format(Locale.US, "%02d:%02d", seconds / 60, seconds % 60);
    }

    @NonNull
    @Override
    public Holder onCreateViewHolder(@NonNull ViewGroup parent, int viewType) {
        View view = LayoutInflater.from(parent.getContext())
                .inflate(R.layout.item_kuwo_row, parent, false);
        return new Holder(view);
    }

    @Override
    public void onBindViewHolder(@NonNull Holder holder, int position) {
        final Row row = rows.get(position);
        holder.title.setText(row.title);
        holder.subtitle.setText(row.subtitle);
        if (row.trailing == null || row.trailing.isEmpty()) {
            holder.trailing.setVisibility(View.GONE);
        } else {
            holder.trailing.setVisibility(View.VISIBLE);
            holder.trailing.setText(row.trailing);
        }
        if (row.cover == null || row.cover.isEmpty()) {
            holder.cover.setImageResource(R.mipmap.akari);
        } else {
            //外站原图：不能走会拼 B 站 CDN 缩放后缀的 request()
            GlideUtil.requestRaw(holder.cover, row.cover, R.mipmap.akari);
        }
        holder.itemView.setOnClickListener(v -> {
            if (listener != null) listener.onRowClick(row);
        });
        if (longClickListener != null) {
            holder.itemView.setOnLongClickListener(v -> longClickListener.onRowLongClick(row));
        } else {
            holder.itemView.setOnLongClickListener(null);
        }
    }

    @Override
    public int getItemCount() {
        return rows.size();
    }

    public static class Holder extends RecyclerView.ViewHolder {
        final ImageView cover;
        final TextView title, subtitle, trailing;

        Holder(@NonNull View itemView) {
            super(itemView);
            cover = itemView.findViewById(R.id.cover);
            title = itemView.findViewById(R.id.title);
            subtitle = itemView.findViewById(R.id.subtitle);
            trailing = itemView.findViewById(R.id.trailing);
        }
    }
}
