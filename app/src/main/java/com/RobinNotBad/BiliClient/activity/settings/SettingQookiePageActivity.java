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

        //测37：右缘左滑 qookie 弧形快捷面板（替换旧 2×2 快捷操作）
        list.add(new SettingSection("divider", "", "", "", ""));
        list.add(new SettingSection("title", "右缘快捷面板", "", "", ""));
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
        setPageName("页面样式");
        List<SettingSection> sections = buildSections(this);
        setAdapter(new SettingsAdapter(this, sections));
        scrollToSettingTitle(sections);
        setRefreshing(false);
    }
}
