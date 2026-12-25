package com.RobinNotBad.BiliClient.activity.settings;

import android.os.Bundle;
import android.util.DisplayMetrics;
import android.view.MotionEvent;
import android.view.LayoutInflater;
import android.view.View;
import android.view.ViewGroup;
import android.widget.TextView;

import androidx.annotation.NonNull;
import androidx.recyclerview.widget.ItemTouchHelper;
import androidx.recyclerview.widget.LinearLayoutManager;
import androidx.recyclerview.widget.RecyclerView;

import com.RobinNotBad.BiliClient.R;
import com.RobinNotBad.BiliClient.activity.base.BaseActivity;
import com.RobinNotBad.BiliClient.ui.theme.DesignTokens;
import com.RobinNotBad.BiliClient.util.MsgUtil;
import com.RobinNotBad.BiliClient.util.PlayerMoreOrder;
import com.RobinNotBad.BiliClient.util.ScreenProfile;
import com.RobinNotBad.BiliClient.util.SharedPreferencesUtil;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;

/** Round playback More order. Use the existing drag row design, but store action IDs. */
public abstract class PlayerMoreSortActivity extends BaseActivity {
    private List<String> data;
    private List<String> saved;
    private RecyclerView list;
    private Rows rows;
    private boolean closing;
    private RecyclerView.ViewHolder dragHolder;
    private boolean dragReleased, dragCancelled;

    protected abstract PlayerMoreOrder.Target target();

    @Override protected void onCreate(Bundle state) {
        super.onCreate(state);
        setContentView(R.layout.activity_simple_list);
        setPageName("圆屏更多排序");
        data = PlayerMoreOrder.ids(target(), PlayerMoreOrder.stored(target()));
        saved = new ArrayList<>(data);
        list = findViewById(R.id.recyclerView);
        list.setLayoutManager(new LinearLayoutManager(this));
        rows = new Rows();
        list.setAdapter(rows);
        new ItemTouchHelper(new ItemTouchHelper.Callback() {
            @Override public int getMovementFlags(@NonNull RecyclerView recycler,
                                                  @NonNull RecyclerView.ViewHolder holder) {
                return makeMovementFlags(ItemTouchHelper.UP | ItemTouchHelper.DOWN, 0);
            }

            @Override public boolean onMove(@NonNull RecyclerView recycler,
                    @NonNull RecyclerView.ViewHolder from, @NonNull RecyclerView.ViewHolder to) {
                int a = from.getAdapterPosition(), b = to.getAdapterPosition();
                if (closing || dragCancelled || from != dragHolder || a < 0 || b < 0 || a >= data.size() || b >= data.size()) return false;
                if (a < b) for (int i = a; i < b; i++) Collections.swap(data, i, i + 1);
                else for (int i = a; i > b; i--) Collections.swap(data, i, i - 1);
                rows.notifyItemMoved(a, b);
                return true;
            }

            @Override public void onSwiped(@NonNull RecyclerView.ViewHolder holder, int direction) { }

            @Override public void onSelectedChanged(RecyclerView.ViewHolder holder, int actionState) {
                super.onSelectedChanged(holder, actionState);
                if (holder != null && actionState == ItemTouchHelper.ACTION_STATE_DRAG) {
                    if (dragHolder != holder) {
                        finishDrag();
                        dragHolder = holder;
                        dragReleased = false;
                        dragCancelled = false;
                    }
                    holder.itemView.animate().scaleX(1.05f).scaleY(1.05f)
                            .setDuration(DesignTokens.duration(200)).start();
                }
            }

            @Override public void clearView(@NonNull RecyclerView recycler,
                                            @NonNull RecyclerView.ViewHolder holder) {
                super.clearView(recycler, holder);
                restoreScale(holder.itemView);
                if (holder == dragHolder && (dragReleased || dragCancelled || closing)) finishDrag();
            }
        }).attachToRecyclerView(list);
    }

    @Override protected void onResume() {
        super.onResume();
        closing = false;
        // A new or retained sorting page must respect settings restored elsewhere.
        List<String> current = PlayerMoreOrder.ids(target(), PlayerMoreOrder.stored(target()));
        if (!current.equals(data)) {
            data = current;
            saved = new ArrayList<>(current);
            rows.notifyDataSetChanged();
        }
    }

    @Override protected void onPause() {
        // A real UP may precede ItemTouchHelper's settling animation. Save only that completed
        // edit; an interrupted gesture is rolled back and never persists a partial drag.
        finishDrag();
        closing = true;
        super.onPause();
    }

