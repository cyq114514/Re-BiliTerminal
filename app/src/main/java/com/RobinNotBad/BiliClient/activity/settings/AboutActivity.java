package com.RobinNotBad.BiliClient.activity.settings;

import android.annotation.SuppressLint;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.graphics.Typeface;
import android.os.Bundle;
import android.text.SpannableString;
import android.text.Spanned;
import android.text.style.StyleSpan;
import android.util.Log;
import android.view.View;
import android.widget.ImageView;
import android.widget.TextView;

import com.RobinNotBad.BiliClient.R;
import com.RobinNotBad.BiliClient.activity.base.BaseActivity;
import com.RobinNotBad.BiliClient.activity.user.info.UserInfoActivity;
import com.RobinNotBad.BiliClient.api.HiwearAnnouncementApi;
import com.RobinNotBad.BiliClient.api.UserInfoApi;
import com.RobinNotBad.BiliClient.model.HiwearAnnouncement;
import com.RobinNotBad.BiliClient.model.VersionCodename;
import com.RobinNotBad.BiliClient.util.AdaptiveDialog;
import com.RobinNotBad.BiliClient.util.CenterThreadPool;
import com.RobinNotBad.BiliClient.util.GlideUtil;
import com.RobinNotBad.BiliClient.util.HiwearAnnouncementManager;
import com.RobinNotBad.BiliClient.util.MsgUtil;
import com.RobinNotBad.BiliClient.util.SharedPreferencesUtil;
import com.RobinNotBad.BiliClient.util.StringUtil;
import com.RobinNotBad.BiliClient.util.ToolsUtil;
import com.RobinNotBad.BiliClient.util.UpdateLog;
import com.RobinNotBad.BiliClient.util.UpdateLogPreview;
import com.RobinNotBad.BiliClient.util.VersionCodenames;
import com.bumptech.glide.Glide;
import com.bumptech.glide.load.engine.DiskCacheStrategy;
import com.bumptech.glide.request.RequestOptions;
import com.google.android.material.card.MaterialCardView;

import java.io.BufferedReader;
import java.io.IOException;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;

public class AboutActivity extends BaseActivity {
    private static final String STATE_UPDATE_LOG_EXPANDED = "about_update_log_expanded";
    private boolean updateLogExpanded;
    /** 公告入口防重入：请求期间重复点击不再并发拉取/叠加打开多个页面。 */
    private boolean announcementLoading;
    int eggClick_authorWords = 0, eggClick_toUncle = 0, eggClick_Dev = 0;

    @Override
    protected void onSaveInstanceState(Bundle outState) {
        super.onSaveInstanceState(outState);
        outState.putBoolean(STATE_UPDATE_LOG_EXPANDED, updateLogExpanded);
    }

    private void bindUpdateLogPreview() {
        TextView body = findViewById(R.id.updatelog_view);
        TextView toggle = findViewById(R.id.updatelog_toggle);
        UpdateLogPreview preview = new UpdateLogPreview(UpdateLog.currentItems());
        // The expansion state changes presentation, never what long-press copies.
        StringUtil.setCopy(body, preview.fullText());
        toggle.setVisibility(preview.canExpand() ? View.VISIBLE : View.GONE);
        toggle.setOnClickListener(view -> {
            updateLogExpanded = !updateLogExpanded;
            renderUpdateLog(body, toggle, preview, updateLogExpanded);
        });
        renderUpdateLog(body, toggle, preview, updateLogExpanded);
    }

    static void renderUpdateLog(TextView body, TextView toggle, UpdateLogPreview preview, boolean expanded) {
        body.setText(body.getContext().getString(R.string.about_update_preview_text, preview.displayedText(expanded)));
        toggle.setText(expanded ? toggle.getContext().getString(R.string.about_update_preview_collapse)
                : toggle.getContext().getString(R.string.about_update_preview_expand, preview.count()));
    }

