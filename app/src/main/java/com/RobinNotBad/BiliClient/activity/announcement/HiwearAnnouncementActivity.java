package com.RobinNotBad.BiliClient.activity.announcement;

import android.os.Bundle;
import android.view.View;
import android.widget.EditText;
import android.widget.LinearLayout;
import android.widget.TextView;

import com.RobinNotBad.BiliClient.R;
import com.RobinNotBad.BiliClient.activity.base.RefreshMainActivity;
import com.RobinNotBad.BiliClient.adapter.HiwearAnnouncementAdapter;
import com.RobinNotBad.BiliClient.api.HiwearAnnouncementApi;
import com.RobinNotBad.BiliClient.model.HiwearAnnouncement;
import com.RobinNotBad.BiliClient.util.AdaptiveDialog;
import com.RobinNotBad.BiliClient.util.CenterThreadPool;
import com.RobinNotBad.BiliClient.util.HiwearAnnouncementManager;
import com.RobinNotBad.BiliClient.util.HiwearAuth;
import com.RobinNotBad.BiliClient.util.Logu;
import com.RobinNotBad.BiliClient.util.MsgUtil;
import com.google.android.material.button.MaterialButton;

import java.util.ArrayList;
import java.util.List;
import java.util.Set;

/**
 * 公告页：展示 HiWear 公告主题帖里白名单作者的公告历史（最新在前），
 * 未读的公告带「未读」标记，点击查看详情后标为已读。
 * 顶部有 HiWear 登录条：登录后可下载需要账号权限的公告附件。
 */
public class HiwearAnnouncementActivity extends RefreshMainActivity {

    private final List<HiwearAnnouncement> announcements = new ArrayList<>();
    private HiwearAnnouncementAdapter adapter;
    private boolean loading;
    private TextView loginStatus;
    private MaterialButton loginButton;

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        // 菜单跳转会关闭原页面。只有从子页进入才可直接 finish。
        if ("announcement".equals(getIntent().getStringExtra("from")) || isTaskRoot()) {
            setMenuClick();
        } else {
            setTopbarExit();
            TextView title = findViewById(R.id.pageName);
            title.setCompoundDrawablesRelativeWithIntrinsicBounds(R.drawable.arrow_back, 0, 0, 0);
        }
        setPageName("公告");
        setupLoginBar();

