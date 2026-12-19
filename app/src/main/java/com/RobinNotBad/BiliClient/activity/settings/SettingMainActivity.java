package com.RobinNotBad.BiliClient.activity.settings;

import android.content.Intent;
import android.os.Bundle;
import android.view.View;
import android.widget.TextView;

import com.RobinNotBad.BiliClient.R;
import com.RobinNotBad.BiliClient.activity.EchoCaveActivity;
import com.RobinNotBad.BiliClient.activity.base.InstanceActivity;
import com.RobinNotBad.BiliClient.activity.settings.login.AccountSwitchActivity;
import com.RobinNotBad.BiliClient.activity.settings.login.LoginActivity;
import com.RobinNotBad.BiliClient.activity.settings.login.SpecialLoginActivity;
import com.RobinNotBad.BiliClient.ui.widget.recycler.ScreenCenterScroll;
import com.RobinNotBad.BiliClient.util.SharedPreferencesUtil;

public class SettingMainActivity extends InstanceActivity {

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        asyncInflate(R.layout.activity_setting_main, (layout, id) -> {
            allowRoundEdgeScroll(findViewById(R.id.scrollView));
            findViewById(R.id.searchSetting).setOnClickListener(v ->
                    startActivity(new Intent(this, SettingSearchActivity.class)));

            for (SettingsNavigation.Page page : SettingsNavigation.PAGES) {
                if (page.card != 0) {
                    bind(page.card, page.title, page.summary, new Intent(this, page.target));
                }
            }
            // 快捷入口直达原分组，播放器长按等其他入口仍能访问完整分组列表。
            bind(R.id.audioSetting, "音量与音频", "纯音频播放、听歌加载与音效",
                    GroupedSettingsActivity.groupIntent(this, SettingTerminalPlayerActivity.class, "音量与音频"));
            bind(R.id.networkSetting, "网络请求", "接口请求重试间隔与次数",
                    GroupedSettingsActivity.groupIntent(this, SettingLaboratoryActivity.class, "网络请求"));
            bind(R.id.login, "登录", "扫码或使用其他登录方式", new Intent(this, LoginActivity.class));
            bind(R.id.account_switch, "账号切换", "管理已保存的账号", new Intent(this, AccountSwitchActivity.class));
            bind(R.id.login_cookie, "查看登录信息", "仅用于自己的设备登录，请勿截图或分享",
                    new Intent(this, SpecialLoginActivity.class).putExtra("login", false));
            bind(R.id.refresh_tutorial, getString(R.string.pagename_tutorial_manager), "查看或重置教程进度",
                    new Intent(this, TutorialManagerActivity.class));
            bind(R.id.test, "功能测试", "仅供开发调试", new Intent(this, TestActivity.class));
            updateVisibility();

            findViewById(R.id.about).setOnLongClickListener(v -> {
                startActivity(new Intent(this, EchoCaveActivity.class));
                return true;
            });

            ScreenCenterScroll.applyScrollView(findViewById(R.id.scrollView));
            findViewById(R.id.scrollView).requestFocus();
        });
    }

    private void bind(int id, String title, String summary, Intent intent) {
        View card = findViewById(id);
        ((TextView) card.findViewById(R.id.setting_open_name)).setText(title);
        ((TextView) card.findViewById(R.id.setting_open_desc)).setText(summary);
        card.setOnClickListener(v -> startActivity(intent));
    }

    @Override
    protected void onResume() {
        super.onResume();
        if (findViewById(R.id.searchSetting) != null) updateVisibility();
    }

    private void updateVisibility() {
        boolean signedIn = SharedPreferencesUtil.getLong("mid", 0) != 0;
        findViewById(R.id.login).setVisibility(signedIn ? View.GONE : View.VISIBLE);
        findViewById(R.id.login_cookie).setVisibility(signedIn ? View.VISIBLE : View.GONE);
        findViewById(R.id.account_switch).setVisibility(signedIn ? View.VISIBLE : View.GONE);
        findViewById(R.id.test).setVisibility(SharedPreferencesUtil.getBoolean("developer", false)
                ? View.VISIBLE : View.GONE);
    }
}
