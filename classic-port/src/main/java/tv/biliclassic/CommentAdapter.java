package tv.biliclassic;

import android.content.Context;
import android.graphics.Color;
import android.view.View;
import android.view.ViewGroup;
import android.widget.BaseAdapter;
import android.widget.TextView;
import java.util.List;

/** Read-only overlay. The Re detail page remains the owner of account actions. */
public final class CommentAdapter extends BaseAdapter {
    public interface OnUserClickListener { void onUserClick(long mid, String name); }
    private List<CommentFragment.CommentItem> items;
    private OnUserClickListener listener;
    public CommentAdapter(Context context, List<CommentFragment.CommentItem> items, long aid, Object unused) {
        this.items = items;
    }
    public void updateData(List<CommentFragment.CommentItem> data) { items = data; notifyDataSetChanged(); }
    public void setOnUserClickListener(OnUserClickListener listener) { this.listener = listener; }
    @Override public int getCount() { return items.size(); }
    @Override public CommentFragment.CommentItem getItem(int index) { return items.get(index); }
    @Override public long getItemId(int index) { return getItem(index).rpid; }
    @Override public View getView(int index, View row, ViewGroup parent) {
        TextView label = row instanceof TextView ? (TextView)row : new TextView(parent.getContext());
        CommentFragment.CommentItem item = getItem(index);
        label.setTextColor(Color.WHITE);
        label.setPadding(12, 8, 12, 8);
        label.setText(item.userName + "\n" + item.message);
        label.setOnClickListener(v -> { if (listener != null) listener.onUserClick(item.mid, item.userName); });
        return label;
    }
}
