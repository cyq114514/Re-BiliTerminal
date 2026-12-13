package com.RobinNotBad.BiliClient.activity.settings;

import android.content.SharedPreferences;
import android.content.res.Resources;
import android.os.Bundle;
import android.view.LayoutInflater;
import android.view.ViewGroup;

import androidx.annotation.NonNull;
import androidx.recyclerview.widget.RecyclerView;

import com.RobinNotBad.BiliClient.R;
import com.RobinNotBad.BiliClient.activity.article.OpusInfoActivity;
import com.RobinNotBad.BiliClient.activity.base.RefreshListActivity;
import com.RobinNotBad.BiliClient.activity.dynamic.DynamicInfoActivity;
import com.RobinNotBad.BiliClient.activity.user.info.UserInfoActivity;
import com.RobinNotBad.BiliClient.activity.video.info.VideoInfoActivity;
import com.RobinNotBad.BiliClient.adapter.SettingsAdapter;
import com.RobinNotBad.BiliClient.helper.TutorialHelper;
import com.RobinNotBad.BiliClient.helper.TutorialProgress;
import com.RobinNotBad.BiliClient.model.SettingSection;
import com.RobinNotBad.BiliClient.model.Tutorial;
import com.RobinNotBad.BiliClient.ui.theme.ThemeApplier;
import com.RobinNotBad.BiliClient.util.AdaptiveDialog;
import com.RobinNotBad.BiliClient.util.SharedPreferencesUtil;

import java.util.ArrayList;
import java.util.List;

/** Offline management of the existing XML guides and in-page first-use swipe hints. */
public class TutorialManagerActivity extends RefreshListActivity {
    // Same grouping as the current page callers. Dynamic listing and detail share one saved tag.
    private static final int[][] GUIDES = {
            {0, R.array.tutorial_recommend},
            {1, R.array.tutorial_video},
            {2, R.array.tutorial_space},
            {3, R.array.tutorial_update_install},
            {4, R.array.tutorial_search},
            {5, R.array.tutorial_message},
            {6, R.array.tutorial_dynamic, R.array.tutorial_dynamic_info},
            {8, R.array.tutorial_article}
    };
    private static final Class<?>[] HINT_PAGES = {
            VideoInfoActivity.class, UserInfoActivity.class, DynamicInfoActivity.class, OpusInfoActivity.class
    };
    private static final String[] HINT_TITLES = {
            "视频详情 · 左右翻页提示", "用户主页 · 左右翻页提示",
            "动态详情 · 左右翻页提示", "专栏详情 · 左右翻页提示"
    };
    private static final String[] GUIDE_TITLES = {
            "推荐", "视频详情", "用户主页", "安装更新", "搜索", "消息", "动态", "", "专栏"
    };

    private final List<Guide> guides = new ArrayList<>();
    private final List<Row> rows = new ArrayList<>();
    private RecyclerView.Adapter<SettingsAdapter.OpenHolder> rowAdapter;

    private static final class Guide {
        final String name;
        final String key;
        final List<Integer> chapters = new ArrayList<>();
        final List<String> titles = new ArrayList<>();
        int version;

        Guide(String name, String tag) {
            this.name = name;
            this.key = TutorialProgress.guideKey(tag);
        }
    }

    private static final class Row {
        final String label;
        final String description;
        final Runnable action;

        Row(String label, String description, Runnable action) {
            this.label = label;
            this.description = description;
            this.action = action;
        }
    }

    @Override
    protected void onCreate(Bundle state) {
        super.onCreate(state);
        setPageName(getString(R.string.pagename_tutorial_manager));
        Resources resources = getResources();
        String[] tags = resources.getStringArray(R.array.tutorial_list);
        for (int[] entry : GUIDES) {
            int tag = entry[0];
            Guide guide = new Guide(GUIDE_TITLES[tag], tags[tag]);
            for (int i = 1; i < entry.length; i++) {
                String[] names = resources.getStringArray(entry[i]);
                for (String name : names) {
                    int xml = resources.getIdentifier(name, null, getPackageName());
                    if (xml == 0) continue;
                    Tutorial tutorial = TutorialHelper.loadTutorial(resources.getXml(xml));
                    if (tutorial == null || tutorial.name == null) continue;
                    guide.chapters.add(xml);
                    guide.titles.add(tutorial.name);
                }
                guide.version = Math.max(guide.version, names.length);
            }
            if (!guide.chapters.isEmpty()) guides.add(guide);
        }
        rowAdapter = new RecyclerView.Adapter<SettingsAdapter.OpenHolder>() {
            @NonNull
            @Override
            public SettingsAdapter.OpenHolder onCreateViewHolder(@NonNull ViewGroup parent, int viewType) {
                return new SettingsAdapter.OpenHolder(LayoutInflater.from(parent.getContext())
                        .inflate(R.layout.cell_setting_open, parent, false));
            }

            @Override
            public void onBindViewHolder(@NonNull SettingsAdapter.OpenHolder holder, int position) {
                Row row = rows.get(position);
                holder.bind(new SettingSection("open", row.label, "", row.description, ""));
                holder.itemView.setOnClickListener(view -> row.action.run());
                ThemeApplier.apply(holder.itemView);
            }

            @Override
            public int getItemCount() {
                return rows.size();
            }
        };
        setAdapter(rowAdapter);
        render();
        setRefreshing(false);
    }

