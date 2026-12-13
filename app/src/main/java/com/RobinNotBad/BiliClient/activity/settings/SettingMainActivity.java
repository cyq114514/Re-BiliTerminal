package com.RobinNotBad.BiliClient.activity.settings;

import android.annotation.SuppressLint;
import android.content.Intent;
import android.os.Build;
import android.os.Bundle;
import android.util.Log;
import android.view.View;

import com.RobinNotBad.BiliClient.R;
import com.RobinNotBad.BiliClient.activity.EchoCaveActivity;
import com.RobinNotBad.BiliClient.activity.base.InstanceActivity;
import com.RobinNotBad.BiliClient.activity.settings.login.AccountSwitchActivity;
import com.RobinNotBad.BiliClient.activity.settings.login.LoginActivity;
import com.RobinNotBad.BiliClient.activity.settings.login.SpecialLoginActivity;
import com.RobinNotBad.BiliClient.api.AppInfoApi;
import com.RobinNotBad.BiliClient.util.CenterThreadPool;
import com.RobinNotBad.BiliClient.util.MsgUtil;
import com.RobinNotBad.BiliClient.util.SharedPreferencesUtil;
import com.google.android.material.card.MaterialCardView;

public class SettingMainActivity extends InstanceActivity {

    //回声洞已读进度持久化在 egg_seen_count，翻页与重置都在 EchoCaveActivity 里

    private int refreshTutorialClick = 0;