        adapter = new HiwearAnnouncementAdapter(this, announcements, this::openAnnouncement);
        setAdapter(adapter);
        setOnRefreshListener(this::loadAnnouncements);
        loadAnnouncements();
    }

    @Override
    protected void onResume() {
        super.onResume();
        updateLoginBar();
        // 弹窗或详情页可能改了已读状态，回来时刷新标记
        if (adapter != null) {
            adapter.setReadKeys(HiwearAnnouncementManager.readKeys());
            updateTitle();
        }
    }

    /** 在列表上方插入 HiWear 登录条（只影响公告页，不改公共布局）。 */
    private void setupLoginBar() {
        LinearLayout container = findViewById(R.id.listContainer);
        if (container == null) return;
        View bar = getLayoutInflater().inflate(R.layout.view_hiwear_login_bar, container, false);
        loginStatus = bar.findViewById(R.id.hiwear_login_status);
        loginButton = bar.findViewById(R.id.hiwear_login_button);
        loginButton.setInsetTop(0);
        loginButton.setInsetBottom(0);
        loginButton.setOnClickListener(v -> onLoginButtonClick());
        container.addView(bar, 0);
        updateLoginBar();
    }

    private void updateLoginBar() {
        if (loginStatus == null || loginButton == null) return;
        if (HiwearAuth.isLoggedIn()) {
            String name = HiwearAuth.username();
            loginStatus.setText(name.isEmpty() ? "已登录 HiWear" : "已登录 HiWear：" + name);
            loginButton.setText("退出");
        } else {
            loginStatus.setText("未登录 HiWear，登录后可下载公告附件");
            loginButton.setText("登录");
        }
    }

    private void onLoginButtonClick() {
        if (HiwearAuth.isLoggedIn()) showLogoutConfirm();
        else showLoginDialog();
    }

    private void showLoginDialog() {
        View view = getLayoutInflater().inflate(R.layout.dialog_hiwear_login, null);
        EditText nameInput = view.findViewById(R.id.hiwear_login_name);
        EditText passwordInput = view.findViewById(R.id.hiwear_login_password);
        new AdaptiveDialog.Builder(this)
                .setTitle("登录 HiWear")
                .setMessage("登录后可以下载需要账号权限的公告附件。账号密码不会保存到本机，只保存登录会话。")
                .setView(view)
                .setPositiveButton("登录", (dialog, which) -> {
                    String name = nameInput.getText().toString().trim();
                    String password = passwordInput.getText().toString();
                    if (name.isEmpty()) {
                        MsgUtil.showMsg("请输入 HiWear 用户名或邮箱");
                        return;
                    }
                    if (password.isEmpty()) {
                        MsgUtil.showMsg("请输入密码");
                        return;
                    }
                    startLogin(name, password, "", "");
                })
                .setNegativeButton("取消", null)
                .show();
    }

    private void showTfaDialog(final String loginname, final String password,
                               final HiwearAnnouncementApi.LoginResult result) {
        View view = getLayoutInflater().inflate(R.layout.dialog_hiwear_login, null);
        view.findViewById(R.id.hiwear_login_name).setVisibility(View.GONE);
        view.findViewById(R.id.hiwear_login_password).setVisibility(View.GONE);
        final EditText codeInput = view.findViewById(R.id.hiwear_login_tfa);
        codeInput.setVisibility(View.VISIBLE);
        String summary = result == null ? "" : result.providerSummary();
        String message = "该账号开启了两步验证，请输入验证码"
                + (summary.isEmpty() ? "" : "（" + summary + "）");
        final String providerId = result == null ? "" : result.codeProviderId();
        new AdaptiveDialog.Builder(this)
                .setTitle("HiWear 两步验证")
                .setMessage(message)
                .setView(view)
                .setPositiveButton("验证", (dialog, which) -> {
                    String code = codeInput.getText().toString().trim();
                    if (code.isEmpty()) {
                        MsgUtil.showMsg("请输入验证码");
                        return;
                    }
                    startLogin(loginname, password, providerId, code);
                })
                .setNegativeButton("取消", null)
                .show();
    }

    private void startLogin(final String loginname, final String password,
                            final String providerId, final String tfaCode) {
        MsgUtil.showMsg("正在登录 HiWear…");
        CenterThreadPool.run(() -> {
            try {
                HiwearAnnouncementApi.LoginResult result;
                if (tfaCode == null || tfaCode.isEmpty()) {
                    result = HiwearAnnouncementApi.login(loginname, password);
                } else {
                    result = HiwearAnnouncementApi.login(loginname, password, providerId, tfaCode);
                }
                runOnUiThread(() -> {
                    if (isFinishing() || isDestroyed()) return;
                    handleLoginResult(loginname, password, result);
                });
            } catch (Exception e) {
                // 不记录密码与验证码
                Logu.e("announcement", "HiWear 登录请求失败：" + e);
                runOnUiThread(() -> {
                    if (isFinishing() || isDestroyed()) return;
                    showLoginError("登录失败，请检查网络后重试");
                });
            }
        });
    }

    private void handleLoginResult(String loginname, String password,
                                   HiwearAnnouncementApi.LoginResult result) {
        if (result == null) {
            showLoginError("登录失败，请稍后重试");
            return;
        }
        if (result.success) {
            HiwearAuth.saveSession(result.username, result.userId);
            updateLoginBar();
            String name = result.username.isEmpty() ? loginname : result.username;
            MsgUtil.showMsgLong("已登录 HiWear：" + name);
        } else if (result.tfaRequired) {
            showTfaDialog(loginname, password, result);
        } else {
            showLoginError(result.message);
        }
    }

    private void showLoginError(String message) {
        String text = message == null || message.trim().isEmpty()
                ? "登录失败，请检查用户名和密码" : message.trim();
        new AdaptiveDialog.Builder(this)
                .setTitle("登录失败")
                .setMessage(text)
                .setPositiveButton("知道了", null)
                .show();
    }

    private void showLogoutConfirm() {
        new AdaptiveDialog.Builder(this)
                .setTitle("退出 HiWear 登录")
                .setMessage("退出后将无法下载需要登录的公告附件，可随时重新登录。")
                .setPositiveButton("退出", (dialog, which) -> performLogout())
                .setNegativeButton("取消", null)
                .show();
    }

    private void performLogout() {
        MsgUtil.showMsg("正在退出 HiWear 登录…");
        CenterThreadPool.run(() -> {
            try {
                HiwearAnnouncementApi.logout();
            } catch (Exception e) {
                Logu.e("announcement", "HiWear 退出登录请求失败：" + e);
            }
            HiwearAuth.clearSession();
            runOnUiThread(() -> {
                if (isFinishing() || isDestroyed()) return;
                updateLoginBar();
                MsgUtil.showMsgLong("已退出 HiWear 登录");
            });
        });
    }

    private void loadAnnouncements() {
        if (loading) return;
        loading = true;
        setRefreshing(true);
        CenterThreadPool.run(() -> {
            try {
                List<HiwearAnnouncement> list = HiwearAnnouncementApi.fetchAnnouncements();
                HiwearAnnouncementManager.recordFetchSuccess();
                runOnUiThread(() -> {
                    loading = false;
                    if (isFinishing() || isDestroyed()) return;
                    announcements.clear();
                    announcements.addAll(list);
                    adapter.setReadKeys(HiwearAnnouncementManager.readKeys());
                    updateTitle();
                    setRefreshing(false);
                    if (announcements.isEmpty()) showEmptyView("暂无公告");
                    else hideEmptyView();
                });
            } catch (Exception e) {
                Logu.e("announcement", "公告列表加载失败：" + e);
                runOnUiThread(() -> {
                    loading = false;
                    if (isFinishing() || isDestroyed()) return;
                    setRefreshing(false);
                    if (announcements.isEmpty()) {
                        String hint = "公告加载失败，下拉重试";
                        if (!HiwearAnnouncementManager.autoCheckEnabled()) {
                            hint += "\n自动检查已暂停，可在 设置 > 通知与后台 重新开启";
                        }
                        showEmptyView(hint);
                    }
                    else MsgUtil.showMsg("公告加载失败，请稍后重试");
                });
            }
        });
    }

    private void openAnnouncement(HiwearAnnouncement announcement) {
        if (announcement == null) return;
        HiwearAnnouncementManager.markRead(announcement);
        adapter.setReadKeys(HiwearAnnouncementManager.readKeys());
        updateTitle();
        MsgUtil.showText(announcement.displayTitle(), announcement.toDetailText(), announcement.attachments);
    }

    private void updateTitle() {
        Set<String> readKeys = HiwearAnnouncementManager.readKeys();
        int unread = 0;
        for (HiwearAnnouncement item : announcements) {
            if (item != null && !readKeys.contains(item.readKey())) unread++;
        }
        setPageName(unread > 0 ? "公告（" + unread + " 条未读）" : "公告");
    }
}
