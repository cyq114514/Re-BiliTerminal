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
import com.RobinNotBad.BiliClient.api.UserInfoApi;
import com.RobinNotBad.BiliClient.model.UserInfo;
import com.RobinNotBad.BiliClient.util.CenterThreadPool;
import com.RobinNotBad.BiliClient.util.GlideUtil;
import com.RobinNotBad.BiliClient.util.MsgUtil;
import com.RobinNotBad.BiliClient.util.SharedPreferencesUtil;
import com.RobinNotBad.BiliClient.util.StringUtil;
import com.RobinNotBad.BiliClient.util.ToolsUtil;
import com.bumptech.glide.Glide;
import com.bumptech.glide.load.engine.DiskCacheStrategy;
import com.bumptech.glide.request.RequestOptions;
import com.google.android.material.card.MaterialCardView;

import java.util.ArrayList;
import java.util.List;

public class AboutActivity extends BaseActivity {
    int eggClick_authorWords = 0, eggClick_toUncle = 0, eggClick_Dev = 0;

    @SuppressLint({"MissingInflatedId", "SetTextI18n", "InflateParams"})
    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);

        asyncInflate(R.layout.activity_setting_about, (layoutView, resId) -> {
            Log.e("debug", "进入关于页面");

            try {
                SpannableString version_str = new SpannableString("版本名\n" + getPackageManager().getPackageInfo(getPackageName(), 0).versionName);
                version_str.setSpan(new StyleSpan(Typeface.BOLD), 0, 3, Spanned.SPAN_INCLUSIVE_INCLUSIVE);
                ((TextView) findViewById(R.id.app_version)).setText(version_str);

                SpannableString code_str = new SpannableString("版本号\n" + getPackageManager().getPackageInfo(getPackageName(), 0).versionCode);
                code_str.setSpan(new StyleSpan(Typeface.BOLD), 0, 3, Spanned.SPAN_INCLUSIVE_INCLUSIVE);
                ((TextView) findViewById(R.id.app_version_code)).setText(code_str);

                String updateLog = ToolsUtil.getUpdateLog(this);
                ((TextView) findViewById(R.id.updatelog_view)).setText("\n更新细节：" + updateLog);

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
                StringUtil.setCopy(findViewById(R.id.updatelog_view), updateLog);

                //历史更新日志子页面（按版本分选项卡）
                findViewById(R.id.update_log_entry).setOnClickListener(v ->
                        startActivity(new Intent(this, UpdateLogActivity.class)));

                //应用内检查更新（进入页面自动检查，支持镜像切换）
                findViewById(R.id.check_update_entry).setOnClickListener(v ->
                        startActivity(new Intent(this, UpdateActivity.class)));
            } catch (PackageManager.NameNotFoundException e) {
                e.printStackTrace();
            }

            List<ImageView> developerAvaterViews = new ArrayList<>() {{
                add(findViewById(R.id.robinAvatar));
                add(findViewById(R.id.duduAvatar));
                add(findViewById(R.id.dadaAvatar));
                add(findViewById(R.id.moyeAvatar));
                add(findViewById(R.id.silentAvatar));
                add(findViewById(R.id.huanliAvatar));
                add(findViewById(R.id.jankAvatar));
            }};
            List<Integer> developerAvaters = new ArrayList<>() {{
                add(R.mipmap.avatar_robin);
                add(R.mipmap.avatar_dudu);
                add(-1);
                add(R.mipmap.avatar_moye);
                add(R.mipmap.avatar_silent);
                add(R.mipmap.avatar_huanli);
                add(R.mipmap.avatar_jank);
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

            for (int i = 0; i < developerAvaterViews.size(); i++) {
                int finalI = i;
                if (developerAvaters.get(i) != -1) try {
                    Glide.with(this).load(developerAvaters.get(i))
                            .transition(GlideUtil.getTransitionOptions())
                            .placeholder(R.mipmap.akari)
                            .apply(RequestOptions.circleCropTransform())
                            .diskCacheStrategy(DiskCacheStrategy.AUTOMATIC)
                            .into(developerAvaterViews.get(i));
                } catch (Exception ignored) {
                }


                developerCardList.get(i).setOnClickListener(view -> {
                    long uid = developerUidList.get(finalI);
                    if (uid == -1) return;
                    Intent intent = new Intent()
                            .setClass(this, UserInfoActivity.class)
                            .putExtra("mid", uid);
                    startActivity(intent);
                });
            }

            //分支维护者（cyq114514，mid 3493117674130401）：不打包静态头像，打开页面时从B站实时拉取，
            //昵称一并动态刷新；点击与其他开发者一致，进入其空间详情页
            MaterialCardView cyqCard = findViewById(R.id.cyq_card);
            ImageView cyqAvatarView = findViewById(R.id.cyqAvatar);
            TextView cyqNameView = findViewById(R.id.cyqName);
            cyqCard.setOnClickListener(view -> startActivity(new Intent(this, UserInfoActivity.class)
                    .putExtra("mid", 3493117674130401L)));
            CenterThreadPool.run(() -> {
                try {
                    UserInfo maintainer = UserInfoApi.getUserInfo(3493117674130401L);
                    if (maintainer == null || isDestroyed()) return;
                    runOnUiThread(() -> {
                        if (isDestroyed()) return;
                        if (!maintainer.name.isEmpty()) cyqNameView.setText(maintainer.name);
                        if (!maintainer.avatar.isEmpty()) {
                            Glide.with(this).load(GlideUtil.url(maintainer.avatar))
                                    .transition(GlideUtil.getTransitionOptions())
                                    .placeholder(R.mipmap.akari)
                                    .apply(RequestOptions.circleCropTransform())
                                    .diskCacheStrategy(DiskCacheStrategy.AUTOMATIC)
                                    .into(cyqAvatarView);
                        }
                    });
                } catch (Exception ignored) {
                    //拉取失败就保留 XML 里的静态昵称与占位头像，不影响页面其余部分
                }
            });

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
                } else {
                    eggClick_Dev++;
                    if (eggClick_Dev == 7) {
                        SharedPreferencesUtil.putBoolean("developer", true);
                        MsgUtil.showMsg("已启用开发者模式！");
                        eggClick_Dev = 0;
                    }
                }
            });

            View scrollView = findViewById(R.id.scrollView);
            scrollView.setFocusable(true);
            scrollView.setFocusableInTouchMode(true);
            scrollView.requestFocus();
        });

    }
}
