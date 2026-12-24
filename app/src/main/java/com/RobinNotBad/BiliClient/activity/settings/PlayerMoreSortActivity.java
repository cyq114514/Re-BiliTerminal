package com.RobinNotBad.BiliClient.activity.settings;

import android.annotation.SuppressLint;
import android.os.Bundle;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;
import androidx.core.view.ViewCompat;
import androidx.recyclerview.widget.ItemTouchHelper;
import androidx.recyclerview.widget.LinearLayoutManager;
import androidx.recyclerview.widget.RecyclerView;

import com.RobinNotBad.BiliClient.R;
import com.RobinNotBad.BiliClient.activity.base.BaseActivity;
import com.RobinNotBad.BiliClient.adapter.DragAdapter;
import com.RobinNotBad.BiliClient.ui.theme.DesignTokens;
import com.RobinNotBad.BiliClient.util.MsgUtil;
import com.RobinNotBad.BiliClient.util.PlayerMoreOrder;
import com.RobinNotBad.BiliClient.util.SharedPreferencesUtil;

import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/**
 * 播放器「更多」菜单排序：拖动调整功能先后（长按行拖动），顺序以功能 id 串写入
 * {@link PlayerMoreOrder#keyFor(String)} 对应的 SP key，播放页打开「更多」时按该顺序排。
 * 与 {@link QookieMoreSortActivity} 共用 DragAdapter 与同一套交互。
 */
public abstract class PlayerMoreSortActivity extends BaseActivity {

    final List<String> data = new ArrayList<>();
    final Map<String, String> displayKeyMap = new HashMap<>();

    /** 目标播放器：{@link PlayerMoreOrder#TARGET_AUDIO} / {@link PlayerMoreOrder#TARGET_MUSIC} */
    protected abstract String target();

    @SuppressLint("MissingInflatedId")
    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        setContentView(R.layout.activity_simple_list);
        setPageName("更多菜单排序");

        String[] ids = PlayerMoreOrder.idsFor(target());
        String[] names = PlayerMoreOrder.namesFor(target());
        String order = SharedPreferencesUtil.getString(PlayerMoreOrder.keyFor(target()), "");

        //已保存顺序在前，未列出的（含新版本新增项）按默认顺序补在末尾
        if (!order.isEmpty()) {
            for (String part : order.split(",")) {
                String id = part.trim();
                int idx = indexOf(ids, id);
                if (idx >= 0 && !displayKeyMap.containsKey(names[idx])) {
                    data.add(names[idx]);
                    displayKeyMap.put(names[idx], ids[idx]);
                }
            }
        }
        for (int i = 0; i < ids.length; i++) {
            if (!displayKeyMap.containsKey(names[i])) {
                data.add(names[i]);
                displayKeyMap.put(names[i], ids[i]);
            }
        }

        RecyclerView recyclerView = findViewById(R.id.recyclerView);
        recyclerView.setLayoutManager(new LinearLayoutManager(this));
        DragAdapter dragAdapter = new DragAdapter(this, data);
        recyclerView.setAdapter(dragAdapter);

        ItemTouchHelper helper = new ItemTouchHelper(new DragCallBack(dragAdapter, data));
        helper.attachToRecyclerView(recyclerView);

        dragAdapter.setOnItemClickListener(new DragAdapter.OnItemClickListener() {
            @Override public void onItemClick(int position) { }
            @Override public void onItemLongClick(DragAdapter.ViewHolder holder) {
                if (holder.getAdapterPosition() != dragAdapter.getFixedPosition())
                    helper.startDrag(holder);
            }
        });
        dragAdapter.registerAdapterDataObserver(new RecyclerView.AdapterDataObserver() {
            @Override public void onChanged() { save(); }
        });
    }

    private static int indexOf(String[] arr, String v) {
        for (int i = 0; i < arr.length; i++) if (arr[i].equals(v)) return i;
        return -1;
    }

    @Override protected void onResume() {
        super.onResume();
        MsgUtil.showMsg("长按并拖动以排序~");
    }

    @Override protected void onPause() {
        super.onPause();
        save();
        MsgUtil.showMsg("已保存");
    }

    private void save() {
        StringBuilder sb = new StringBuilder();
        boolean first = true;
        for (String name : data) {
            String key = displayKeyMap.get(name);
            if (key == null) continue;
            if (!first) sb.append(",");
            sb.append(key);
            first = false;
        }
        SharedPreferencesUtil.putString(PlayerMoreOrder.keyFor(target()), sb.toString());
    }

    static class DragCallBack extends ItemTouchHelper.Callback {
        final DragAdapter adapter;
        final List<String> data;

        DragCallBack(DragAdapter adapter, List<String> data) {
            this.adapter = adapter;
            this.data = data;
        }

        @Override
        public int getMovementFlags(@NonNull RecyclerView recyclerView, @NonNull RecyclerView.ViewHolder viewHolder) {
            return makeMovementFlags(ItemTouchHelper.UP | ItemTouchHelper.DOWN, 0);
        }

        @Override
        public boolean onMove(@NonNull RecyclerView recyclerView, RecyclerView.ViewHolder from, RecyclerView.ViewHolder target) {
            int a = from.getAdapterPosition(), b = target.getAdapterPosition();
            if (a == adapter.getFixedPosition() || b == adapter.getFixedPosition()) return false;
            if (a < b) for (int i = a; i < b; i++) Collections.swap(data, i, i + 1);
            else for (int i = a; i > b; i--) Collections.swap(data, i, i - 1);
            adapter.notifyItemMoved(a, b);
            return true;
        }

        @Override public void onSwiped(@NonNull RecyclerView.ViewHolder viewHolder, int direction) { }

        @Override
        public void onSelectedChanged(@Nullable RecyclerView.ViewHolder viewHolder, int actionState) {
            super.onSelectedChanged(viewHolder, actionState);
            if (viewHolder == null) return;
            if (actionState == ItemTouchHelper.ACTION_STATE_DRAG)
                ViewCompat.animate(viewHolder.itemView).setDuration(DesignTokens.duration(200)).scaleX(1.05f).scaleY(1.05f).start();
            else if (actionState == ItemTouchHelper.ACTION_STATE_IDLE)
                ViewCompat.animate(viewHolder.itemView).setDuration(DesignTokens.duration(200)).scaleX(1f).scaleY(1f).start();
        }
    }
}