    @SuppressLint({"MissingInflatedId", "InflateParams"})
    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);

        asyncInflate(R.layout.activity_setting_main, ((layoutView, id) -> {
            Log.e("debug", "进入设置页");

            allowRoundEdgeScroll(findViewById(R.id.scrollView));
            //搜索设置项
            MaterialCardView searchSetting = findViewById(R.id.searchSetting);
            if (getScreenProfile().roundUi && searchSetting.getChildCount() > 0) {
                // The card still owns the full hit target; only the label needs a compact bound.
                View searchLabel = searchSetting.getChildAt(0);
                android.view.ViewGroup.MarginLayoutParams params =
                        (android.view.ViewGroup.MarginLayoutParams) searchLabel.getLayoutParams();
                params.width = android.view.ViewGroup.LayoutParams.WRAP_CONTENT;
                params.setMarginStart(params.getMarginStart() + Math.round(getScreenProfile().widthPx * 0.07f));
                searchLabel.setLayoutParams(params);
            }
            searchSetting.setOnClickListener(view ->
                    startActivity(new Intent(this, SettingSearchActivity.class)));

            //查看登录信息
            MaterialCardView login_cookie = findViewById(R.id.login_cookie);
            login_cookie.setOnClickListener(view -> {
                Intent intent = new Intent();
                intent.setClass(this, SpecialLoginActivity.class);
                intent.putExtra("login", false);
                startActivity(intent);
            });

            //账号切换
            MaterialCardView accountSwitch = findViewById(R.id.account_switch);
            accountSwitch.setOnClickListener(view ->
                    startActivity(new Intent(this, AccountSwitchActivity.class)));

            //登录
            MaterialCardView login = findViewById(R.id.login);
            if (SharedPreferencesUtil.getLong("mid", 0) == 0) {
                login_cookie.setVisibility(View.GONE);
                accountSwitch.setVisibility(View.GONE);
                login.setVisibility(View.VISIBLE);
                login.setOnClickListener(view -> {
                    Intent intent = new Intent();
                    if (Build.VERSION.SDK_INT >= 19)
                        intent.setClass(this, LoginActivity.class);   //去扫码登录页面
                    else {
                        intent.setClass(this, SpecialLoginActivity.class);   //4.4以下系统去特殊登录页面
                        intent.putExtra("login", true);
                    }
                    startActivity(intent);
                });
            }

            //播放器选择
            MaterialCardView playerSetting = findViewById(R.id.playerSetting);
            playerSetting.setOnClickListener(view -> {
                Intent intent = new Intent();
                intent.setClass(this, SettingPlayerChooseActivity.class);
                startActivity(intent);
            });


            //内置播放器设置
            MaterialCardView clientPlayerSetting = findViewById(R.id.terminalPlayerSetting);
            clientPlayerSetting.setOnClickListener(view -> {
                Intent intent = new Intent();
                intent.setClass(this, SettingTerminalPlayerActivity.class);
                startActivity(intent);
            });

            //界面设置
            MaterialCardView uiSetting = findViewById(R.id.uiSetting);
            uiSetting.setOnClickListener(view -> {
                Intent intent = new Intent();
                intent.setClass(this, SettingUIActivity.class);
                startActivity(intent);
            });

            //qookie 主题设置（一级设置项，位于界面设置下方）
            MaterialCardView qookieThemeSetting = findViewById(R.id.qookieThemeSetting);
            if (qookieThemeSetting != null) qookieThemeSetting.setOnClickListener(view ->
                    startActivity(new Intent(this, SettingQookieThemeActivity.class)));

            // 菜单设置
            MaterialCardView menuSetting = findViewById(R.id.menuSetting);
            menuSetting.setOnClickListener(view -> startActivity(new Intent(this, SettingMenuActivity.class)));

            //偏好设置
            MaterialCardView prefSetting = findViewById(R.id.prefSetting);
            prefSetting.setOnClickListener(view -> {
                Intent intent = new Intent();
                intent.setClass(this, SettingPrefActivity.class);
                startActivity(intent);
            });

            //评论区设置
            MaterialCardView repliesSetting = findViewById(R.id.repliesSetting);
            repliesSetting.setOnClickListener(view -> {
                Intent intent = new Intent();
                intent.setClass(this, SettingRepliesActivity.class);
                startActivity(intent);
            });

            //评论区设置
            MaterialCardView infoSetting = findViewById(R.id.infoSetting);
            infoSetting.setOnClickListener(view -> {
                Intent intent = new Intent();
                intent.setClass(this, SettingInfoActivity.class);
                startActivity(intent);
            });

            //推荐与搜索
            findViewById(R.id.recommendSearchSetting).setOnClickListener(view ->
                    startActivity(new Intent(this, RecommendSearchSettingsActivity.class)));

            //下载与存储
            findViewById(R.id.downloadStorageSetting).setOnClickListener(view ->
                    startActivity(new Intent(this, DownloadStorageSettingsActivity.class)));

            //隐私与安全
            findViewById(R.id.privacySecuritySetting).setOnClickListener(view ->
                    startActivity(new Intent(this, PrivacySecuritySettingsActivity.class)));

            //设置导入 / 导出（测28）
            MaterialCardView backupSetting = findViewById(R.id.backupSetting);
            if (backupSetting != null) backupSetting.setOnClickListener(view ->
                    startActivity(new Intent(this, SettingBackupActivity.class)));

            //通知与后台
            findViewById(R.id.notificationBackgroundSetting).setOnClickListener(view ->
                    startActivity(new Intent(this, NotificationBackgroundSettingsActivity.class)));

            //实验性设置
            MaterialCardView laboratorySetting = findViewById(R.id.laboratory);
            //laboratorySetting.setVisibility(View.GONE);
            laboratorySetting.setOnClickListener(view -> {
                Intent intent = new Intent();
                intent.setClass(this, SettingLaboratoryActivity.class);
                startActivity(intent);
            });

            //关于
            MaterialCardView about = findViewById(R.id.about);
            about.setOnClickListener(view -> {
                Intent intent = new Intent();
                intent.setClass(this, AboutActivity.class);
                startActivity(intent);
            });

            //回声洞：长按打开翻页页——界面内左右滑动或按钮翻看用户投稿，看完的条不再重复
            //出现（进度持久化，存已读条数而非下标，防跨版本数组变长错位）；
            //「重置进度」入口常驻翻页页内，二次确认节奏沿用「清除教程进度」
            about.setOnLongClickListener(view -> {
                startActivity(new Intent(this, EchoCaveActivity.class));
                return true;
            });



            //清除教程进度
            MaterialCardView refreshTutorial = findViewById(R.id.refresh_tutorial);
            refreshTutorial.setOnClickListener(view -> {
                if (refreshTutorialClick++ > 0) {
                    refreshTutorialClick = 0;

                    for (int i = 0; i < getResources().getStringArray(R.array.tutorial_list).length; i++) {
                        SharedPreferencesUtil.removeValue("tutorial_ver_" + getResources().getStringArray(R.array.tutorial_list)[i]);
                    }

                    MsgUtil.showMsg("教程进度已清除");
                } else MsgUtil.showMsg("再点一次清除");
            });

            MaterialCardView test = findViewById(R.id.test);    //用于测试
            test.setVisibility(SharedPreferencesUtil.getBoolean("developer", false) ? View.VISIBLE : View.GONE);
            test.setOnClickListener(view -> {
                Intent intent = new Intent(this, TestActivity.class);
                startActivity(intent);
            });

            findViewById(R.id.scrollView).requestFocus();
        }));
    }
}