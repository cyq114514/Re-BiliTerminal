package com.RobinNotBad.BiliClient.activity.settings;

import android.os.Bundle;

import com.RobinNotBad.BiliClient.activity.base.RefreshListActivity;
import com.RobinNotBad.BiliClient.adapter.SettingsAdapter;
import com.RobinNotBad.BiliClient.model.SettingSection;
import com.RobinNotBad.BiliClient.util.SharedPreferencesUtil;

import java.util.ArrayList;
import java.util.List;

public class SettingQookieMenuActivity extends RefreshListActivity {
    static List<SettingSection> buildSections() {
        List<SettingSection> list = new ArrayList<>();
        list.add(new SettingSection("title", "菜单样式", "", "", ""));
        list.add(new SettingSection("switch", "启用环形菜单",
                SharedPreferencesUtil.QOOKIE_MENU_ENABLE,
                "默认关闭。仅在圆屏布局和 qookie 主题同时开启时生效。点圆心可回到原菜单。", "false"));
        list.add(new SettingSection("input_int", "环形菜单样式",
                SharedPreferencesUtil.QOOKIE_MENU_STYLE,
                "0＝轮盘式，1＝扇叶式。默认 0。", "0"));
        list.add(new SettingSection("open", "按钮顺序",
                SortSettingActivity.class.getName(), "轮盘和原菜单共用排序。", ""));
        return list;
    }

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        setPageName("菜单样式");
        List<SettingSection> sections = buildSections();
        setAdapter(new SettingsAdapter(this, sections));
        scrollToSettingTitle(sections);
        setRefreshing(false);
    }
}
