package com.RobinNotBad.BiliClient.activity.settings;

import android.app.Activity;
import android.content.Context;

import com.RobinNotBad.BiliClient.R;
import com.RobinNotBad.BiliClient.model.SettingSection;

import java.util.List;

/** 首页和搜索共用的目的地。只保存构建方法，进入搜索时才读取各页条目。 */
final class SettingsNavigation {
    private SettingsNavigation() {}

    interface Sections {
        List<SettingSection> build(Context context);
    }

    static final class Page {
        final int card;
        final String title;
        final String summary;
        final Class<? extends Activity> target;
        final Sections sections;

        Page(int card, String title, String summary, Class<? extends Activity> target, Sections sections) {
            this.card = card;
            this.title = title;
            this.summary = summary;
            this.target = target;
            this.sections = sections;
        }

        Page(String title, Class<? extends Activity> target, Sections sections) {
            this(0, title, "", target, sections);
        }
    }

    // 账号和开发者入口依赖当前状态，仅在首页绑定。嵌套页不再占用首页卡片。
    static final Page[] PAGES = {
            new Page(R.id.playerSetting, "选择播放器", "默认清晰度、移动数据与 Wi-Fi",
                    SettingPlayerChooseActivity.class, null),
            new Page(R.id.terminalPlayerSetting, "内置播放器设置", "手势、弹幕、字幕、番剧与解码",
                    SettingTerminalPlayerActivity.class, SettingTerminalPlayerActivity::buildSections),
            new Page(R.id.uiSetting, "界面设置", "缩放、圆屏、表冠、主题与壁纸",
                    SettingUIActivity.class, null),
            new Page(R.id.menuSetting, "菜单设置", "显示、排序与启动首页",
                    SettingMenuActivity.class, null),
            new Page(R.id.qookieThemeSetting, "qookie 主题设置", "总开关与菜单、播放器等独立样式",
                    SettingQookieThemeActivity.class, SettingQookieThemeActivity::buildSections),
            new Page(R.id.prefSetting, "偏好设置", "按键、动画、启动与断网恢复",
                    SettingPrefActivity.class, SettingPrefActivity::buildSections),
            new Page(R.id.privacySecuritySetting, "隐私与安全", "浏览记录、密码锁与图标伪装",
                    PrivacySecuritySettingsActivity.class, PrivacySecuritySettingsActivity::buildSections),
            new Page(R.id.recommendSearchSetting, "推荐与搜索", "推荐来源、屏蔽与搜索排序",
                    RecommendSearchSettingsActivity.class, RecommendSearchSettingsActivity::buildSections),
            new Page(R.id.infoSetting, "详情页设置", "视频与专栏详情",
                    SettingInfoActivity.class, SettingInfoActivity::buildSections),
            new Page(R.id.repliesSetting, "评论区设置", "昵称、铭牌、长按、数量与分页",
                    SettingRepliesActivity.class, SettingRepliesActivity::buildSections),
            new Page(R.id.notificationBackgroundSetting, "通知与后台", "消息提醒与熄屏播放",
                    NotificationBackgroundSettingsActivity.class, NotificationBackgroundSettingsActivity::buildSections),
            new Page(R.id.downloadStorageSetting, "下载与存储", "缓存、图片路径与空间占用",
                    DownloadStorageSettingsActivity.class, DownloadStorageSettingsActivity::buildSections),
            new Page(R.id.backupSetting, "设置导入导出", "备份与恢复。请勿分享含登录信息的文件",
                    SettingBackupActivity.class, null),
            new Page(R.id.laboratory, "实验室", "网络重试与诊断。调试日志可能含隐私",
                    SettingLaboratoryActivity.class, SettingLaboratoryActivity::buildSections),
            new Page(R.id.about, "关于", "版本、更新与开源信息", AboutActivity.class, null),
            new Page("qookie 播放器设置", SettingQookiePlayerActivity.class, SettingQookiePlayerActivity::buildSections),
            new Page("qookie 私信设置", SettingQookiePrivateMsgActivity.class, SettingQookiePrivateMsgActivity::buildSections),
            new Page("qookie 菜单样式", SettingQookieMenuActivity.class, SettingQookieMenuActivity::buildSections),
            new Page("qookie 页面样式", SettingQookiePageActivity.class, SettingQookiePageActivity::buildSections),
            new Page("qookie 右缘快捷面板", SettingQookieQuickPanelActivity.class, SettingQookieQuickPanelActivity::buildSections),
            new Page("qookie 更多菜单设置", SettingQookieMoreActivity.class, SettingQookieMoreActivity::buildSections)
    };
}
