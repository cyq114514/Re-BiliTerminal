package com.RobinNotBad.BiliClient.activity.settings;

import android.os.Bundle;

import com.RobinNotBad.BiliClient.activity.base.RefreshListActivity;
import com.RobinNotBad.BiliClient.activity.player.QookieHudView;
import com.RobinNotBad.BiliClient.adapter.SettingsAdapter;
import com.RobinNotBad.BiliClient.model.SettingSection;

import java.util.ArrayList;
import java.util.List;

/**
 * qookie 圆盘「按钮名称对照表」：列出全部圆周按钮 id / 显示名 / 默认功能，
 * 供「按钮显示顺序」输入框参考（一定要全，不落下任何按钮）。
 * 本页条目全部为不可修改的说明项（type=title/divider），仅作展示。
 */
public class QookieButtonReferenceActivity extends RefreshListActivity {

    public static List<SettingSection> buildSections() {
        List<SettingSection> list = new ArrayList<>();
        list.add(new SettingSection("title", "圆周按钮名称对照表", "", "", ""));
        list.add(new SettingSection("title", "顺序串用英文 id，逗号分隔；留空=全部按钮默认显示。", "", "", ""));
        String[] ids = QookieHudView.BUTTON_IDS;
        String[] names = QookieHudView.BUTTON_NAMES;
        String[] funcs = {
                "返回上一级", "随心按钮（默认弹幕开关，可自定义）",
                "随心按钮（默认展开更多菜单，可自定义）", "音量+",
                "播放/暂停（长按呼出定时关闭）", "音量-",
                "随心按钮（默认倍速，可自定义）", "锁定屏幕"
        };
        //说明条目用 title 类型（DividerHolder 只画横线、不绑文字，本页用它导致"全是横线没字"）
        for (int i = 0; i < ids.length; i++) {
            list.add(new SettingSection("title",
                    (i + 1) + ". " + ids[i] + "  ——  " + names[i] + "（" + funcs[i] + "）", "", "", ""));
        }
        //只列真正可绑定的功能值（已剔除音量+/-、返回、播放/快进/快退、锁定等无用对照）。
        //id 用 SELECTABLE_PLUS_VALUES 里的真实下标，避免与 PLUS_ACTIONS 下标错位误导用户。
        list.add(new SettingSection("title", "随心按钮可绑定的功能值", "", "", ""));
        int[] values = QookieHudView.SELECTABLE_PLUS_VALUES;
        String[] labels = QookieHudView.selectablePlusLabels();
        for (int i = 0; i < values.length; i++) {
            list.add(new SettingSection("title", values[i] + " = " + labels[i], "", "", ""));
        }
        return list;
    }

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        setPageName("按钮名称对照表");
        List<SettingSection> sections = buildSections();
        SettingsAdapter adapter = new SettingsAdapter(this, sections);
        setAdapter(adapter);
        scrollToSettingTitle(sections);
        setRefreshing(false);
    }
}
