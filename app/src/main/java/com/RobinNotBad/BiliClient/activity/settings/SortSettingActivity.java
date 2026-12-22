package com.RobinNotBad.BiliClient.activity.settings;

import com.RobinNotBad.BiliClient.ui.theme.DesignTokens;

import android.annotation.SuppressLint;
import android.os.Bundle;
import android.text.TextUtils;
import android.util.Pair;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;
import androidx.core.view.ViewCompat;
import androidx.recyclerview.widget.GridLayoutManager;
import androidx.recyclerview.widget.ItemTouchHelper;
import androidx.recyclerview.widget.LinearLayoutManager;
import androidx.recyclerview.widget.RecyclerView;

import com.RobinNotBad.BiliClient.R;
import com.RobinNotBad.BiliClient.activity.MenuActivity;
import com.RobinNotBad.BiliClient.activity.base.BaseActivity;
import com.RobinNotBad.BiliClient.activity.base.InstanceActivity;
import com.RobinNotBad.BiliClient.adapter.DragAdapter;
import com.RobinNotBad.BiliClient.ui.widget.WheelMenuView;
import com.RobinNotBad.BiliClient.util.AdaptiveDialog;
import com.RobinNotBad.BiliClient.util.MsgUtil;
import com.RobinNotBad.BiliClient.util.SharedPreferencesUtil;

import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;

public class SortSettingActivity extends BaseActivity {

    final List<String> data = new ArrayList<>();
    final Map<String, String> displayKeyMap = new HashMap<>();
    /** A4：拖动排序时的轮盘实时预览。 */
    private WheelMenuView menuPreview;
    /** 列表引用：预览点击改顺序后刷新 adapter 用。 */
    private RecyclerView recyclerViewRef;

    @SuppressLint("MissingInflatedId")
    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        setContentView(R.layout.activity_sort_preview);

        setPageName("菜单排序");

        //与 MenuActivity.parseSortConf 同一口径：先按用户保存的顺序放已知项，
        //版本升级新增的菜单项（如「短视频」）按默认顺序补在末尾，不再整份打回默认。
        String sortConf = SharedPreferencesUtil.getString(SharedPreferencesUtil.MENU_SORT, "");
        if (!TextUtils.isEmpty(sortConf)) {
            for (String name : sortConf.split(";")) {
                if (TextUtils.isEmpty(name) || !MenuActivity.btnNames.containsKey(name)) continue;
                String displayText = Objects.requireNonNull(MenuActivity.btnNames.get(name)).first;
                if (displayKeyMap.containsKey(displayText)) continue;
                data.add(displayText);
                displayKeyMap.put(displayText, name);
            }
        }
        for (Map.Entry<String, Pair<String, Class<? extends InstanceActivity>>> entry : MenuActivity.btnNames.entrySet()) {
            String key = entry.getKey();
            String displayText = entry.getValue().first;
            if (displayKeyMap.containsKey(displayText)) continue;
            data.add(displayText);
            displayKeyMap.put(displayText, key);
        }

        recyclerViewRef = findViewById(R.id.recyclerView);
        RecyclerView recyclerView = recyclerViewRef;
        recyclerView.setLayoutManager(new LinearLayoutManager(this));
        DragAdapter dragAdapter = new DragAdapter(this, data);
        recyclerView.setAdapter(dragAdapter);

        DragCallBack dragCallBack = new DragCallBack(dragAdapter, data, this::refreshPreview);
        ItemTouchHelper itemTouchHelper = new ItemTouchHelper(dragCallBack);
        itemTouchHelper.attachToRecyclerView(recyclerView);

        //A4：轮盘预览——样式跟随设置，拖动时随数据实时刷新（前 8 项=轮盘第一页）
        menuPreview = findViewById(R.id.menu_preview);
        if (menuPreview != null && MenuActivity.shouldUseQookieWheel(this)) {
            int style = SharedPreferencesUtil.getInt(SharedPreferencesUtil.QOOKIE_MENU_STYLE, 0);
            menuPreview.setStyle(style == 1 ? WheelMenuView.STYLE_FAN : WheelMenuView.STYLE_WHEEL);
            menuPreview.setShowLabels(true);
            menuPreview.setListener(new WheelMenuView.Listener() {
                @Override public void onItemClick(String key) { /* 预览项不跳转 */ }
                @Override public void onCancel() { }
                @Override public void onSlotClick(int index, String key) {
                    showSlotChooser(index);
                }
            });
            menuPreview.setVisibility(android.view.View.VISIBLE);
            refreshPreview();
        } else {
            menuPreview = null;
        }

        //A4：轮盘预览——样式跟随设置，拖动时随数据实时刷新（前 8 项=轮盘第一页）
        menuPreview = findViewById(R.id.menu_preview);
        if (menuPreview != null) {
            int style = SharedPreferencesUtil.getInt(SharedPreferencesUtil.QOOKIE_MENU_STYLE, 0);
            menuPreview.setStyle(style == 1 ? WheelMenuView.STYLE_FAN : WheelMenuView.STYLE_WHEEL);
            menuPreview.setShowLabels(true);
            menuPreview.setListener(new WheelMenuView.Listener() {
                @Override public void onItemClick(String key) { /* 预览项不跳转 */ }
                @Override public void onCancel() { }
                @Override public void onSlotClick(int index, String key) {
                    showSlotChooser(index);
                }
            });
            refreshPreview();
        }

