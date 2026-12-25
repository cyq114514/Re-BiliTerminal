package com.RobinNotBad.BiliClient.activity.announcement;

import android.os.Bundle;
import android.text.TextUtils;
import android.view.View;
import android.widget.EditText;
import android.widget.ImageView;
import android.widget.TextView;

import com.RobinNotBad.BiliClient.R;
import com.RobinNotBad.BiliClient.activity.base.BaseActivity;
import com.RobinNotBad.BiliClient.api.HiwearAnnouncementApi;
import com.RobinNotBad.BiliClient.util.AdaptiveDialog;
import com.RobinNotBad.BiliClient.util.CenterThreadPool;
import com.RobinNotBad.BiliClient.util.GlideUtil;
import com.RobinNotBad.BiliClient.util.HiwearAuth;
import com.RobinNotBad.BiliClient.util.Logu;
import com.RobinNotBad.BiliClient.util.MsgUtil;
import com.google.android.material.button.MaterialButton;

import java.text.SimpleDateFormat;
import java.util.Date;
import java.util.Locale;

/**
 * 「我的」页：公告页向左滑动进入。
 *
 * <p>这里是 HiWear 账号的唯一入口：登录（含两步验证）、退出登录，以及登录后展示部分用户资料
 * （头像、用户名、头衔/等级、用户 ID、注册时间、帖子数、奖杯数）。
 * 资料每次进入现拉（{@code getUserInfo}），失败时退回上一次缓存的资料并可点「刷新资料」重试。
 */
public class HiwearProfileActivity extends BaseActivity {

    private ImageView avatarView;
    private TextView nameView;
    private TextView subtitleView;
    private TextView infoView;
    private TextView hintView;
    private MaterialButton loginButton;
    private MaterialButton refreshButton;
    private MaterialButton logoutButton;

    private HiwearAnnouncementApi.UserInfo profile;
    private boolean loadingProfile;
    private boolean profileFailed;
    private boolean loginInFlight;

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        setContentView(R.layout.activity_hiwear_profile);
        setPageName("我的");
        setTopbarExit();

        avatarView = findViewById(R.id.hiwear_avatar);
        nameView = findViewById(R.id.hiwear_profile_name);
        subtitleView = findViewById(R.id.hiwear_profile_subtitle);
        infoView = findViewById(R.id.hiwear_profile_info);
        hintView = findViewById(R.id.hiwear_profile_hint);
        loginButton = findViewById(R.id.hiwear_profile_login);
        refreshButton = findViewById(R.id.hiwear_profile_refresh);
        logoutButton = findViewById(R.id.hiwear_profile_logout);

