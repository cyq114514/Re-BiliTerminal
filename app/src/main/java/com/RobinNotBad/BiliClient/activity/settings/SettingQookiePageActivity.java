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
 *   <li>列表上下内缩：仅用于圆屏设备的 Qookie 主题。</li>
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
        list.add(new SettingSection("switch", "列表上下内缩",
                SharedPreferencesUtil.SCREEN_CENTER_SCROLL_ENABLE,
                "仅在圆屏设备且启用 Qookie 主题时生效。开启后列表上下留出内缩；默认关", "false"));
        list.add(new SettingSection("input_int", "上下内缩距离",
                SharedPreferencesUtil.SCREEN_CENTER_GAP_DP,
                "单位 dp，列表上下固定内缩距离；内容可完整滚入不被裁切、供页眉页尾提示留位，默认 40；改后重进页面生效", "40"));

        //渐隐黑豁免界面边距开关已移到「设置 → 界面设置」顶栏渐隐黑下方，且不再要求 qookie 前置条件。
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
