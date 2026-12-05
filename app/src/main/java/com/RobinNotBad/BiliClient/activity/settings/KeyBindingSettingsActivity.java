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