    @Override public boolean dispatchTouchEvent(MotionEvent event) {
        if (event.getActionMasked() == MotionEvent.ACTION_DOWN && dragHolder != null) {
            // A fresh gesture cannot inherit a previous UP while the item is settling.
            if (!dragReleased) dragCancelled = true;
            finishDrag();
        }
        if (dragHolder != null) {
            switch (event.getActionMasked()) {
                case MotionEvent.ACTION_UP:
                    dragReleased = !dragCancelled && event.getPointerCount() == 1;
                    break;
                case MotionEvent.ACTION_CANCEL:
                case MotionEvent.ACTION_POINTER_DOWN:
                case MotionEvent.ACTION_POINTER_UP:
                    dragCancelled = true;
                    dragReleased = false;
                    break;
                default: break;
            }
        }
        return super.dispatchTouchEvent(event);
    }

    @Override public void onWindowFocusChanged(boolean focused) {
        super.onWindowFocusChanged(focused);
        if (!focused && dragHolder != null) {
            if (!dragReleased) dragCancelled = true;
            finishDrag();
        }
    }

    private void finishDrag() {
        if (dragHolder == null) return;
        restoreScale(dragHolder.itemView);
        dragHolder = null;
        if (data.equals(saved)) return;
        if (!closing && dragReleased && !dragCancelled) {
            SharedPreferencesUtil.putString(target().key, PlayerMoreOrder.serialize(data));
            saved = new ArrayList<>(data);
            MsgUtil.showMsg("已保存");
        } else {
            data = new ArrayList<>(saved);
            // A clearView can be delivered during RecyclerView layout.
            if (list.isComputingLayout()) list.post(() -> rows.notifyDataSetChanged());
            else rows.notifyDataSetChanged();
        }
    }

    private static void restoreScale(View view) {
        view.animate().cancel();
        view.setScaleX(1f);
        view.setScaleY(1f);
    }

    /**
     * The inherited Material minimum adds a full 48 scaled dp to every drag row.
     * On a very small effective round viewport at large UI scale, consecutive
     * labels can then only both fit inside the circular chord at a near-exact
     * scroll offset. Compact only this new page's vertical whitespace.
     */
    private void fitCompactRoundRow(TextView text) {
        ScreenProfile.Profile profile = ScreenProfile.current(this);
        float scale = SharedPreferencesUtil.getFloat("dpi", 1f);
        float sideDp = Math.min(profile.widthPx, profile.heightPx) / profile.density;
        if (!profile.roundUi || !(scale >= 1.5f) || !(sideDp > 0f && sideDp <= 128f)) return;

        float physicalDensity = profile.density / scale;
        try {
            DisplayMetrics physical = new DisplayMetrics();
            getWindowManager().getDefaultDisplay().getRealMetrics(physical);
            if (physical.density > 0f) physicalDensity = physical.density;
        } catch (RuntimeException ignored) {
            // Fitted resources divided by the selected UI scale are the fallback.
        }
        int touchFloor = Math.round(48f * physicalDensity);
        float compactDp = Math.max(36f, Math.min(42f, sideDp * .375f));
        // Keep the existing padding, 14sp label, and wrap_content. A larger
        // system font or a wrapped label still grows to its natural height.
        android.graphics.Paint.FontMetricsInt font = text.getPaint().getFontMetricsInt();
        int textFloor = font.bottom - font.top + text.getPaddingTop() + text.getPaddingBottom();
        int minimum = Math.max(Math.max(touchFloor, textFloor), profile.dp(compactDp));
        text.setMinimumHeight(minimum);
        text.setMinHeight(minimum);
    }

    private final class Rows extends RecyclerView.Adapter<Rows.Holder> {
        @NonNull @Override public Holder onCreateViewHolder(@NonNull ViewGroup parent, int type) {
            Holder holder = new Holder(LayoutInflater.from(parent.getContext()).inflate(R.layout.item_drag_grid, parent, false));
            fitCompactRoundRow(holder.text);
            return holder;
        }
        @Override public void onBindViewHolder(@NonNull Holder holder, int position) {
            holder.text.setText(target().label(data.get(position)));
        }
        @Override public void onViewRecycled(@NonNull Holder holder) {
            restoreScale(holder.itemView);
            super.onViewRecycled(holder);
        }
        @Override public int getItemCount() { return data.size(); }

        final class Holder extends RecyclerView.ViewHolder {
            final TextView text;
            Holder(View root) { super(root); text = root.findViewById(R.id.item); }
        }
    }
}