    @SuppressLint({"MissingInflatedId", "SetTextI18n", "InflateParams"})
    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        updateLogExpanded = savedInstanceState != null
                && savedInstanceState.getBoolean(STATE_UPDATE_LOG_EXPANDED, false);

        asyncInflate(R.layout.activity_setting_about, (layoutView, resId) -> {
            Log.e("debug", "进入关于页面");

            try {
                SpannableString version_str = new SpannableString("版本名\n" + getPackageManager().getPackageInfo(getPackageName(), 0).versionName);
                version_str.setSpan(new StyleSpan(Typeface.BOLD), 0, 3, Spanned.SPAN_INCLUSIVE_INCLUSIVE);
                ((TextView) findViewById(R.id.app_version)).setText(version_str);

                SpannableString code_str = new SpannableString("版本号\n" + getPackageManager().getPackageInfo(getPackageName(), 0).versionCode);
                code_str.setSpan(new StyleSpan(Typeface.BOLD), 0, 3, Spanned.SPAN_INCLUSIVE_INCLUSIVE);
                ((TextView) findViewById(R.id.app_version_code)).setText(code_str);

                bindUpdateLogPreview();

                //动画缩放诊断：部分手表ROM默认把缩放设为0（系统级转场动画全部失效），
                //无开发者选项的设备无法查看，这里直接读出来展示
                try {
                    float windowScale = android.provider.Settings.Global.getFloat(getContentResolver(),
                            android.provider.Settings.Global.WINDOW_ANIMATION_SCALE, -1f);
                    float transitionScale = android.provider.Settings.Global.getFloat(getContentResolver(),
                            android.provider.Settings.Global.TRANSITION_ANIMATION_SCALE, -1f);
                    float animatorScale = android.provider.Settings.Global.getFloat(getContentResolver(),
                            android.provider.Settings.Global.ANIMATOR_DURATION_SCALE, -1f);
                    String scaleText = "动画缩放 窗口:" + windowScale + " 过渡:" + transitionScale + " 时长:" + animatorScale;
                    if (windowScale == 0 || transitionScale == 0 || animatorScale == 0)
                        scaleText += "\n（有缩放为0，系统级转场动画会被禁用）";
                    ((TextView) findViewById(R.id.anim_scale_text)).setText(scaleText);
                } catch (Exception ignored) {
                }

                //历史更新日志子页面（按版本分选项卡）
                findViewById(R.id.update_log_entry).setOnClickListener(v ->
                        startActivity(new Intent(this, UpdateLogActivity.class)));

                //应用内检查更新（进入页面自动检查，支持镜像切换）
                findViewById(R.id.check_update_entry).setOnClickListener(v ->
                        startActivity(new Intent(this, UpdateActivity.class)));

                //查看公告（出处是 HiWear 公告帖，点开时现拉）
                findViewById(R.id.hiwear_announcement_entry).setOnClickListener(v -> openAnnouncement());
            } catch (PackageManager.NameNotFoundException e) {
                e.printStackTrace();
            }

            //版本代号彩蛋入口：当前版本没有登记代号时整张卡隐藏
            bindCodenameCard();

            List<ImageView> developerAvaterViews = new ArrayList<>() {{
                add(findViewById(R.id.robinAvatar));
                add(findViewById(R.id.duduAvatar));
                add(findViewById(R.id.dadaAvatar));
                add(findViewById(R.id.moyeAvatar));
                add(findViewById(R.id.silentAvatar));
                add(findViewById(R.id.huanliAvatar));
                add(findViewById(R.id.jankAvatar));
            }};
            List<MaterialCardView> developerCardList = new ArrayList<>() {{
                add(findViewById(R.id.robin_card));
                add(findViewById(R.id.dudu_card));
                add(findViewById(R.id.dada_card));
                add(findViewById(R.id.moye_card));
                add(findViewById(R.id.silent_card));
                add(findViewById(R.id.huanli_card));
                add(findViewById(R.id.jank_card));
            }};
            List<Long> developerUidList = new ArrayList<>() {{
                add((long) 646521226);
                add((long) 517053179);
                add((long) 432128342);
                add((long) 394675616);
                add((long) 40140732);
                add((long) 673815151);
                add((long) 661403494);
            }};

            //开发者头像不再打包进 apk：统一按 uid 到 B 站用户主页实时抓取，失败保留占位。
            for (int i = 0; i < developerAvaterViews.size(); i++) {
                int finalI = i;
                long uid = developerUidList.get(i);
                bindAvatarByUid(developerAvaterViews.get(i), uid);
                developerCardList.get(i).setOnClickListener(view -> {
                    if (uid == -1) return;
                    Intent intent = new Intent()
                            .setClass(this, UserInfoActivity.class)
                            .putExtra("mid", uid);
                    startActivity(intent);
                });
            }

            //维护者卡片：不打包静态头像，打开页面时从B站实时拉取昵称与头像；
            //点击进入其空间详情页。cyq114514、qcumber100 与紫色空灵三张卡片共用同一套绑定逻辑。
            bindMaintainerCard(R.id.cyq_card, R.id.cyqAvatar, R.id.cyqName, 3493117674130401L);
            bindMaintainerCard(R.id.qcumber_card, R.id.qcumberAvatar, R.id.qcumberName, 675069750L);
            bindMaintainerCard(R.id.zise_card, R.id.ziseAvatar, R.id.ziseName, 591904067L);
            bindMaintainerCard(R.id.ijk_contributor_card, R.id.ijkContributorAvatar,
                    R.id.ijkContributorName, 245882644L);

            findViewById(R.id.yueqianxinxu_card).setOnClickListener(v ->
                    com.RobinNotBad.BiliClient.util.LinkUrlUtil.handleWebURL(this,
                            "https://github.com/yueqianxinxu"));

            findViewById(R.id.github_repo_card).setOnClickListener(v ->
                    com.RobinNotBad.BiliClient.util.LinkUrlUtil.handleWebURL(this,
                            "https://github.com/cyq114514/Re-BiliTerminal"));

            //官网：与仓库卡片同样的处理方式，站内跳转或外部浏览器由 LinkUrlUtil 决定
            findViewById(R.id.website_card).setOnClickListener(v ->
                    com.RobinNotBad.BiliClient.util.LinkUrlUtil.handleWebURL(this,
                            "https://re-biliterminal.netlify.app"));

            //备用官网：GitHub Pages 部署的同一份站点（主站额度耗尽/线路打不开时用）。
            //国内可达性不稳定，卡片下方已有提示文案（about_website_backup_tip）。
            findViewById(R.id.website_backup_card).setOnClickListener(v ->
                    com.RobinNotBad.BiliClient.util.LinkUrlUtil.handleWebURL(this,
                            "https://cyq114514.github.io/Re-BiliTerminal/"));

            findViewById(R.id.author_words).setOnClickListener(view -> {
                eggClick_authorWords++;
                if (eggClick_authorWords == 7) {
                    eggClick_authorWords = 0;
                    MsgUtil.showText("作者的话", getString(R.string.egg_about_author_words));
                }
            });

            findViewById(R.id.toUncle).setOnClickListener(view -> {
                eggClick_toUncle++;
                if (eggClick_toUncle == 7) {
                    eggClick_toUncle = 0;
                    MsgUtil.showText("给叔叔", getString(R.string.egg_about_to_uncle));
                }
            });

            findViewById(R.id.wolfssl_license_entry).setOnClickListener(v ->
                    new AdaptiveDialog.Builder(this)
                            .setTitle(R.string.about_wolfssl_title)
                            .setMessage(R.string.about_wolfssl_notice)
                            .setPositiveButton(R.string.about_wolfssl_license_text, (dialog, which) -> showWolfSslLicense())
                            .setNegativeButton(R.string.about_wolfssl_sources, (dialog, which) ->
                                    com.RobinNotBad.BiliClient.util.LinkUrlUtil.handleWebURL(this,
                                            "https://github.com/cyq114514/Re-BiliTerminal/blob/main/docs/modules/player.md"))
                            .show());

            findViewById(R.id.icon_license_list).setOnClickListener(v -> {
                StringBuilder str = new StringBuilder(getString(R.string.desc_icon_license));

                String[] logItems = getResources().getStringArray(R.array.icon_license);
                for (int i = 0; i < logItems.length; i++)
                    str.append('\n').append((i + 1)).append('.').append(logItems[i]);
                MsgUtil.showText("开源图标的信息", str.toString());
            });



            if (!ToolsUtil.isDebugBuild()) findViewById(R.id.debug_tip).setVisibility(View.GONE);
            findViewById(R.id.version_code_card).setOnClickListener(view -> {
                if (SharedPreferencesUtil.getBoolean("developer", false)) {
                    MsgUtil.showMsg("已关闭开发者模式！");
                    SharedPreferencesUtil.putBoolean("developer", false);
                    bindCodenameCard();
                } else {
                    eggClick_Dev++;
                    if (eggClick_Dev == 7) {
                        SharedPreferencesUtil.putBoolean("developer", true);
                        MsgUtil.showMsg("已启用开发者模式！");
                        eggClick_Dev = 0;
                        bindCodenameCard();
                    }
                }
            });

            View scrollView = findViewById(R.id.scrollView);
            scrollView.setFocusable(true);
            scrollView.setFocusableInTouchMode(true);
            scrollView.requestFocus();
        });

    }

    /** 手动查看公告：现拉 HiWear 公告帖，成功用文本页展示，失败给提示。 */
    private void openAnnouncement() {
        if (announcementLoading) return;
        announcementLoading = true;
        CenterThreadPool.run(() -> {
            try {
                HiwearAnnouncement announcement = HiwearAnnouncementApi.fetchLatest();
                runOnUiThread(() -> {
                    announcementLoading = false;
                    if (isFinishing() || isDestroyed()) return;
                    HiwearAnnouncementManager.recordFetchSuccess();
                    HiwearAnnouncementManager.markRead(announcement);
                    MsgUtil.showText(announcement);
                });
            } catch (Exception e) {
                Log.e("announcement", "公告加载失败", e);
                runOnUiThread(() -> {
                    announcementLoading = false;
                    if (isFinishing() || isDestroyed()) return;
                    MsgUtil.showMsg("公告加载失败，请检查网络");
                });
            }
        });
    }

    private void showWolfSslLicense() {
        try (BufferedReader reader = new BufferedReader(new InputStreamReader(
                getResources().openRawResource(R.raw.wolfssl_gpl_v3), StandardCharsets.UTF_8))) {
            StringBuilder license = new StringBuilder();
            char[] buffer = new char[4096];
            int count;
            while ((count = reader.read(buffer)) != -1) license.append(buffer, 0, count);
            MsgUtil.showText(getString(R.string.about_wolfssl_title), license.toString());
        } catch (IOException e) {
            MsgUtil.showMsg(getString(R.string.about_wolfssl_license_unavailable));
        }
    }

    /**
     * 绑定「版本代号」入口卡片：查 VersionCodenames 登记表，当前版本有代号才显示。
     *
     * <p>标题里的版本名取实际安装的版本。开发者模式下如果当前版本还没有代号，
     * 可以预览最新一条代号（版本号还没走到那个周期时用来提前看效果），不改变正式规则。
     * 任何一步出错都只是把卡片藏起来，不影响关于页其余内容。
     */
    private void bindCodenameCard() {
        MaterialCardView card = findViewById(R.id.codename_card);
        TextView title = findViewById(R.id.codename_card_title);
        if (card == null || title == null) return;
        try {
            String versionName = getPackageManager().getPackageInfo(getPackageName(), 0).versionName;
            boolean developer = SharedPreferencesUtil.getBoolean("developer", false);
            VersionCodename codename = VersionCodenames.forVersion(versionName, developer);
            if (codename == null) {
                card.setVisibility(View.GONE);
                return;
            }
            title.setText(getString(R.string.about_codename_entry_title,
                    getString(R.string.app_name), versionName, codename.name));
            card.setVisibility(View.VISIBLE);
            card.setOnClickListener(v -> startActivity(new Intent(this, VersionCodenameActivity.class)
                    .putExtra(VersionCodenameActivity.EXTRA_CODENAME_NUMBER, codename.number)));
        } catch (Throwable t) {
            card.setVisibility(View.GONE);
        }
    }

    /**
     * 绑定「维护者卡片」：点击进入其 B 站空间，并在后台实时拉取昵称与头像刷新。
     * 拉取失败（未登录/网络异常）时保留 XML 中的静态文案与占位头像，不影响页面其余部分。
     *
     * @param cardId   卡片根布局 id
     * @param avatarId 头像 ImageView id
     * @param nameId   昵称 TextView id
     * @param uid      维护者的 B 站 mid
     */
    private void bindMaintainerCard(int cardId, int avatarId, int nameId, long uid) {
        MaterialCardView card = findViewById(cardId);
        ImageView avatarView = findViewById(avatarId);
        TextView nameView = findViewById(nameId);
        if (card == null || avatarView == null || nameView == null) return;

        card.setOnClickListener(view -> startActivity(new Intent(this, UserInfoActivity.class)
                .putExtra("mid", uid)));
        CenterThreadPool.run(() -> {
            try {
                //只取昵称+头像（单次 card 请求）：不需要签名/等级/互关这些字段，
                //用完整 getUserInfo 会让本页 9 张卡片变成约 27 次请求
                String[] profile = UserInfoApi.getUserCardProfile(uid);
                if (profile == null || isDestroyed()) return;
                String profileName = profile[0];
                String profileFace = profile[1];
                runOnUiThread(() -> {
                    if (isDestroyed()) return;
                    if (!profileName.isEmpty()) nameView.setText(profileName);
                    loadAvatarInto(avatarView, profileFace);
                });
            } catch (Exception ignored) {
                //保留静态文案与占位头像
            }
        });
    }

    /** 按 uid 到 B 站用户主页实时抓取头像，失败时保留 XML 占位图，不影响页面其余部分。 */
    private void bindAvatarByUid(ImageView avatarView, long uid) {
        if (avatarView == null || uid == -1) return;
        CenterThreadPool.run(() -> {
            try {
                //同样只打 card 一个接口：本页头像有 9 张，完整 getUserInfo 会放大成 27 次请求
                String[] profile = UserInfoApi.getUserCardProfile(uid);
                if (profile == null || isDestroyed() || profile[1].isEmpty()) return;
                final String avatarUrl = profile[1];
                runOnUiThread(() -> {
                    if (!isDestroyed()) loadAvatarInto(avatarView, avatarUrl);
                });
            } catch (Exception ignored) {
                //保留占位头像
            }
        });
    }

    /** 用 Glide 加载圆形头像；占位为内置 akari，url 为空时不覆盖占位。 */
    private void loadAvatarInto(ImageView avatarView, String avatarUrl) {
        if (avatarView == null || avatarUrl == null || avatarUrl.isEmpty()) return;
        try {
            Glide.with(this).load(GlideUtil.url(avatarUrl))
                    .transition(GlideUtil.getTransitionOptions())
                    .placeholder(R.mipmap.akari)
                    .apply(RequestOptions.circleCropTransform())
                    .diskCacheStrategy(DiskCacheStrategy.AUTOMATIC)
                    .into(avatarView);
        } catch (Exception ignored) {
            //保留占位头像
        }
    }
}
