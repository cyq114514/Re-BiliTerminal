package com.RobinNotBad.BiliClient.activity.settings;

import android.os.Bundle;
import android.widget.TextView;

import com.RobinNotBad.BiliClient.R;
import com.RobinNotBad.BiliClient.activity.base.BaseActivity;
import com.RobinNotBad.BiliClient.util.AdaptiveDialog;
import com.RobinNotBad.BiliClient.util.KeyActionBinder;
import com.RobinNotBad.BiliClient.util.MsgUtil;
import com.RobinNotBad.BiliClient.util.SharedPreferencesUtil;
import com.google.android.material.switchmaterial.SwitchMaterial;

/**
 * 联动按键设置（1.4.5 #15）：把实体按键映射成应用内动作，并拦截按键原本的作用。
 *
 * <p>本页只承载本功能自己的开关与映射列表；入口在「设置 → 偏好设置」。
 *
 * <p>布局走 XML 而不是纯代码拼：页面必须有 {@code @id/top} 顶栏，否则
 * {@link BaseActivity#setTopbarExit()} 拿到 null 直接 return，用户在这页就没有返回按钮、
 * 只能靠系统返回键。字号/间距同样交给布局里的既有档位，不在 Java 里写 setTextSize。
 */
public class KeyBindingSettingsActivity extends BaseActivity {

    private TextView descView;

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        //顶栏返回由 BaseActivity.onStart() 调 setTopbarExit() 挂上（见布局里的 @id/top）
        setContentView(R.layout.activity_key_binding);

        SwitchMaterial enableSwitch = findViewById(R.id.key_binding_enable);
        enableSwitch.setChecked(SharedPreferencesUtil.getBoolean(
                SharedPreferencesUtil.REFIX_KEY_BINDING_ENABLE, false));
        enableSwitch.setOnCheckedChangeListener((b, checked) ->
                SharedPreferencesUtil.putBoolean(SharedPreferencesUtil.REFIX_KEY_BINDING_ENABLE, checked));

        SwitchMaterial volumeSystemSwitch = findViewById(R.id.key_binding_volume_system);
        volumeSystemSwitch.setChecked(SharedPreferencesUtil.getBoolean(
                SharedPreferencesUtil.REFIX_KEY_BINDING_VOLUME_SYSTEM, false));
        volumeSystemSwitch.setOnCheckedChangeListener((b, checked) ->
                SharedPreferencesUtil.putBoolean(SharedPreferencesUtil.REFIX_KEY_BINDING_VOLUME_SYSTEM, checked));

        descView = findViewById(R.id.key_binding_desc);
        refreshDesc();
        descView.setOnClickListener(v -> showBindDialog());
        findViewById(R.id.key_binding_bind_label).setOnClickListener(v -> showBindDialog());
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
                    //一个动作可连续绑定多个按键：绑定一个后询问是否继续，直到用户选「完成」。
                    bindKeysLoop(KeyActionBinder.actionKey(which), actions[which]);
                })
                .setNeutralButton("清除全部", (dialog, which) -> {
                    KeyActionBinder.clearAll();
                    refreshDesc();
                })
                .setNegativeButton("取消", null)
                .show();
    }

    /** 连续拾取按键绑定到同一动作：每次绑定后用对话框询问「继续绑定下一个键 / 完成」。 */
    private void bindKeysLoop(final String action, final String actionLabel) {
        KeyActionBinder.pickKey(this, keyCode -> {
            if (keyCode == 0) return;
            KeyActionBinder.bind(keyCode, action);
            MsgUtil.showMsg("已绑定：" + KeyActionBinder.describeKey(keyCode) + " → " + actionLabel);
            refreshDesc();
            new AdaptiveDialog.Builder(this)
                    .setTitle("已绑定 " + KeyActionBinder.describeKey(keyCode))
                    .setMessage("「" + actionLabel + "」还可绑定其它按键吗？")
                    .setPositiveButton("继续绑定", (d, w) -> bindKeysLoop(action, actionLabel))
                    .setNegativeButton("完成", null)
                    .show();
        });
    }
}
