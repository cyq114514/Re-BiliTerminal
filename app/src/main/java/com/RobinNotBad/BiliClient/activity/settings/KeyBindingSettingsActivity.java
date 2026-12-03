package com.RobinNotBad.BiliClient.activity.settings;

import android.os.Bundle;
import android.view.ViewGroup;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;

import com.RobinNotBad.BiliClient.activity.base.BaseActivity;
import com.RobinNotBad.BiliClient.ui.theme.ThemeApplier;
import com.RobinNotBad.BiliClient.util.AdaptiveDialog;
import com.RobinNotBad.BiliClient.util.KeyActionBinder;
import com.RobinNotBad.BiliClient.util.MsgUtil;
import com.RobinNotBad.BiliClient.util.SharedPreferencesUtil;
import com.google.android.material.switchmaterial.SwitchMaterial;

/**
 * 联动按键设置（1.4.5 #15）：把实体按键映射成应用内动作，并拦截按键原本的作用。
 *
 * <p>本页只承载本功能自己的开关与映射列表；入口在「设置 → 偏好设置」。
 */
public class KeyBindingSettingsActivity extends BaseActivity {

    private TextView descView;

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);

        float d = getResources().getDisplayMetrics().density;
        int pad = Math.round(12 * d);

        ScrollView scroll = new ScrollView(this);
        LinearLayout root = new LinearLayout(this);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setPadding(pad, pad, pad, pad);
        scroll.addView(root, new ScrollView.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));

        TextView title = new TextView(this);
        title.setText("联动按键");
        title.setTextSize(16);
        title.setPadding(0, 0, 0, Math.round(8 * d));
        root.addView(title);

        TextView intro = new TextView(this);
        intro.setText("软件处于前台时，把实体按键映射成应用内动作，并拦截按键原本的作用（如调节音量）。退出软件后按键恢复系统原义。");
        intro.setTextSize(12);
        intro.setAlpha(0.8f);
        intro.setPadding(0, 0, 0, Math.round(12 * d));
        root.addView(intro);

        SwitchMaterial enableSwitch = new SwitchMaterial(this);
        enableSwitch.setText("启用联动按键");
        enableSwitch.setChecked(SharedPreferencesUtil.getBoolean(
                SharedPreferencesUtil.REFIX_KEY_BINDING_ENABLE, false));
        enableSwitch.setOnCheckedChangeListener((b, checked) ->
                SharedPreferencesUtil.putBoolean(SharedPreferencesUtil.REFIX_KEY_BINDING_ENABLE, checked));
        root.addView(enableSwitch, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));

        TextView bindLabel = new TextView(this);
        bindLabel.setText("按键映射（点此绑定）");
        bindLabel.setTextSize(14);
        bindLabel.setPadding(0, Math.round(14 * d), 0, Math.round(4 * d));
        root.addView(bindLabel);

        descView = new TextView(this);
        descView.setTextSize(13);
        descView.setAlpha(0.85f);
        descView.setPadding(Math.round(4 * d), 0, Math.round(4 * d), Math.round(8 * d));
        refreshDesc();
        descView.setOnClickListener(v -> showBindDialog());
        root.addView(descView);

        TextView tip = new TextView(this);
        tip.setText("可选动作：返回上一级、打开主菜单、退出软件、进入伪装模式、搜索、我的、收藏、历史、稍后再看、返回顶部、刷新。");
        tip.setTextSize(11);
        tip.setAlpha(0.7f);
        root.addView(tip);

        setContentView(scroll);
        ThemeApplier.apply(root);
    }

    private void refreshDesc() {
        descView.setText(KeyActionBinder.describeBindings());
    }

    private void showBindDialog() {
        final String[] actions = KeyActionBinder.actionLabels();
        new AdaptiveDialog.Builder(this)
                .setTitle("选择要绑定的动作")
                .setItems(actions, (dialog, which) -> {
                    dialog.dismiss();
                    KeyActionBinder.pickKey(this, keyCode -> {
                        if (keyCode == 0) return;
                        KeyActionBinder.bind(keyCode, KeyActionBinder.actionKey(which));
                        MsgUtil.showMsg("已绑定：" + KeyActionBinder.describeKey(keyCode) + " → " + actions[which]);
                        refreshDesc();
                    });
                })
                .setNeutralButton("清除全部", (dialog, which) -> {
                    KeyActionBinder.clearAll();
                    refreshDesc();
                })
                .setNegativeButton("取消", null)
                .show();
    }
}
