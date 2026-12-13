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
 * qookie 私信设置（README ⑥）。
 *
 * <p>把私信页两项可配置行为集中到这里：长按「发私信」回到底部、发私信键滚动隐藏阈值。
 * 数值类设置项在题目旁同时显示默认值与当前值（README §三）。
 */
public class SettingQookiePrivateMsgActivity extends RefreshListActivity {

    /** 滚动隐藏阈值默认值（dp），与 PrivateMsgActivity 的回退默认一致。 */
    public static final int HIDE_THRESHOLD_DEFAULT = 48;

    public static List<SettingSection> buildSections(Context context) {
        List<SettingSection> list = new ArrayList<>();
        list.add(new SettingSection("title", "私信设置", "", "", ""));
        list.add(new SettingSection("divider",
                "仅在圆屏布局且启用 Qookie 主题时可使用弓形输入。", "", "", ""));
        list.add(new SettingSection("switch", "启用弓形私信输入",
                SharedPreferencesUtil.QOOKIE_PM_COMPOSE_ENABLE, "关闭时保持经典私信界面", "false"));

        list.add(new SettingSection("switch", "长按发私信回到底部",
                SharedPreferencesUtil.QOOKIE_PM_LONG_PRESS_BOTTOM,
                "收起态长按「发私信」弓形键回到最新消息；默认开", "true"));

        list.add(new SettingSection("input_int", "按钮隐藏滚动阈值",
                SharedPreferencesUtil.QOOKIE_PM_HIDE_THRESHOLD_DP,
                "累计滚动多少 dp 才隐藏发私信键，避免轻微滚动误触发；默认 "
                        + HIDE_THRESHOLD_DEFAULT + "，有效范围 1～240",
                String.valueOf(HIDE_THRESHOLD_DEFAULT)));
        return list;
    }

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        setPageName("私信设置");
        List<SettingSection> sections = buildSections(this);
        setAdapter(new SettingsAdapter(this, sections));
        scrollToSettingTitle(sections);
        setRefreshing(false);
    }
}