    @Override
    protected void onResume() {
        super.onResume();
        if (rowAdapter != null) render();
    }

    private void render() {
        rows.clear();
        rows.add(new Row("全部标为已阅", "包括教程和左右翻页提示",
                () -> confirm("全部标为已阅", this::markEverything)));
        rows.add(new Row("清除教程进度", "进入对应页面时可再次看到教程，不影响其他设置",
                () -> confirm("清除教程进度", this::resetGuides)));
        rows.add(new Row("重置全部翻页提示", "下次进入对应页面时再次显示提示",
                () -> confirm("重置全部翻页提示", this::resetHints)));
        for (Guide guide : guides) {
            int saved = SharedPreferencesUtil.getInt(guide.key, -1);
            String status = saved >= guide.version ? "已阅" : (saved > 0 ? "有更新" : "未阅");
            rows.add(new Row(guide.name + "教程", status, () -> showGuideActions(guide)));
        }
        for (int i = 0; i < HINT_PAGES.length; i++) {
            String key = TutorialProgress.hintKey(HINT_PAGES[i].getSimpleName());
            boolean pending = SharedPreferencesUtil.getBoolean(key, true);
            String title = HINT_TITLES[i];
            rows.add(new Row(title, pending ? "下次显示" : "已看过", () ->
                    new AdaptiveDialog.Builder(this).setTitle(title)
                            .setItems(new String[]{"标为已阅", "下次再提示"}, (dialog, choice) -> {
                                SharedPreferencesUtil.putBoolean(key, choice != 0);
                                render();
                            }).show()));
        }
        rowAdapter.notifyDataSetChanged();
    }

    private void showGuideActions(Guide guide) {
        List<String> actions = new ArrayList<>(guide.titles);
        actions.add("标为已阅");
        actions.add("清除此教程进度");
        new AdaptiveDialog.Builder(this).setTitle(guide.name + "教程")
                .setItems(actions.toArray(new String[0]), (dialog, choice) -> {
                    if (choice < guide.chapters.size()) {
                        // Replay is intentionally read-only: revisiting an older chapter must not
                        // change the existing group's completion state.
                        TutorialHelper.launch(this, guide.chapters.get(choice), null, -1);
                    } else if (choice == guide.chapters.size()) {
                        int previous = SharedPreferencesUtil.getInt(guide.key, -1);
                        SharedPreferencesUtil.putInt(guide.key,
                                TutorialProgress.acknowledgedVersion(previous, guide.version));
                        render();
                    } else {
                        confirm("清除此教程进度", () -> {
                            SharedPreferencesUtil.removeValue(guide.key);
                            render();
                        });
                    }
                }).show();
    }

    private void confirm(String title, Runnable action) {
        new AdaptiveDialog.Builder(this).setTitle(title)
                .setPositiveButton("确定", (dialog, which) -> action.run())
                .setNegativeButton("取消", null)
                .show();
    }

    private void markEverything() {
        SharedPreferences.Editor editor = SharedPreferencesUtil.getSharedPreferences().edit();
        for (Guide guide : guides) {
            int previous = SharedPreferencesUtil.getInt(guide.key, -1);
            editor.putInt(guide.key, TutorialProgress.acknowledgedVersion(previous, guide.version));
        }
        for (Class<?> page : HINT_PAGES) editor.putBoolean(TutorialProgress.hintKey(page.getSimpleName()), false);
        editor.apply();
        render();
    }

    private void resetGuides() {
        SharedPreferences.Editor editor = SharedPreferencesUtil.getSharedPreferences().edit();
        for (Guide guide : guides) editor.remove(guide.key);
        editor.apply();
        render();
    }

    private void resetHints() {
        SharedPreferences.Editor editor = SharedPreferencesUtil.getSharedPreferences().edit();
        for (Class<?> page : HINT_PAGES) editor.remove(TutorialProgress.hintKey(page.getSimpleName()));
        editor.apply();
        render();
    }
}
