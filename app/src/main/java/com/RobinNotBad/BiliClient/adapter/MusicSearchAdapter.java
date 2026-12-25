package com.RobinNotBad.BiliClient.adapter;

import android.view.LayoutInflater;
import android.view.View;
import android.view.ViewGroup;
import android.widget.TextView;

import androidx.annotation.NonNull;
import androidx.recyclerview.widget.RecyclerView;

import com.RobinNotBad.BiliClient.R;
import com.RobinNotBad.BiliClient.ui.theme.ThemeManager;

import java.util.List;

/**
 * 音乐搜索页关键词列表：空输入时显示「搜索历史（带清空按钮）+ 酷我热搜（带排名）」分组，
 * 输入时显示搜索建议。历史行支持长按删除单条。
 */
public class MusicSearchAdapter extends RecyclerView.Adapter<RecyclerView.ViewHolder> {

    private static final int TYPE_HEADER = 0;
    private static final int TYPE_KEYWORD = 1;

    public static final class Row {
        public final boolean header;
        public final String text;
        public final String actionLabel;
        public final String actionId;
        public final int rank;      // >0 显示排名；-1 隐藏排名
        public final boolean history;

        private Row(boolean header, String text, String actionLabel, String actionId,
                    int rank, boolean history) {
            this.header = header;
            this.text = text == null ? "" : text;
            this.actionLabel = actionLabel;
            this.actionId = actionId;
            this.rank = rank;
            this.history = history;
        }

        public static Row header(String title, String actionLabel, String actionId) {
            return new Row(true, title, actionLabel, actionId, -1, false);
        }

        public static Row history(String keyword) {
            return new Row(false, keyword, null, null, -1, true);
        }

        public static Row hot(String keyword, int rank) {
            return new Row(false, keyword, null, null, rank, false);
        }

        public static Row suggest(String keyword) {
            return new Row(false, keyword, null, null, -1, false);
        }
    }

    public interface OnActionListener {
        void onKeywordClick(Row row);

        boolean onKeywordLongClick(Row row);

        void onHeaderActionClick(Row row);
    }

    private final List<Row> rows;
    private final OnActionListener listener;

    public MusicSearchAdapter(List<Row> rows, OnActionListener listener) {
        this.rows = rows;
        this.listener = listener;
    }

    @Override
    public int getItemViewType(int position) {
        return rows.get(position).header ? TYPE_HEADER : TYPE_KEYWORD;
    }

    @NonNull
    @Override
    public RecyclerView.ViewHolder onCreateViewHolder(@NonNull ViewGroup parent, int viewType) {
        LayoutInflater inflater = LayoutInflater.from(parent.getContext());
        if (viewType == TYPE_HEADER) {
            return new HeaderHolder(inflater.inflate(R.layout.item_music_section_header, parent, false));
        }
        return new KeywordHolder(inflater.inflate(R.layout.item_kuwo_keyword, parent, false));
    }

    @Override
    public void onBindViewHolder(@NonNull RecyclerView.ViewHolder holder, int position) {
        final Row row = rows.get(position);
        if (holder instanceof HeaderHolder) {
            HeaderHolder h = (HeaderHolder) holder;
            h.title.setText(row.text);
            if (row.actionLabel == null || row.actionLabel.isEmpty()) {
                h.action.setVisibility(View.GONE);
                h.action.setOnClickListener(null);
            } else {
                h.action.setVisibility(View.VISIBLE);
                h.action.setText(row.actionLabel);
                h.action.setTextColor(ThemeManager.getPrimary());
                h.action.setOnClickListener(v -> {
                    if (listener != null) listener.onHeaderActionClick(row);
                });
            }
            h.itemView.setOnClickListener(null);
            h.itemView.setOnLongClickListener(null);
            return;
        }

        KeywordHolder k = (KeywordHolder) holder;
        if (row.rank > 0) {
            k.rank.setVisibility(View.VISIBLE);
            k.rank.setText(String.valueOf(row.rank));
            k.rank.setTextColor(row.rank <= 3
                    ? ThemeManager.getPrimary()
                    : k.itemView.getResources().getColor(R.color.text_gray));
        } else {
            // 历史/建议不显示名次，但保留占位让关键词文字与热搜左对齐
            k.rank.setVisibility(View.INVISIBLE);
        }
        k.keyword.setText(row.text);
        k.itemView.setOnClickListener(v -> {
            if (listener != null) listener.onKeywordClick(row);
        });
        k.itemView.setOnLongClickListener(v -> {
            if (!row.history || listener == null) return false;
            return listener.onKeywordLongClick(row);
        });
    }

    @Override
    public int getItemCount() {
        return rows.size();
    }

    static class HeaderHolder extends RecyclerView.ViewHolder {
        final TextView title, action;

        HeaderHolder(@NonNull View itemView) {
            super(itemView);
            title = itemView.findViewById(R.id.headerTitle);
            action = itemView.findViewById(R.id.headerAction);
        }
    }

    static class KeywordHolder extends RecyclerView.ViewHolder {
        final TextView rank, keyword;

        KeywordHolder(@NonNull View itemView) {
            super(itemView);
            rank = itemView.findViewById(R.id.rank);
            keyword = itemView.findViewById(R.id.keyword);
        }
    }
}
