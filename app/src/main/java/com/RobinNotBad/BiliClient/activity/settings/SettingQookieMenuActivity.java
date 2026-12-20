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
 * qookie 环形菜单设置（图纸 gen_wheel 轮盘式 / gen_fan 扇叶式，README ①）。
 *
 * <p>仅在 qookie 主题开启时，主菜单才会用环形布局。本页提供样式切换、按钮顺序、
 * 呼出是否遮盖内容、呼出灵敏度（数值项，题目旁显示默认值与当前值）。
 * 菜单样式用开关式（开=扇叶式、关=轮盘式），历史 int 值兼容：
 * 0=轮盘式(gen_wheel)、1=扇叶式(gen_fan)，消费端仍按 int 读取。
 * 交互固定为「仅点击跳转，长按不跳转、长按拖动只显示悬停按钮名」。
 */
public class SettingQookieMenuActivity extends RefreshListActivity {

    /** 呼出灵敏度默认值（dp）。 */
    public static final int SENSITIVITY_DEFAULT = 24;

    public static List<SettingSection> buildSections(Context context) {
        List<SettingSection> list = new ArrayList<>();
        list.add(new SettingSection("title", "菜单样式", "", "", ""));

        //菜单样式开关：与 MenuActivity 消费的 QOOKIE_MENU_ENABLE 一致，默认关。
        //需先在主设置页打开 qookie 主题（总许可），非圆屏同样可用；开启后主菜单改用环形轮盘。
        list.add(new SettingSection("switch", "启用 qookie 菜单样式",
                SharedPreferencesUtil.QOOKIE_MENU_ENABLE,
                "需先在「qookie 主题设置」打开主题总开关；开启后主菜单改用环形轮盘菜单（非圆屏同样可用），默认关",
                "false"));

        list.add(new SettingSection("divider",
                "环形菜单仅在开启 qookie 主题后用于主菜单。单页最多 8 个按钮，超出自动翻页。",
                "", "", ""));

        //本轮：按钮下方常驻显示名称（几何保证不重叠、不压中心；开后中心不再显示长按名）
        list.add(new SettingSection("switch", "按钮下方显示名称",
                SharedPreferencesUtil.QOOKIE_MENU_SHOW_LABELS,
                "开启后在每个按钮下方显示功能名称，名称自动错开不重叠；默认关", "false"));

        //A2：名称字号（sp），过大/过小自动夹取到 6~18
        list.add(new SettingSection("input_float", "名称字号",
                SharedPreferencesUtil.QOOKIE_MENU_LABEL_SP,
                "按钮下方名称的字号(sp)；默认 10，允许 6~18，超出自动夹取", "10"));

        //A2：名称轨道外扩（相对按钮环），过小会压按钮、过大越出屏幕，夹取 8~18
        list.add(new SettingSection("input_float", "名称轨道半径",
                SharedPreferencesUtil.QOOKIE_MENU_LABEL_RADIUS,
                "名称相对按钮环向外延伸的距离，默认 12；允许 8~18，超出自动夹取", "12"));

        //A5：表冠滚动菜单三种模式：关 / 滚动按钮 / 翻页
        SettingSection crownMode = new SettingSection("choose_dialog", "表冠滚动菜单",
                SharedPreferencesUtil.QOOKIE_MENU_CROWN_MODE,
                "表冠拨动菜单：关=不响应；滚动按钮=整盘绕中心旋转、按钮跟着转；翻页=切换菜单页。默认关", "0");
        crownMode.extra = new String[]{"关", "滚动按钮", "翻页"};
        crownMode.choiceValues = new int[]{0, 1, 2};
        list.add(crownMode);

        //表冠边缘刷新阈值：到列表顶/底后继续拨、累积像素量超过此值才触发刷新，
        //避免误触。默认 240（约 4~6 次拨动），越小越灵敏；越界自动夹取到 80~1200。
        list.add(new SettingSection("input_int", "表冠边缘刷新阈值",
                SharedPreferencesUtil.QOOKIE_CROWN_REFRESH_THRESHOLD,
                "滚到列表边缘后继续拨动、累积超过此值才触发刷新（像素）；默认 "
                        + SharedPreferencesUtil.CROWN_REFRESH_THRESHOLD_DEFAULT
                        + "，越小越灵敏，允许 "
                        + SharedPreferencesUtil.CROWN_REFRESH_THRESHOLD_MIN + "~"
                        + SharedPreferencesUtil.CROWN_REFRESH_THRESHOLD_MAX
                        + "，越界自动夹取",
                String.valueOf(SharedPreferencesUtil.CROWN_REFRESH_THRESHOLD_DEFAULT)));

        //测33：原「菜单页豁免界面边距」开关已移除——qookie 主题启用时菜单页自动豁免边距与 density。
        //样式：开关式（switch_int 读写 int，开=1 扇叶式 / 关=0 轮盘式），不再让用户手输数值。
        //消费端 MenuActivity 仍按 int 读取，历史存过 1 的用户仍正确显示扇叶式。
        list.add(new SettingSection("switch_int", "扇叶式菜单",
                SharedPreferencesUtil.QOOKIE_MENU_STYLE,
                "开 = 扇叶式（图纸 gen_fan）；关 = 轮盘式（图纸 gen_wheel）。默认关（轮盘式）", "0"));

        //按钮顺序：复用已有主菜单排序设置页（MENU_SORT 同时驱动轮盘按钮排列顺序）
        list.add(new SettingSection("open", "按钮顺序",
                com.RobinNotBad.BiliClient.activity.settings.SortSettingActivity.class.getName(),
                "调整轮盘/主菜单按钮的排列顺序，前 8 个按钮会按此顺序显示在环形菜单上", ""));

        //呼出隐藏页面内容（背景默认透明：默认关，不遮盖底层）
        list.add(new SettingSection("switch", "呼出时隐藏页面内容",
                SharedPreferencesUtil.QOOKIE_MENU_HIDE_CONTENT,
                "开启后呼出菜单遮盖底层内容；默认关=背景透明，底层内容仍可见", "false"));

        //呼出灵敏度（数值类：desc 同时给出默认值与当前值说明）
        list.add(new SettingSection("input_int", "呼出灵敏度",
                SharedPreferencesUtil.QOOKIE_MENU_SENSITIVITY,
                "滑动呼出的判定阈值，单位 dp；默认 " + SENSITIVITY_DEFAULT + "，越小越灵敏",
                String.valueOf(SENSITIVITY_DEFAULT)));
        return list;
    }

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        setPageName("菜单样式");
        List<SettingSection> sections = buildSections(this);
        setAdapter(new SettingsAdapter(this, sections));
        scrollToSettingTitle(sections);
        setRefreshing(false);
    }
}
