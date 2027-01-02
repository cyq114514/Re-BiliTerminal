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
    private SettingsHomeLayoutEditor homeLayout;
    private boolean pendingEditor;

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
            homeLayout = new SettingsHomeLayoutEditor(this, findViewById(R.id.settingsHomeRows));
            updateVisibility();

            findViewById(R.id.about).setOnLongClickListener(v -> {
                startActivity(new Intent(this, EchoCaveActivity.class));
                return true;
            });

            ScreenCenterScroll.applyScrollView(findViewById(R.id.scrollView));
            View scroll = findViewById(R.id.scrollView);
            scroll.requestFocus();
            if (savedInstanceState == null && getIntent().getBooleanExtra(SettingsHomeLayoutEditor.OPEN_EDITOR, false)) {
                // Finish the ordinary async-inflated tree and background focus setup first.
                // Wait for its real window focus (also for the synchronous inflate path).
                pendingEditor = true;
                scroll.post(this::openPendingEditor);
            }
        });
    }

    private void bind(int id, String title, String summary, Intent intent) {
        View card = findViewById(id);
        ((TextView) card.findViewById(R.id.setting_open_name)).setText(title);
        ((TextView) card.findViewById(R.id.setting_open_desc)).setText(summary);
        card.setOnClickListener(v -> {
            // A stale view or an accessibility action must not bypass the existing account/developer conditions.
            if (allowed(id)) startActivity(intent);
        });
    }

    @Override
    protected void onResume() {
        super.onResume();
        if (findViewById(R.id.searchSetting) != null) updateVisibility();
    }

    private boolean allowed(int id) {
        if (id == R.id.test) return SharedPreferencesUtil.getBoolean("developer", false);
        if (id == R.id.login) return SharedPreferencesUtil.getLong("mid", 0) == 0;
        if (id == R.id.account_switch || id == R.id.login_cookie) {
            return SharedPreferencesUtil.getLong("mid", 0) != 0;
        }
        return true;
    }

    private void updateVisibility() {
        for (int id : new int[]{R.id.login, R.id.login_cookie, R.id.account_switch, R.id.test}) {
            findViewById(id).setVisibility(allowed(id) ? View.VISIBLE : View.GONE);
        }
        if (homeLayout != null) homeLayout.refresh();
    }

    private void openPendingEditor() {
        if (!pendingEditor || homeLayout == null || !hasWindowFocus() || isFinishing() || isDestroyed()) return;
        pendingEditor = false;
        homeLayout.open();
    }

    @Override public void onWindowFocusChanged(boolean hasFocus) {
        super.onWindowFocusChanged(hasFocus);
        if (hasFocus) openPendingEditor();
    }

    @Override protected void onPause() {
        // Discard a stale draft if the Activity loses its foreground/session.
        if (homeLayout != null) homeLayout.close();
        super.onPause();
    }

    @Override protected void onDestroy() {
        if (homeLayout != null) homeLayout.close();
        super.onDestroy();
    }
}