        dragAdapter.setOnItemClickListener(new DragAdapter.OnItemClickListener() {
            @Override
            public void onItemClick(int position) {
            }

            @Override
            public void onItemLongClick(DragAdapter.ViewHolder holder) {
                if (holder.getAdapterPosition() != dragAdapter.getFixedPosition()) {
                    itemTouchHelper.startDrag(holder);
                }
            }
        });

        dragAdapter.registerAdapterDataObserver(new RecyclerView.AdapterDataObserver() {
            @Override
            public void onChanged() {
                save();
                refreshPreview();
            }
        });
    }

    /** A4：把当前排序的前 8 项刷进轮盘预览；纯展示，不参与点击跳转。 */
    private void refreshPreview() {
        if (menuPreview == null) return;
        List<WheelMenuView.WheelItem> items = new ArrayList<>();
        int max = Math.min(data.size(), WheelMenuView.BUTTON_COUNT);
        for (int i = 0; i < max; i++) {
            String display = data.get(i);
            String key = displayKeyMap.get(display);
            if (key == null) continue;
            String full = MenuActivity.btnNames.containsKey(key)
                    ? MenuActivity.btnNames.get(key).first : display;
            items.add(new WheelMenuView.WheelItem(key, MenuActivity.qookieShortLabel(key, full),
                    MenuActivity.menuIconRes(key)));
        }
        menuPreview.setItems(items);
    }

    /**
     * 点击轮盘第 index 个槽位：弹出全部按钮的单选框，选中后把该按钮换到 index 位置，
     * 从而不靠列表拖动也能改顺序。data 里的显示文本即按钮全名，与列表一一对应。
     */
    private void showSlotChooser(final int index) {
        if (index < 0 || index >= data.size()) return;
        final String[] labels = data.toArray(new String[0]);
        new AdaptiveDialog.Builder(this)
                .setTitle("选择第 " + (index + 1) + " 个位置的按钮")
                .setSingleChoiceItems(labels, index, (dialog, which) -> {
                    dialog.dismiss();
                    if (applySlotChoice(data, index, which)) {
                        if (recyclerViewRef != null && recyclerViewRef.getAdapter() != null)
                            recyclerViewRef.getAdapter().notifyDataSetChanged();
                        save();
                        refreshPreview();
                    }
                })
                .setNegativeButton("取消", null)
                .show();
    }

    /**
     * 把 chosenIndex 位置的按钮换到 slotIndex 位置（纯函数，交换两个元素）。
     * 越界或同一位置返回 false，不改动列表。供单测钉死。
     */
    static boolean applySlotChoice(List<String> list, int slotIndex, int chosenIndex) {
        if (list == null || slotIndex < 0 || chosenIndex < 0
                || slotIndex >= list.size() || chosenIndex >= list.size()) return false;
        if (slotIndex == chosenIndex) return false;
        Collections.swap(list, slotIndex, chosenIndex);
        return true;
    }

    /** A4：把当前排序的前 8 项刷进轮盘预览；纯展示，不参与点击跳转。 */
    private void refreshPreview() {
        if (menuPreview == null) return;
        List<WheelMenuView.WheelItem> items = new ArrayList<>();
        int max = Math.min(data.size(), WheelMenuView.BUTTON_COUNT);
        for (int i = 0; i < max; i++) {
            String display = data.get(i);
            String key = displayKeyMap.get(display);
            if (key == null) continue;
            String full = MenuActivity.btnNames.containsKey(key)
                    ? MenuActivity.btnNames.get(key).first : display;
            items.add(new WheelMenuView.WheelItem(key, MenuActivity.qookieShortLabel(key, full),
                    MenuActivity.menuIconRes(key)));
        }
        menuPreview.setItems(items);
    }

    /**
     * 点击轮盘第 index 个槽位：弹出全部按钮的单选框，选中后把该按钮换到 index 位置，
     * 从而不靠列表拖动也能改顺序。data 里的显示文本即按钮全名，与列表一一对应。
     */
    private void showSlotChooser(final int index) {
        if (index < 0 || index >= data.size()) return;
        final String[] labels = data.toArray(new String[0]);
        new AdaptiveDialog.Builder(this)
                .setTitle("选择第 " + (index + 1) + " 个位置的按钮")
                .setSingleChoiceItems(labels, index, (dialog, which) -> {
                    dialog.dismiss();
                    if (applySlotChoice(data, index, which)) {
                        if (recyclerViewRef != null && recyclerViewRef.getAdapter() != null)
                            recyclerViewRef.getAdapter().notifyDataSetChanged();
                        save();
                        refreshPreview();
                    }
                })
                .setNegativeButton("取消", null)
                .show();
    }

    /**
     * 把 chosenIndex 位置的按钮换到 slotIndex 位置（纯函数，交换两个元素）。
     * 越界或同一位置返回 false，不改动列表。供单测钉死。
     */
    static boolean applySlotChoice(List<String> list, int slotIndex, int chosenIndex) {
        if (list == null || slotIndex < 0 || chosenIndex < 0
                || slotIndex >= list.size() || chosenIndex >= list.size()) return false;
        if (slotIndex == chosenIndex) return false;
        Collections.swap(list, slotIndex, chosenIndex);
        return true;
    }

    @Override
    protected void onResume() {
        super.onResume();
        MsgUtil.showMsg("拖动以排序~");
    }

    @Override
    protected void onPause() {
        super.onPause();
        save();
        MsgUtil.showMsg("已保存");
    }

    private void save() {
        StringBuilder sb = new StringBuilder();
        boolean flag = false;
        for (String s : data) {
            if (displayKeyMap.containsKey(s)) {
                if (flag) {
                    sb.append(";");
                } else {
                    flag = true;
                }
                sb.append(displayKeyMap.get(s));
            }
        }
        SharedPreferencesUtil.putString(SharedPreferencesUtil.MENU_SORT, sb.toString());
    }

    static class DragCallBack extends ItemTouchHelper.Callback {

        final DragAdapter mAdapter;
        final List<String> mData;
        final Runnable onPreviewChanged;

        public DragCallBack(DragAdapter adapter, List<String> data, Runnable onPreviewChanged) {
            this.mAdapter = adapter;
            this.mData = data;
            this.onPreviewChanged = onPreviewChanged;
        }

        @Override
        public int getMovementFlags(RecyclerView recyclerView, @NonNull RecyclerView.ViewHolder viewHolder) {
            int dragFlags;
            int swipeFlags = 0;
            RecyclerView.LayoutManager layoutManager = recyclerView.getLayoutManager();
            if (layoutManager instanceof GridLayoutManager) {
                dragFlags = ItemTouchHelper.LEFT | ItemTouchHelper.UP | ItemTouchHelper.RIGHT | ItemTouchHelper.DOWN;
                return makeMovementFlags(dragFlags, swipeFlags);
            } else if (layoutManager instanceof LinearLayoutManager) {
                dragFlags = ItemTouchHelper.UP | ItemTouchHelper.DOWN;
                swipeFlags = ItemTouchHelper.START | ItemTouchHelper.END;
                return makeMovementFlags(dragFlags, swipeFlags);
            } else {
                return 0;
            }
        }

        @Override
        public boolean onMove(@NonNull RecyclerView recyclerView, RecyclerView.ViewHolder viewHolder, RecyclerView.ViewHolder target) {
            // 起始位置
            int fromPosition = viewHolder.getAdapterPosition();
            // 结束位置
            int toPosition = target.getAdapterPosition();
            // 固定位置
            if (fromPosition == mAdapter.getFixedPosition() || toPosition == mAdapter.getFixedPosition()) {
                return false;
            }
            // 根据滑动方向交换数据
            if (fromPosition < toPosition) {
                // 含头不含尾
                for (int index = fromPosition; index < toPosition; index++) {
                    Collections.swap(mData, index, index + 1);
                }
            } else {
                for (int index = fromPosition; index > toPosition; index--) {
                    Collections.swap(mData, index, index - 1);
                }
            }
            // 刷新布局
            mAdapter.notifyItemMoved(fromPosition, toPosition);
            if (onPreviewChanged != null) onPreviewChanged.run(); //A4：拖动时实时刷新预览
            return true;
        }

        @Override
        public void onSwiped(RecyclerView.ViewHolder viewHolder, int direction) {
            int position = viewHolder.getAdapterPosition();
            mData.remove(position);
            mAdapter.notifyItemRemoved(position);
        }

        @Override
        public void onSelectedChanged(@Nullable RecyclerView.ViewHolder viewHolder, int actionState) {
            if (actionState != ItemTouchHelper.ACTION_STATE_IDLE) {
                if (viewHolder != null) {
                    ViewCompat.animate(viewHolder.itemView).setDuration(DesignTokens.duration(200)).scaleX(1.3F).scaleY(1.3F).start();
                }
            }
            super.onSelectedChanged(viewHolder, actionState);
        }

        @Override
        public void clearView(RecyclerView recyclerView, @NonNull RecyclerView.ViewHolder viewHolder) {
            // 恢复显示
            // 这里不能用if判断，因为GridLayoutManager是LinearLayoutManager的子类，改用switch，类型推导有区别
            switch (Objects.requireNonNull(recyclerView.getLayoutManager()).getClass().getSimpleName()) {
                case "GridLayoutManager":
                case "LinearLayoutManager":
                    ViewCompat.animate(viewHolder.itemView).setDuration(DesignTokens.duration(200)).scaleX(1F).scaleY(1F).start();
                    break;
            }
            super.clearView(recyclerView, viewHolder);
        }

        @Override
        public boolean isLongPressDragEnabled() {
            return super.isLongPressDragEnabled();
        }

        @Override
        public boolean isItemViewSwipeEnabled() {
            return super.isItemViewSwipeEnabled();
        }
    }

}
