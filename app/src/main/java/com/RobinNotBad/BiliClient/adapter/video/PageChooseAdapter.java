package com.RobinNotBad.BiliClient.adapter.video;

import android.content.Context;
import android.util.TypedValue;
import android.view.LayoutInflater;
import android.view.View;
import android.view.ViewGroup;
import android.widget.TextView;

import androidx.annotation.NonNull;
import androidx.core.content.ContextCompat;
import androidx.recyclerview.widget.RecyclerView;

import com.RobinNotBad.BiliClient.R;
import com.RobinNotBad.BiliClient.listener.OnItemClickListener;
import com.RobinNotBad.BiliClient.listener.OnItemLongClickListener;
import com.RobinNotBad.BiliClient.ui.theme.ThemeManager;

import java.util.ArrayList;

//分页视频选集
//2023-08-29

public class PageChooseAdapter extends RecyclerView.Adapter<PageChooseAdapter.Holder> {

    final Context context;
    final ArrayList<String> nameList;
    //上次观看的分P下标（-1 表示无记录），bind 时必须双向赋色，避免复用残影
    private int historyIndex = -1;
    private java.util.List<Long> cacheCids;
    private java.util.Set<Long> selectedCacheCids;
    private final int defaultTextColor;
    /** 列表第一项的入口卡（下载模式用「下载全部分P」），为 null 时行为与旧版完全一致 */
    private final View headerView;
    private final int headerOffset;

    OnItemClickListener onItemClickListener;
    OnItemLongClickListener onItemLongClickListener;

    public PageChooseAdapter(Context context, ArrayList<String> nameList) {
        this(context, nameList, null);
    }

    /**
     * @param headerView 置顶入口卡；非 null 时它占 position 0，外部拿到的分P下标仍是「从 0 开始的真实分P序号」
     */
    public PageChooseAdapter(Context context, ArrayList<String> nameList, View headerView) {
        this.context = context;
        this.nameList = nameList;
        this.headerView = headerView;
        this.headerOffset = headerView != null ? 1 : 0;
        TypedValue typedValue = new TypedValue();
        context.getTheme().resolveAttribute(android.R.attr.textColorPrimary, typedValue, true);
        defaultTextColor = typedValue.resourceId != 0
                ? ContextCompat.getColor(context, typedValue.resourceId)
                : typedValue.data;
    }

    public void setCacheSelection(java.util.List<Long> cids, java.util.Set<Long> selected) {
        cacheCids = cids;
        selectedCacheCids = selected;
        notifyItemRangeChanged(headerOffset, nameList.size());
    }

    public void setHistoryIndex(int historyIndex) {
        this.historyIndex = historyIndex;
    }

    public void setOnItemClickListener(OnItemClickListener listener) {
        this.onItemClickListener = listener;
    }

    public void setOnItemLongClickListener(OnItemLongClickListener listener) {
        this.onItemLongClickListener = listener;
    }

    @Override
    public int getItemViewType(int position) {
        return headerOffset == 1 && position == 0 ? 1 : 0;
    }

    @NonNull
    @Override
    public Holder onCreateViewHolder(@NonNull ViewGroup parent, int viewType) {
        if (viewType == 1) return new Holder(headerView);
        View view = LayoutInflater.from(this.context).inflate(R.layout.cell_choose, parent, false);
        return new Holder(view);
    }

    @Override
    public void onBindViewHolder(@NonNull Holder holder, int position) {
        //入口卡：自己的点击在外部设好，这里不参与分P逻辑
        if (holder.folder_name == null) return;

        int index = position - headerOffset;
        if (index < 0 || index >= nameList.size())
            return;

        boolean selected = cacheCids != null && index < cacheCids.size()
                && selectedCacheCids.contains(cacheCids.get(index));
        holder.itemView.setSelected(selected);
        String prefix = cacheCids == null ? "" : (selected ? "✓ " : "○ ");
        holder.folder_name.setText(prefix + nameList.get(index));
        //历史分P高亮走主题强调色：此前是硬编码旧版粉 0xFFFB7299，自定义主题下永远是旧粉
        holder.folder_name.setTextColor(index == historyIndex
                ? ThemeManager.getPrimary() : defaultTextColor);

        //点击时取 ViewHolder 当前位置，不捕获 bind 时的 position：删除后未重绑的 ViewHolder 会带回旧下标
        holder.itemView.setOnClickListener(view -> {
            int currentPosition = holder.getAdapterPosition();
            if (onItemClickListener != null && currentPosition != RecyclerView.NO_POSITION)
                onItemClickListener.onItemClick(currentPosition - headerOffset);
        });

        holder.itemView.setOnLongClickListener(view -> {
            int currentPosition = holder.getAdapterPosition();
            if (onItemLongClickListener != null && currentPosition != RecyclerView.NO_POSITION) {
                onItemLongClickListener.onItemLongClick(currentPosition - headerOffset);
                return true;
            } else
                return false;
        });
    }

    @Override
    public int getItemCount() {
        return (nameList != null ? nameList.size() : 0) + headerOffset;
    }

    public static class Holder extends RecyclerView.ViewHolder {
        final TextView folder_name;

        public Holder(@NonNull View itemView) {
            super(itemView);
            //入口卡的布局里没有 R.id.text，这里为 null，bind 时据此跳过
            folder_name = itemView.findViewById(R.id.text);
        }
    }
}
