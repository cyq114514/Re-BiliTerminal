package com.RobinNotBad.BiliClient.activity.settings;

import android.content.Context;
import android.os.Bundle;

import com.RobinNotBad.BiliClient.activity.base.RefreshListActivity;
import com.RobinNotBad.BiliClient.adapter.SettingsAdapter;
import com.RobinNotBad.BiliClient.model.SettingSection;
import com.RobinNotBad.BiliClient.util.ScreenProfile;
import com.RobinNotBad.BiliClient.util.SharedPreferencesUtil;

import java.util.ArrayList;
import java.util.List;

/**
 * qookie 页面样式设置：
 * <ul>
 *   <li>屏幕正中滚动：所有列表页从屏幕正中间开始、末项也能滚到屏幕正中。</li>
 * </ul>
 * 随滚动刷新按钮已整体移除，下拉刷新保留。视频卡片封面样式开关已按需求移到「设置 → 界面设置」。
 * 改后重进对应页面生效。
 */
public class SettingQookiePageActivity extends RefreshListActivity {

    public static List<SettingSection> buildSections(Context context) {
        List<SettingSection> list = new ArrayList<>();
        list.add(new SettingSection("title", "页面样式", "", "", ""));
        list.add(new SettingSection("divider",
                "以下为 qookie 页面样式，改后重进对应页面生效。", "", "", ""));
        list.add(new SettingSection("switch", "显示页面文案",
                SharedPreferencesUtil.PAGE_ECHO_TIPS,
                "显示部分页面的回声洞文案。默认关闭，关闭后收起文案留白；重新进入页面后生效。", "false"));
        list.add(new SettingSection("switch", "列表上下内缩",
                SharedPreferencesUtil.SCREEN_CENTER_SCROLL_ENABLE,
                "开启后列表上下各留一点内缩，首尾卡片可完整滚入屏幕；未手动设置时仅圆屏开启页面文案后自动内缩",
                Boolean.toString(SharedPreferencesUtil.pageEchoTipsEnabled() && ScreenProfile.isRoundUi(context))));
        list.add(new SettingSection("input_int", "上下内缩距离",
                SharedPreferencesUtil.SCREEN_CENTER_GAP_DP,
                "单位 dp，列表上下固定内缩距离；默认 40，与圆屏安全区独立；改后重进页面生效", "40"));

        //测37+：右缘快捷面板设置已分离为独立入口 SettingQookieQuickPanelActivity，
        //本页只保留页面样式相关设置。
        return list;
    }

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        setPageName("页面样式");
        List<SettingSection> sections = buildSections(this);
        setAdapter(new SettingsAdapter(this, sections));
        scrollToSettingTitle(sections);
        setRefreshing(false);
    }
}
