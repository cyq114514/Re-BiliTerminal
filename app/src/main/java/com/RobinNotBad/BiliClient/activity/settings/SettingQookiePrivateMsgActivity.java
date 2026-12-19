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

    /** 新私信「在底部」跟随阈值默认值（dp）：距底部这个距离内来新消息会自动跳到底。 */
    public static final int FOLLOW_BOTTOM_THRESHOLD_DEFAULT = 60;

    public static List<SettingSection> buildSections(Context context) {
        List<SettingSection> list = new ArrayList<>();
        list.add(new SettingSection("title", "私信设置", "", "", ""));

        //私信样式开关：与 PrivateMsgActivity 消费的 QOOKIE_PM_COMPOSE_ENABLE 一致，默认关。
        //需先在主设置页打开 qookie 主题（总许可），非圆屏同样可用；开启后私信页显示弓形输入样式。
        list.add(new SettingSection("switch", "启用 qookie 私信样式",
                SharedPreferencesUtil.QOOKIE_PM_COMPOSE_ENABLE,
                "需先在「qookie 主题设置」打开主题总开关；开启后私信页显示图纸弓形输入样式（非圆屏同样可用），默认关",
                "false"));

        list.add(new SettingSection("divider",
                "仅在开启 qookie 主题、私信页显示图纸弓形样式时生效。", "", "", ""));

        //测33：原「私信页豁免界面边距」开关已移除——qookie 主题启用时私信页自动豁免边距与 density。
        list.add(new SettingSection("switch", "长按发私信回到底部",
                SharedPreferencesUtil.QOOKIE_PM_LONG_PRESS_BOTTOM,
                "收起态长按「发私信」弓形键回到最新消息；默认开", "true"));

        list.add(new SettingSection("input_int", "按钮隐藏滚动阈值",
                SharedPreferencesUtil.QOOKIE_PM_HIDE_THRESHOLD_DP,
                "累计滚动多少 dp 才隐藏发私信键，避免轻微滚动误触发；默认 "
                        + HIDE_THRESHOLD_DEFAULT + "，越大越迟钝",
                String.valueOf(HIDE_THRESHOLD_DEFAULT)));

        list.add(new SettingSection("input_int", "跳转底部触发阈值",
                SharedPreferencesUtil.QOOKIE_PM_FOLLOW_BOTTOM_THRESHOLD_DP,
                "距底部多少 dp 内来新私信会自动跳到底部，避免正中留白导致「明明在底部却不跳」；默认 "
                        + FOLLOW_BOTTOM_THRESHOLD_DEFAULT + "，设 0 为严格贴底才跳",
                String.valueOf(FOLLOW_BOTTOM_THRESHOLD_DEFAULT)));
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
