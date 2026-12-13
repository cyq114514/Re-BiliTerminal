package com.RobinNotBad.BiliClient.activity.settings;

import android.os.Bundle;
import android.view.ViewGroup;
import android.widget.TextView;

import androidx.annotation.NonNull;
import androidx.recyclerview.widget.LinearLayoutManager;
import androidx.recyclerview.widget.RecyclerView;

import com.RobinNotBad.BiliClient.R;
import com.RobinNotBad.BiliClient.activity.base.BaseActivity;
import com.RobinNotBad.BiliClient.activity.user.MySpaceSections;
import com.RobinNotBad.BiliClient.util.AdaptiveDialog;
import com.RobinNotBad.BiliClient.util.SharedPreferencesUtil;
import com.google.android.material.button.MaterialButton;

import java.util.ArrayList;
import java.util.List;

public final class MySpaceSectionsActivity extends BaseActivity {
    private static final String PRIMARY = "__primary";
    private static final String MORE = "__more";
    private static final String RESET = "__reset";
    private final List<String> rows = new ArrayList<>();
    private MySpaceSections sections;
    private SectionsAdapter adapter;

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        setContentView(R.layout.activity_simple_list);
        setPageName(getString(R.string.myspace_customize_entries));
        RecyclerView list = findViewById(R.id.recyclerView);
        list.setLayoutManager(new LinearLayoutManager(this));
        list.setItemAnimator(null);
        adapter = new SectionsAdapter();
        list.setAdapter(adapter);
        allowRoundEdgeScroll(list);
        sections = MySpaceSections.decode(SharedPreferencesUtil.getString(MySpaceSections.PREF, ""));
        renderSections();
    }

    private void renderSections() {
        rows.clear();
        rows.add(PRIMARY);
        rows.addAll(sections.primary);
        rows.add(MORE);
        rows.addAll(sections.more);
        rows.add(RESET);
        adapter.notifyDataSetChanged();
    }

    private void saveSections() {
        SharedPreferencesUtil.putString(MySpaceSections.PREF, sections.encode());
        renderSections();
    }

    private void chooseAction(String key) {
        if (RESET.equals(key)) {
            new AdaptiveDialog.Builder(this)
                    .setTitle(R.string.myspace_entries_reset)
                    .setPositiveButton("恢复", (dialog, which) -> {
                        sections = MySpaceSections.decode("");
                        saveSections();
                    })
                    .setNegativeButton("取消", null)
                    .show();
            return;
        }
        boolean isMore = sections.more.contains(key);
        List<String> group = isMore ? sections.more : sections.primary;
        int index = group.indexOf(key);
        List<String> labels = new ArrayList<>();
        List<Runnable> actions = new ArrayList<>();
        if (index > 0) {
            labels.add(getString(R.string.myspace_entry_up));
            actions.add(() -> sections.shift(key, -1));
        }
        if (index + 1 < group.size()) {
            labels.add(getString(R.string.myspace_entry_down));
            actions.add(() -> sections.shift(key, 1));
        }
        labels.add(getString(isMore ? R.string.myspace_entry_to_primary : R.string.myspace_entry_to_more));
        actions.add(() -> sections.move(key, !isMore));
        new AdaptiveDialog.Builder(this)
                .setTitle(MySpaceSections.label(key))
                .setItems(labels.toArray(new String[0]), (dialog, which) -> {
                    actions.get(which).run();
                    saveSections();
                })
                .setNegativeButton("取消", null)
                .show();
    }

    private final class SectionsAdapter extends RecyclerView.Adapter<SectionsHolder> {
        @Override public int getItemCount() {
            return rows.size();
        }

        @Override public int getItemViewType(int position) {
            return rows.get(position).equals(PRIMARY) || rows.get(position).equals(MORE) ? 0 : 1;
        }

        @NonNull
        @Override
        public SectionsHolder onCreateViewHolder(@NonNull ViewGroup parent, int type) {
            TextView row = type == 0 ? new TextView(parent.getContext()) : new MaterialButton(parent.getContext());
            int pad = (int) (8 * getResources().getDisplayMetrics().density + 0.5f);
            row.setLayoutParams(new RecyclerView.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT,
                    ViewGroup.LayoutParams.WRAP_CONTENT));
            if (type == 0) {
                row.setPadding(pad, pad, pad, pad);
                row.setTextSize(13f);
            }
            return new SectionsHolder(row);
        }

        @Override
        public void onBindViewHolder(@NonNull SectionsHolder holder, int position) {
            String key = rows.get(position);
            if (PRIMARY.equals(key) || MORE.equals(key)) {
                holder.label.setText(PRIMARY.equals(key) ? R.string.myspace_entries_primary : R.string.myspace_entries_more);
            } else {
                holder.label.setText(RESET.equals(key) ? getString(R.string.myspace_entries_reset)
                        : MySpaceSections.label(key));
                holder.label.setOnClickListener(v -> chooseAction(key));
            }
        }
    }

    private static final class SectionsHolder extends RecyclerView.ViewHolder {
        final TextView label;

        SectionsHolder(TextView label) {
            super(label);
            this.label = label;
        }
    }
}
