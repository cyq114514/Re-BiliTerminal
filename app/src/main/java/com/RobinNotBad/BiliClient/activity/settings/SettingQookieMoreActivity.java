package com.RobinNotBad.BiliClient.activity.settings;

import android.content.Context;
import android.os.Bundle;

import com.RobinNotBad.BiliClient.R;
import com.RobinNotBad.BiliClient.activity.base.RefreshListActivity;
import com.RobinNotBad.BiliClient.activity.player.QookieHudView;
import com.RobinNotBad.BiliClient.adapter.SettingsAdapter;
import com.RobinNotBad.BiliClient.model.SettingSection;
import com.RobinNotBad.BiliClient.util.SharedPreferencesUtil;

import java.util.ArrayList;
import java.util.List;

/**
 * qookie「更多」菜单设置：开关显示哪些按钮 + 调整顺序。
 *
 * <p>逻辑与「设置-菜单设置」一致：每项一个开关（显示/隐藏），底部一个入口进排序页。
 * 开关写独立 SP key（player_qookie_more_show_&lt;id&gt;，默认开），播放器初始化时
 * 按这些 key 组装隐藏串传给 QookieHudView。
 */
public class SettingQookieMoreActivity extends RefreshListActivity {

    /** 供播放器组装隐藏串时遍历的功能 id（与 QookieHudView.MORE_IDS 一致）。 */
    public static final String[] MORE_IDS_FOR_HOST = QookieHudView.MORE_IDS;

    /** 由功能 id 得到开关 SP key。 */
    public static String showKey(String id) {
        return "player_qookie_more_show_" + id;
    }

    public static List<SettingSection> buildSections(Context context) {
        List<SettingSection> list = new ArrayList<>();
        list.add(new SettingSection("title", "更多菜单设置", "", "", ""));
        list.add(new SettingSection("divider",
                "控制 qookie 圆盘展开「更多」时显示哪些功能，以及它们的排列顺序。",
                "", "", ""));

        String[] ids = QookieHudView.MORE_IDS;
        String[] names = QookieHudView.MORE_NAMES;
        boolean[] toggles = QookieHudView.MORE_IS_TOGGLE;
        for (int i = 0; i < ids.length; i++) {
            String group = toggles[i] ? "【开关】" : "【动作】";
            list.add(new SettingSection("switch", group + names[i], showKey(ids[i]),
                    "关闭后「更多」里不再显示此项", "true"));
        }

        list.add(new SettingSection("divider", "", "", "", ""));
        list.add(new SettingSection("choose_dialog", "展开列表显示位置",
                SharedPreferencesUtil.PLAYER_QOOKIE_MORE_SIDE,
                "展开「更多」时列表出现在屏幕左侧还是右侧（默认右侧）", "0",
                new String[]{"右侧", "左侧"}));
        list.add(new SettingSection("open", "调整按钮顺序",
                QookieMoreSortActivity.class.getName(),
                "拖动调整「更多」菜单里各功能的先后顺序", ""));
        return list;
    }

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        setPageName("更多菜单设置");
        List<SettingSection> sections = buildSections(this);
        SettingsAdapter adapter = new SettingsAdapter(this, sections);
        setAdapter(adapter);
        scrollToSettingTitle(sections);
        setRefreshing(false);
    }
}
