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
        list.add(new SettingSection("switch", "屏幕正中滚动",
                SharedPreferencesUtil.SCREEN_CENTER_SCROLL_ENABLE,
                "开启后首卡上边缘/末卡下边缘可滚到屏幕正中；默认开", "true"));
        list.add(new SettingSection("input_int", "正中滚动上下留白",
                SharedPreferencesUtil.SCREEN_CENTER_GAP_DP,
                "单位 dp，调整卡片边缘距屏幕正中的留白；若下方空白过大可调小或填 0；默认 0，改后重进页面生效", "0"));
        list.add(new SettingSection("switch", "渐隐黑豁免界面边距",
                SharedPreferencesUtil.TITLEBAR_FADE_PADDING_EXEMPT,
                "开启后顶部渐隐黑遮罩铺满屏幕宽度，不受「界面边距控制」内缩影响；默认关", "false"));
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
