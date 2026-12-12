package com.RobinNotBad.BiliClient.activity.settings;

import android.content.Context;
import android.os.Bundle;

import com.RobinNotBad.BiliClient.activity.base.RefreshListActivity;
import com.RobinNotBad.BiliClient.adapter.SettingsAdapter;
import com.RobinNotBad.BiliClient.model.SettingSection;
import com.RobinNotBad.BiliClient.util.SharedPreferencesUtil;

import java.util.ArrayList;
import java.util.List;

/**
 * qookie 页面样式设置：
 * <ul>
 *   <li>随滚动刷新按钮：下拉刷新页顶部的刷新 chip 是否显示。</li>
 *   <li>屏幕正中滚动：所有列表页从屏幕正中间开始、末项也能滚到屏幕正中。</li>
 * </ul>
 * 视频卡片封面样式开关已按需求移到「设置 → 界面设置」。改后重进对应页面生效。
 */
public class SettingQookiePageActivity extends RefreshListActivity {

    public static List<SettingSection> buildSections(Context context) {
        List<SettingSection> list = new ArrayList<>();
        list.add(new SettingSection("title", "页面样式", "", "", ""));
        list.add(new SettingSection("divider",
                "以下为 qookie 页面样式，改后重进对应页面生效。", "", "", ""));
        list.add(new SettingSection("switch", "随滚动刷新按钮",
                SharedPreferencesUtil.REFRESH_SCROLL_BUTTON_ENABLE,
                "推荐、设置、评论等下拉刷新页顶部，是否显示随页面滚动的刷新按钮；默认开", "true"));
        list.add(new SettingSection("switch", "屏幕正中滚动",
                SharedPreferencesUtil.SCREEN_CENTER_SCROLL_ENABLE,
                "开启后所有列表页从屏幕正中间开始滚动，最下方内容也能滚到屏幕正中间；默认开", "true"));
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
