package com.RobinNotBad.BiliClient.activity.settings;

import android.annotation.SuppressLint;
import android.content.Intent;
import android.os.Bundle;
import android.view.View;
import android.widget.LinearLayout;
import android.widget.TextView;

import com.RobinNotBad.BiliClient.R;
import com.RobinNotBad.BiliClient.activity.MenuActivity;
import com.RobinNotBad.BiliClient.activity.base.BaseActivity;
import com.RobinNotBad.BiliClient.ui.theme.ThemeApplier;
import com.RobinNotBad.BiliClient.util.AdaptiveDialog;
import com.RobinNotBad.BiliClient.util.MenuVisibility;
import com.RobinNotBad.BiliClient.util.SharedPreferencesUtil;
import com.google.android.material.switchmaterial.SwitchMaterial;

import java.util.ArrayList;
import java.util.LinkedHashSet;

public class SettingMenuActivity extends BaseActivity {
    private LinearLayout enabledItems;
    private LinearLayout disabledItems;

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
            renderSections();
            View scroll = findViewById(R.id.setting_scroll);
            scroll.requestFocus();
        });
    }

    @Override
    protected void onResume() {
        super.onResume();
        if (enabledItems != null) renderSections(); // Changes made in the order editor.
    }

    private void chooseStartupPage() {
        ArrayList<Integer> values = new ArrayList<>();
        ArrayList<String> labels = new ArrayList<>();
        values.add(0);
        labels.add(getString(R.string.menu_sections_startup_follow_order));
        int index = 1;
        for (String key : MenuActivity.btnNames.keySet()) {
            if (MenuVisibility.enabled(key)) {
                values.add(index);
                labels.add(MenuActivity.btnNames.get(key).first);
            }
            index++;
        }
        values.add(index); // Stable last choice shared with SplashActivity and SettingPrefActivity.
        labels.add(getString(R.string.menu_sections_startup_menu));
        int selected = SharedPreferencesUtil.getInt(SharedPreferencesUtil.LAUNCH_PAGE, 0);
        new AdaptiveDialog.Builder(this)
                .setTitle(R.string.menu_sections_startup)
                .setSingleChoiceItems(labels.toArray(new String[0]), values.indexOf(selected), (dialog, which) -> {
                    SharedPreferencesUtil.putInt(SharedPreferencesUtil.LAUNCH_PAGE, values.get(which));
                    dialog.dismiss();
                })
                .setNegativeButton("取消", null)
                .show();
    }

    private int indexForKey(String target) {
        int index = 1;
        for (String key : MenuActivity.btnNames.keySet()) {
            if (key.equals(target)) return index;
            index++;
        }
        return -1;
    }

    private void renderSections() {
        enabledItems.removeAllViews();
        disabledItems.removeAllViews();
        LinkedHashSet<String> ordered = new LinkedHashSet<>();
        for (String key : SharedPreferencesUtil.getString(SharedPreferencesUtil.MENU_SORT, "").split(";"))
            if (MenuActivity.btnNames.containsKey(key)) ordered.add(key);
        ordered.addAll(MenuActivity.btnNames.keySet());
        for (String key : ordered) {
            String label = MenuActivity.btnNames.get(key).first;
            boolean checked = MenuVisibility.enabled(key);
            SwitchMaterial toggle = new SwitchMaterial(this);
            int minHeight = Math.round(38 * getResources().getDisplayMetrics().density);
            toggle.setMinHeight(minHeight);
            toggle.setText(MenuVisibility.fixed(key) ? getString(R.string.menu_sections_fixed, label) : label);
            toggle.setEnabled(!MenuVisibility.fixed(key));
            toggle.setChecked(checked);
            (checked ? enabledItems : disabledItems).addView(toggle,
                    new LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT,
                            LinearLayout.LayoutParams.WRAP_CONTENT));
            ThemeApplier.apply(toggle);
            toggle.setOnCheckedChangeListener((button, isChecked) -> {
                MenuVisibility.setEnabled(key, isChecked);
                if (!isChecked && SharedPreferencesUtil.getInt(SharedPreferencesUtil.LAUNCH_PAGE, 0)
                        == indexForKey(key)) {
                    SharedPreferencesUtil.putInt(SharedPreferencesUtil.LAUNCH_PAGE, indexForKey("recommend"));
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
