package com.RobinNotBad.BiliClient.activity.settings;

import android.content.Context;
import android.os.Bundle;

import com.RobinNotBad.BiliClient.activity.base.RefreshListActivity;
import com.RobinNotBad.BiliClient.activity.user.info.UserInfoActivity;
import com.RobinNotBad.BiliClient.adapter.SettingsAdapter;
import com.RobinNotBad.BiliClient.model.SettingSection;
import com.RobinNotBad.BiliClient.util.SharedPreferencesUtil;

import java.util.ArrayList;
import java.util.List;

/**
 * qookie 主题设置：顶部施工简介 + @qcumber100 作者卡片 + 播放器设置入口。
 *
 * <p>测30：所有播放器相关开关已收纳到 {@link SettingQookiePlayerActivity}，
 * 本页只做主题说明与入口，避免"简介、作者、播放器开关"混在一起。
 */
public class SettingQookieThemeActivity extends RefreshListActivity {

    /**
     * 主题简介（测29，按用户给定文案原样展示）：原「目前主题仍在施工，敬请期待」是 divider
     * 类型，只渲染成一条 1dp 横线，文案根本看不到；换成 text 行真正显示。
     */
    public static final String THEME_INTRO =
            "本主题仍处于施工阶段，目前仅支持播放器（别的还在优化，未落地），"
                    + "诚恳邀请所有圆屏用户参加测试，有任何问题或者建议请到@qcumber100任意动态评论区提出（私信容易被顶掉）。"
                    + "已落地的 qookie 功能：右缘弧形快捷入口（左滑呼出、表冠滚动、联动按键呼出、整体位置与名称字号可调、弹出动画）、"
                    + "时间/标题置顶、新私信不打断输入、tips 跑马灯。";

    /** qcumber100 的 B 站 mid，与关于页维护者卡片一致（见 AboutActivity）。 */
    public static final long AUTHOR_MID = 675069750L;

    public static List<SettingSection> buildSections(Context context) {
        List<SettingSection> list = new ArrayList<>();
        list.add(new SettingSection("title", "qookie 主题设置", "", "", ""));

        //顶部简介 + @qcumber100 卡片（左侧头像由 SettingsAdapter 按 avatarMid 实时加载）
        list.add(new SettingSection("text", "", "", THEME_INTRO, ""));
        SettingSection author = new SettingSection("open", "@qcumber100", UserInfoActivity.class.getName(),
                "点击进入个人主页 · 反馈请到 TA 的任意动态评论区（私信容易被顶掉）", "", AUTHOR_MID);
        author.avatarMid = AUTHOR_MID;
        list.add(author);

        //qookie 主题全局开关：置于作者卡片下方（用户要求"移到上一级、作者卡片下方"）。
        //仅作总许可——任何设备都能开，开启本身不默认打开任何具体样式；
        //菜单/私信/播放器等样式由各自设置页单独控制（默认关），非圆屏同样可用。
        //SettingsAdapter 的 "switch_qookie_global" 分支负责写入许可位。
        list.add(new SettingSection("switch_qookie_global", "启用 qookie 主题（测试）",
                SharedPreferencesUtil.PLAYER_QOOKIE_GLOBAL_ENABLE,
                "总开关，开启后可在下方各设置页按需启用具体样式（非圆屏同样可用）；"
                        + "开启本身不会默认打开菜单、私信或播放器样式", "false"));

        //测30：其余播放器相关设置收纳到此入口，点击进入 SettingQookiePlayerActivity
        list.add(new SettingSection("open", "播放器设置", SettingQookiePlayerActivity.class.getName(),
                "随心按钮 / 圆周按钮 / 更多菜单 / 布局与透明度等全部播放器相关设置", ""));

        //本轮：环形菜单样式设置 + 私信设置入口
        list.add(new SettingSection("open", "菜单样式", SettingQookieMenuActivity.class.getName(),
                "轮盘式 / 扇叶式、单击或双击触发、呼出灵敏度等环形菜单设置", ""));
        list.add(new SettingSection("open", "私信设置", SettingQookiePrivateMsgActivity.class.getName(),
                "长按发私信回到底部、滚动隐藏阈值等私信页设置", ""));
        list.add(new SettingSection("open", "页面样式", SettingQookiePageActivity.class.getName(),
                "屏幕正中滚动等页面样式设置", ""));

        return list;
    }

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        setPageName("qookie 主题设置");
        List<SettingSection> sections = buildSections(this);
        setAdapter(new SettingsAdapter(this, sections));
        scrollToSettingTitle(sections);
        setRefreshing(false);
    }
}
