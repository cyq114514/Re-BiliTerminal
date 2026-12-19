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
 * qookie 右缘快捷面板设置（从「页面样式」中分离出来的独立入口）。
 *
 * <p>承载右缘左滑弧形快捷面板的全部开关与调节项：启用、呼出灵敏度、面板大小、
 * 按钮名称、水平偏移、名称字号与功能自定义。改后返回页面即生效。
 */
public class SettingQookieQuickPanelActivity extends RefreshListActivity {

    public static List<SettingSection> buildSections(Context context) {
        List<SettingSection> list = new ArrayList<>();
        list.add(new SettingSection("title", "右缘快捷面板", "", "", ""));
        list.add(new SettingSection("divider",
                "以下为 qookie 右缘弧形快捷面板设置，改后返回页面即生效。", "", "", ""));
        //测37：右缘左滑 qookie 弧形快捷面板（替换旧 2×2 快捷操作）
        list.add(new SettingSection("switch", "启用快捷面板",
                SharedPreferencesUtil.QOOKIE_QUICK_ENABLE,
                "从右边缘左滑打开弧形快捷面板；默认关以减少误触，返回页面即生效", "false"));
        list.add(new SettingSection("input_int", "呼出灵敏度",
                SharedPreferencesUtil.QOOKIE_QUICK_SENSITIVITY,
                "触发所需最小横向滑动距离(dp)，越小越灵敏，默认 70；返回页面即生效", "70"));
        list.add(new SettingSection("input_int", "面板大小",
                SharedPreferencesUtil.QOOKIE_QUICK_SIZE,
                "按钮与弧线缩放百分比(60~160)，100 为基准，默认 100；返回页面即生效", "100"));
        list.add(new SettingSection("switch", "显示按钮名称",
                SharedPreferencesUtil.QOOKIE_QUICK_LABELS,
                "显示功能名称；默认开，返回页面即生效", "true"));
        list.add(new SettingSection("input_int", "水平位置偏移",
                SharedPreferencesUtil.QOOKIE_QUICK_OFFSET_X,
                "单位 dp，正数右移、负数左移，0 为默认，范围 -80~80 保证按钮不出屏；返回页面即生效", "0"));
        list.add(new SettingSection("input_int", "名称字号",
                SharedPreferencesUtil.QOOKIE_QUICK_LABEL_SP,
                "按钮名称文字大小(sp)，默认 11，范围 8~24；返回页面即生效", "11"));
        list.add(new SettingSection("open", "自定义功能",
                QookieQuickActionsActivity.class.getName(),
                "选择面板里显示哪些功能（返回/菜单/刷新/回顶/关软件/各页面入口）", ""));
        return list;
    }

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        setPageName("右缘快捷面板");
        List<SettingSection> sections = buildSections(this);
        setAdapter(new SettingsAdapter(this, sections));
        scrollToSettingTitle(sections);
        setRefreshing(false);
    }
}
