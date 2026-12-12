package com.RobinNotBad.BiliClient.adapter;

import android.content.Context;
import android.view.LayoutInflater;
import android.view.View;
import android.view.ViewGroup;
import android.widget.TextView;

import androidx.annotation.NonNull;
import androidx.recyclerview.widget.RecyclerView;

import com.RobinNotBad.BiliClient.R;
import com.RobinNotBad.BiliClient.listener.OnItemClickListener;
import com.RobinNotBad.BiliClient.listener.OnItemLongClickListener;
import com.RobinNotBad.BiliClient.util.StringUtil;

import java.util.ArrayList;

public class SearchHistoryAdapter extends RecyclerView.Adapter<SearchHistoryAdapter.BtnListHolder> {

    final Context context;
    final ArrayList<String> historyList;
    OnItemLongClickListener longClickListener;
    OnItemClickListener clickListener;

    public SearchHistoryAdapter(Context context, ArrayList<String> historyList) {
        this.context = context;
        this.historyList = historyList;
    }

    public void setOnLongClickListener(OnItemLongClickListener listener) {
        this.longClickListener = listener;
    }

    public void setOnClickListener(OnItemClickListener listener) {
        this.clickListener = listener;
    }

    @NonNull
    @Override
    public BtnListHolder onCreateViewHolder(@NonNull ViewGroup parent, int viewType) {
        View view = LayoutInflater.from(this.context).inflate(R.layout.cell_choose, parent, false);
        return new BtnListHolder(view);
    }

    @Override
    public void onBindViewHolder(@NonNull BtnListHolder holder, int position) {
        if (position < 0 || position >= historyList.size())
            return;
        String bound = historyList.get(position);
        holder.show(bound);

        holder.itemView.setOnClickListener(view -> {
            int current = holder.getAdapterPosition();
            if (clickListener != null && matchesCurrentHistory(current, bound)) {
                clickListener.onItemClick(current);
            }
        });

        holder.itemView.setOnLongClickListener(view -> {
            int current = holder.getAdapterPosition();
            if (longClickListener == null || !matchesCurrentHistory(current, bound)) return false;
            longClickListener.onItemLongClick(current);
            return true;
        });
    }

    private boolean matchesCurrentHistory(int position, String bound) {
        return position >= 0 && position < historyList.size() && bound.equals(historyList.get(position));
    }

    @Override
    public int getItemCount() {
        return historyList != null ? historyList.size() : 0;
    }

    public static class BtnListHolder extends RecyclerView.ViewHolder {
        final TextView text_view;

        public BtnListHolder(@NonNull View itemView) {
            super(itemView);
            text_view = itemView.findViewById(R.id.text);
        }

        public void show(String text) {
            text_view.setText(StringUtil.htmlToString(text));
        }
    }
}