        loginButton.setOnClickListener(v -> showLoginDialog());
        refreshButton.setOnClickListener(v -> loadProfile(true));
        logoutButton.setOnClickListener(v -> showLogoutConfirm());
        updateUi();
    }

    @Override
    protected void onResume() {
        super.onResume();
        updateUi();
        if (HiwearAuth.isLoggedIn()) loadProfile(false);
    }

    /** 拉取登录账号的资料；force 为 true 时即使已有资料也重新请求。 */
    private void loadProfile(final boolean force) {
        if (!HiwearAuth.isLoggedIn() || loadingProfile) return;
        if (!force && profile != null && !profileFailed) return;
        final String username = HiwearAuth.username();
        final String userId = HiwearAuth.userId();
        loadingProfile = true;
        profileFailed = false;
        if (force) MsgUtil.showMsg("正在刷新 HiWear 资料…");
        CenterThreadPool.run(() -> {
            try {
                final HiwearAnnouncementApi.UserInfo info =
                        HiwearAnnouncementApi.getUserInfo(username, userId);
                runOnUiThread(() -> {
                    loadingProfile = false;
                    if (isFinishing() || isDestroyed()) return;
                    // 请求期间退出登录/切换了账号：旧账号的资料不能写回缓存和界面
                    if (!HiwearAuth.isLoggedIn() || !username.equals(HiwearAuth.username())
                            || !userId.equals(HiwearAuth.userId())) return;
                    profile = info;
                    HiwearAuth.saveProfile(info.iconUrl, info.displayText, info.postCount,
                            info.registrationTime, info.trophyPoints);
                    updateUi();
                    if (force) MsgUtil.showMsgLong("资料已刷新");
                });
            } catch (Exception e) {
                Logu.e("announcement", "HiWear 资料加载失败：" + e);
                runOnUiThread(() -> {
                    loadingProfile = false;
                    if (isFinishing() || isDestroyed()) return;
                    if (!HiwearAuth.isLoggedIn() || !username.equals(HiwearAuth.username())
                            || !userId.equals(HiwearAuth.userId())) return;
                    profileFailed = true;
                    updateUi();
                    if (force) MsgUtil.showMsgLong("资料刷新失败，请检查网络后重试");
                });
            }
        });
    }

    private void updateUi() {
        if (!HiwearAuth.isLoggedIn()) {
            profile = null;
            loadingProfile = false;
            profileFailed = false;
            avatarView.setVisibility(View.GONE);
            nameView.setText("未登录 HiWear");
            subtitleView.setVisibility(View.GONE);
            infoView.setText("登录后可以给公告点赞、下载需要账号权限的公告附件。");
            loginButton.setVisibility(View.VISIBLE);
            refreshButton.setVisibility(View.GONE);
            logoutButton.setVisibility(View.GONE);
            hintView.setText("账号密码不会保存到本机，只保存登录会话，与 B 站账号完全隔离。");
            return;
        }

        loginButton.setVisibility(View.GONE);
        refreshButton.setVisibility(View.VISIBLE);
        logoutButton.setVisibility(View.VISIBLE);
        hintView.setText("账号密码不会保存到本机，只保存登录会话，与 B 站账号完全隔离。");

        String name = HiwearAuth.username();
        nameView.setText(name.isEmpty() ? "已登录 HiWear" : name);

        String iconUrl = profile != null && !TextUtils.isEmpty(profile.iconUrl)
                ? profile.iconUrl : HiwearAuth.iconUrl();
        if (TextUtils.isEmpty(iconUrl)) {
            avatarView.setVisibility(View.GONE);
        } else {
            avatarView.setVisibility(View.VISIBLE);
            GlideUtil.requestRoundRaw(avatarView, iconUrl, R.mipmap.akari);
        }

        String displayText = profile != null && !TextUtils.isEmpty(profile.displayText)
                ? profile.displayText : HiwearAuth.displayText();
        if (TextUtils.isEmpty(displayText)) {
            subtitleView.setVisibility(View.GONE);
        } else {
            subtitleView.setVisibility(View.VISIBLE);
            subtitleView.setText(displayText);
        }

        infoView.setText(buildProfileInfo());
    }

    /** 展示「部分用户信息」：用户 ID、注册时间、帖子与奖杯；有在线状态时也一并标出。 */
    private String buildProfileInfo() {
        StringBuilder sb = new StringBuilder();
        String id = profile != null && !TextUtils.isEmpty(profile.id) ? profile.id : HiwearAuth.userId();
        if (!TextUtils.isEmpty(id)) sb.append("用户 ID：").append(id);

        long reg = profile != null ? profile.registrationTime : HiwearAuth.registrationTime();
        if (reg > 0) appendLine(sb, "注册时间：" + formatDate(reg));

        int postCount = profile != null ? profile.postCount : HiwearAuth.postCount();
        int trophies = profile != null ? profile.trophyPoints : HiwearAuth.trophyPoints();
        if (postCount > 0 || trophies > 0) {
            StringBuilder counts = new StringBuilder();
            if (postCount > 0) counts.append("帖子 ").append(postCount);
            if (trophies > 0) {
                if (counts.length() > 0) counts.append(" · ");
                counts.append("奖杯 ").append(trophies);
            }
            appendLine(sb, counts.toString());
        }
        if (profile != null && profile.isOnline) appendLine(sb, "当前在线");
        if (profileFailed) appendLine(sb, "资料加载失败，点「刷新资料」重试");
        return sb.toString();
    }

    private static void appendLine(StringBuilder sb, String line) {
        if (sb.length() > 0) sb.append('\n');
        sb.append(line);
    }

    private static String formatDate(long millis) {
        if (millis <= 0) return "";
        return new SimpleDateFormat("yyyy-MM-dd", Locale.CHINA).format(new Date(millis));
    }

    private void showLoginDialog() {
        View view = getLayoutInflater().inflate(R.layout.dialog_hiwear_login, null);
        EditText nameInput = view.findViewById(R.id.hiwear_login_name);
        EditText passwordInput = view.findViewById(R.id.hiwear_login_password);
        new AdaptiveDialog.Builder(this)
                .setTitle("登录 HiWear")
                .setMessage("登录后可以给公告点赞、下载需要账号权限的公告附件。账号密码不会保存到本机，只保存登录会话。")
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
                    if (startLogin(name, password, "", "")) dialog.dismiss();
                }, false)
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
                    if (startLogin(loginname, password, providerId, code)) dialog.dismiss();
                }, false)
                .setNegativeButton("取消", null)
                .show();
    }

    /** 发起登录请求；已有登录请求在途时忽略重复点击，返回是否真正发起。 */
    private boolean startLogin(final String loginname, final String password,
                               final String providerId, final String tfaCode) {
        if (loginInFlight) {
            MsgUtil.showMsg("正在登录，请稍候…");
            return false;
        }
        loginInFlight = true;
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
                    loginInFlight = false;
                    if (isFinishing() || isDestroyed()) return;
                    handleLoginResult(loginname, password, result);
                });
            } catch (Exception e) {
                // 不记录密码与验证码
                Logu.e("announcement", "HiWear 登录请求失败：" + e);
                runOnUiThread(() -> {
                    loginInFlight = false;
                    if (isFinishing() || isDestroyed()) return;
                    showLoginError("登录失败，请检查网络后重试");
                });
            }
        });
        return true;
    }

    private void handleLoginResult(String loginname, String password, HiwearAnnouncementApi.LoginResult result) {
        if (result == null) {
            showLoginError("登录失败，请稍后重试");
            return;
        }
        if (result.success) {
            HiwearAuth.saveSession(result.username, result.userId);
            profile = null;
            profileFailed = false;
            updateUi();
            String name = result.username.isEmpty() ? loginname : result.username;
            MsgUtil.showMsgLong("已登录 HiWear：" + name);
            loadProfile(false);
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
                .setMessage("退出后将无法给公告点赞、下载需要登录的公告附件，可随时重新登录。")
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
                profile = null;
                updateUi();
                MsgUtil.showMsgLong("已退出 HiWear 登录");
            });
        });
    }
}
