package com.RobinNotBad.BiliClient.activity.settings;

import android.app.Activity;
import android.app.Dialog;
import android.view.View;
import android.widget.LinearLayout;
import android.widget.TextView;

import com.RobinNotBad.BiliClient.R;
import com.RobinNotBad.BiliClient.util.AdaptiveDialog;
import com.RobinNotBad.BiliClient.util.SettingsHomeOrder;
import com.RobinNotBad.BiliClient.util.SharedPreferencesUtil;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/** Moves the original bound cards, not the settings, their values, listeners or access gates. */
final class SettingsHomeLayoutEditor {
    static final String OPEN_EDITOR = "open_settings_home_editor";
    static final String TITLE = "自定义设置首页";
    private final Activity activity;
    private final LinearLayout container;
    private final Map<String, View> views = new LinkedHashMap<>();
    private final Map<String, List<String>> defaults = new LinkedHashMap<>();
    private final List<Integer> slots = new ArrayList<>();
    private final String original;
    private String applied;
    private Dialog dialog;

    SettingsHomeLayoutEditor(Activity activity, LinearLayout container) {
        this.activity = activity;
        this.container = container;
        String group = null;
        for (int i = 0; i < container.getChildCount(); i++) {
            View row = container.getChildAt(i);
            if (row.getId() == View.NO_ID || row.getId() == R.id.searchSetting
                    || row.getId() == R.id.editSettingsHome) continue;
            String key = row.getResources().getResourceEntryName(row.getId());
            if (row instanceof TextView && key.startsWith("homeGroup")) {
                group = key;
                defaults.put(group, new ArrayList<>());
            } else if (group != null && row.findViewById(R.id.setting_open_name) != null) {
                defaults.get(group).add(key);
            } else continue; // Unknown decorations remain anchored.
            views.put(key, row);
            slots.add(i);
        }
        original = new SettingsHomeOrder(defaults, "").encode();
        applied = original;
        View editor = container.findViewById(R.id.editSettingsHome);
        ((TextView) editor.findViewById(R.id.setting_open_name)).setText(TITLE);
        ((TextView) editor.findViewById(R.id.setting_open_desc)).setText("移动分类和入口，或恢复默认排列");
        editor.setOnClickListener(v -> open());
    }

    private SettingsHomeOrder current() {
        return new SettingsHomeOrder(defaults,
                SharedPreferencesUtil.getString(SharedPreferencesUtil.SETTINGS_HOME_LAYOUT, ""));
    }

    void refresh() {
        SettingsHomeOrder order = current();
        String encoded = order.encode();
        boolean custom = !original.equals(encoded);
        List<View> ordered = new ArrayList<>();
        for (String group : order.groups()) {
            View title = views.get(group);
            ordered.add(title);
            boolean visible = false;
            for (String key : order.items(group)) {
                View card = views.get(key);
                visible |= card.getVisibility() == View.VISIBLE;
                ordered.add(card);
            }
            title.setVisibility(!custom || visible ? View.VISIBLE : View.GONE);
        }
        if (encoded.equals(applied)) return;
        for (View v : ordered) container.removeView(v);
        for (int i = 0; i < ordered.size(); i++) container.addView(ordered.get(i), slots.get(i).intValue());
        applied = encoded;
    }

    void open() {
        if (activity.isFinishing() || activity.isDestroyed()) return;
        if (dialog == null || !dialog.isShowing()) new Session(current()).home();
    }

    void close() {
        Dialog closing = dialog;
        dialog = null;
        if (closing != null) closing.dismiss();
    }

    private String label(String key) {
        View view = views.get(key);
        TextView name = defaults.containsKey(key) ? (TextView) view : view.findViewById(R.id.setting_open_name);
        return name.getText().toString();
    }

    /** Everything stays in the session until Save. Back, outside-tap and Cancel never persist drafts. */
    private final class Session {
        private SettingsHomeOrder draft;
        private final String initial;

        Session(SettingsHomeOrder order) {
            draft = order;
            initial = order.encode();
        }

        private final class Choices {
            private final List<String> names = new ArrayList<>();
            private final List<Runnable> actions = new ArrayList<>();
            void add(String name, Runnable action) { names.add(name); actions.add(action); }
            void show(String title) {
                close();
                dialog = new AdaptiveDialog.Builder(activity).fitWatchActions().setTitle(title)
                        .setItems(names.toArray(new String[0]), (d, n) -> {
                            // A retained row can still deliver its callback after Back,
                            // Cancel, a newer menu, or the Activity has paused.
                            Dialog owned = dialog;
                            if (owned == null || d != owned || !owned.isShowing()
                                    || activity.isFinishing() || activity.isDestroyed()
                                    || n < 0 || n >= actions.size()) return;
                            // Consume the exact current dialog before dismissal and dispatch.
                            dialog = null;
                            owned.dismiss();
                            actions.get(n).run();
                        }).setNegativeButton("取消", null)
                        .setOnDismissListener(d -> {
                            if (dialog == d) dialog = null;
                        }).show();
            }
        }

        private void save(Choices options) {
            if (draft.encode().equals(initial)) return;
            options.add("保存排列", () -> {
                String value = draft.encode();
                if (value.equals(original)) SharedPreferencesUtil.removeValue(SharedPreferencesUtil.SETTINGS_HOME_LAYOUT);
                else SharedPreferencesUtil.putString(SharedPreferencesUtil.SETTINGS_HOME_LAYOUT, value);
                refresh();
            });
        }

        void home() {
            Choices options = new Choices();
            save(options);
            for (String g : draft.groups()) options.add(label(g), () -> group(g));
            options.add("恢复默认排列", () -> {
                draft = new SettingsHomeOrder(defaults, "");
                home(); // Reset is staged and needs the same explicit Save.
            });
            options.show("首页排版 · 选分类");
        }

        private List<String> visible(String group) {
            List<String> list = new ArrayList<>();
            for (String id : draft.items(group)) if (views.get(id).getVisibility() == View.VISIBLE) list.add(id);
            return list;
        }

        private void group(String g) {
            Choices options = new Choices();
            save(options);
            int i = draft.groups().indexOf(g);
            if (i > 0) options.add("分类上移", () -> { draft.shiftGroup(g, -1); home(); });
            if (i + 1 < draft.groups().size()) options.add("分类下移", () -> { draft.shiftGroup(g, 1); home(); });
            for (String id : visible(g)) options.add(label(id), () -> item(g, id));
            options.add("返回分类列表", this::home);
            options.show(label(g));
        }

        private void item(String g, String id) {
            Choices options = new Choices();
            List<String> order = visible(g);
            int i = order.indexOf(id);
            if (i > 0) options.add("入口上移", () -> { draft.swapItems(g, id, order.get(i - 1)); group(g); });
            if (i >= 0 && i + 1 < order.size()) options.add("入口下移", () -> {
                draft.swapItems(g, id, order.get(i + 1)); group(g);
            });
            options.add("移动到其他分类", () -> {
                Choices target = new Choices();
                for (String next : draft.groups()) if (!next.equals(g)) {
                    target.add(label(next), () -> { draft.move(g, id, next); group(next); });
                }
                target.add("返回", () -> item(g, id));
                target.show("移动到分类末尾");
            });
            options.add("返回本分类", () -> group(g));
            options.show(label(id));
        }
    }
}
