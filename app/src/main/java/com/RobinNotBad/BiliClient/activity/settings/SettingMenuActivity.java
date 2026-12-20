package com.RobinNotBad.BiliClient.activity.settings;

import android.annotation.SuppressLint;
import android.content.Context;
import android.content.Intent;
import android.os.Bundle;
import android.view.View;
import android.widget.LinearLayout;
import android.widget.TextView;

import com.RobinNotBad.BiliClient.R;
import com.RobinNotBad.BiliClient.activity.MenuActivity;
import com.RobinNotBad.BiliClient.activity.base.BaseActivity;
import com.RobinNotBad.BiliClient.ui.theme.ThemeApplier;
import com.RobinNotBad.BiliClient.ui.theme.UiAlpha;
import com.RobinNotBad.BiliClient.util.AdaptiveDialog;
import com.RobinNotBad.BiliClient.util.MenuVisibility;
import com.RobinNotBad.BiliClient.util.SharedPreferencesUtil;
import com.google.android.material.switchmaterial.SwitchMaterial;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

public class SettingMenuActivity extends BaseActivity {
    private LinearLayout enabledItems;
    private LinearLayout disabledItems;
    private final Map<String, SwitchMaterial> toggles = new HashMap<>();

    @SuppressLint("InflateParams")
    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        asyncInflate(R.layout.activity_setting_menu, (layoutView, resId) -> {
            enabledItems = findViewById(R.id.menu_enabled_items);
            disabledItems = findViewById(R.id.menu_disabled_items);
            SwitchMaterial showHidden = findViewById(R.id.menu_show_hidden);
            showHidden.setChecked(SharedPreferencesUtil.getBoolean(MenuVisibility.KEY_SHOW_MORE, false));
            showHidden.setOnCheckedChangeListener((button, checked) ->
                    SharedPreferencesUtil.putBoolean(MenuVisibility.KEY_SHOW_MORE, checked));
            findViewById(R.id.sort).setOnClickListener(v ->
                    startActivity(new Intent(this, SortSettingActivity.class)));

            findViewById(R.id.menu_pick_startup).setOnClickListener(v -> chooseStartupPage());
            applyRoundSectionsPadding((View) enabledItems.getParent());
            renderSections();
            View scroll = findViewById(R.id.setting_scroll);
            scroll.requestFocus();
        });
    }

    private void applyRoundSectionsPadding(View sections) {
        if (!getScreenProfile().roundUi) return;
        // Only this scrolling settings column uses the central round safe width. Keep the
        // window/background, global margin preference and square menu exactly as before.
        View content = findViewById(android.R.id.content);
        int parentLeft = content != null ? content.getPaddingLeft() : 0;
        int parentRight = content != null ? content.getPaddingRight() : 0;
        int inset = getScreenProfile().contentInsetH;
        sections.setPadding(Math.max(sections.getPaddingLeft(), inset - parentLeft),
                sections.getPaddingTop(), Math.max(sections.getPaddingRight(), inset - parentRight),
                sections.getPaddingBottom());
    }

    @Override
    protected void onResume() {
        super.onResume();
        if (enabledItems != null) renderSections(); // Changes made in the order editor.
    }

    static final class StartupOptions {
        final ArrayList<Integer> values = new ArrayList<>();
        final ArrayList<String> labels = new ArrayList<>();

        int[] ids() {
            int[] result = new int[values.size()];
            for (int i = 0; i < result.length; i++) result[i] = values.get(i);
            return result;
        }

        void add(String key, String label) {
            values.add(MenuVisibility.launchId(key));
            labels.add(label);
        }
    }

    static StartupOptions startupOptions(Context context) {
        StartupOptions options = new StartupOptions();
        boolean signedIn = SharedPreferencesUtil.getLong(SharedPreferencesUtil.mid, 0) != 0;
        options.add(MenuVisibility.LAUNCH_FOLLOW_ORDER, context.getString(R.string.menu_sections_startup_follow_order));
        for (String key : MenuVisibility.launchKeys()) {
            if (MenuActivity.btnNames.containsKey(key) && MenuVisibility.selectable(key, signedIn))
                options.add(key, MenuActivity.btnNames.get(key).first);
        }
        options.add(MenuVisibility.LAUNCH_MENU, context.getString(R.string.menu_sections_startup_menu));
        return options;
    }

    private void chooseStartupPage() {
        StartupOptions options = startupOptions(this);
        int selected = SharedPreferencesUtil.getInt(SharedPreferencesUtil.LAUNCH_PAGE, 0);
        int checkedPosition = options.values.indexOf(selected);
        if (checkedPosition < 0)
            checkedPosition = options.values.indexOf(MenuVisibility.launchId("recommend"));
        new AdaptiveDialog.Builder(this)
                .setTitle(R.string.menu_sections_startup)
                .setSingleChoiceItems(options.labels.toArray(new String[0]), checkedPosition, (dialog, which) -> {
                    SharedPreferencesUtil.putInt(SharedPreferencesUtil.LAUNCH_PAGE, options.values.get(which));
                    dialog.dismiss();
                })
                .setNegativeButton("取消", null)
                .show();
    }

    // 排序或移动分区时保留控件，避免每次点击重新构造所有 Material 开关。
    private SwitchMaterial menuToggle(String key) {
        SwitchMaterial toggle = toggles.get(key);
        if (toggle == null) {
            toggle = new SwitchMaterial(this);
            toggle.setMinHeight(Math.round(44 * getResources().getDisplayMetrics().density));
            toggle.setSingleLine(false);
            toggles.put(key, toggle);
        }
        return toggle;
    }

    private void renderSections() {
        enabledItems.removeAllViews();
        disabledItems.removeAllViews();
        List<String> ordered = MenuVisibility.sortedKeys(
                SharedPreferencesUtil.getString(SharedPreferencesUtil.MENU_SORT, ""),
                MenuActivity.btnNames.keySet());
        for (String key : ordered) {
            String label = MenuActivity.btnNames.get(key).first;
            boolean checked = MenuVisibility.enabled(key);
            SwitchMaterial toggle = menuToggle(key);
            toggle.setOnCheckedChangeListener(null);
            toggle.setText(MenuVisibility.fixed(key) ? getString(R.string.menu_sections_fixed, label) : label);
            toggle.setEnabled(!MenuVisibility.fixed(key));
            toggle.setChecked(checked);
            (checked ? enabledItems : disabledItems).addView(toggle,
                    new LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT,
                            LinearLayout.LayoutParams.WRAP_CONTENT));
            ThemeApplier.apply(toggle);
            UiAlpha.apply(toggle); // Rows are rebuilt after a setting changes, outside the initial apply pass.
            toggle.setOnCheckedChangeListener((button, isChecked) -> {
                MenuVisibility.setEnabled(key, isChecked);
                if (!isChecked && SharedPreferencesUtil.getInt(SharedPreferencesUtil.LAUNCH_PAGE, 0)
                        == MenuVisibility.launchId(key)) {
                    SharedPreferencesUtil.putInt(SharedPreferencesUtil.LAUNCH_PAGE, MenuVisibility.launchId("recommend"));
                }
                // Reparent the live switch on the next turn so its clicked event reaches TalkBack first.
                toggle.post(this::renderSections);
            });
        }
        if (disabledItems.getChildCount() == 0) {
            TextView empty = new TextView(this);
            empty.setText(R.string.menu_sections_no_disabled);
            disabledItems.addView(empty);
        }
    }
}
