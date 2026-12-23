package com.RobinNotBad.BiliClient.activity.settings;

import android.content.Context;
import android.os.Bundle;

import com.RobinNotBad.BiliClient.R;
import com.RobinNotBad.BiliClient.activity.player.QookieHudView;
import com.RobinNotBad.BiliClient.adapter.SettingsAdapter;
import com.RobinNotBad.BiliClient.model.SettingSection;
import com.RobinNotBad.BiliClient.util.SharedPreferencesUtil;

import java.util.ArrayList;
import java.util.List;

/**
 * 播放器设置（测30）：把 qookie 主题设置页里所有播放器相关开关收纳到本页。
 * 由「qookie 主题设置 → 播放器设置」入口进入；主题页本身只留简介与作者卡片。
 */
public class SettingQookiePlayerActivity extends GroupedSettingsActivity {

    public static List<SettingSection> buildSections(Context context) {
        List<SettingSection> list = new ArrayList<>();
        //测42：删除空的「播放器设置」标题卡片（下面没有归属的设置项）。
        //qookie 主题全局开关已移到上一级「qookie 主题设置」页、作者卡片下方（用户要求），
        //本页只保留具体播放器设置项，不再重复该开关。

        //启用开关（本轮）：单独一组，状态由 PLAYER_UI_STYLE 派生（2=启用 qookie 表盘 / 0=新版控制栏），
        //不设独立 boolean 键，避免双写源不一致；写入走 RoundQookie.setStyle，不碰主题总许可。
        //必须归属某个 title 分组，否则 GroupedSettingsActivity.groupSettings 会丢弃首 title 前的项。
        list.add(new SettingSection("title", "启用", "", "", ""));
        list.add(new SettingSection("switch_player_qookie", "启用 qookie 播放器样式",
                SharedPreferencesUtil.PLAYER_UI_STYLE,
                "开启=圆形表盘 HUD，关闭=新版悬浮控制栏；与「内置播放器设置」的控制栏样式三选一联动（同一设置）。改后重进播放页生效",
                "0"));

        //随心按钮：只展示「可选择」的功能，choiceValues 把展示下标映射回历史存储下标
        String[] plusActions = QookieHudView.selectablePlusLabels();
        int[] plusValues = QookieHudView.SELECTABLE_PLUS_VALUES;

        list.add(new SettingSection("title", "随心按钮", "", "", ""));
        list.add(new SettingSection("text", "点下方四项弹窗选择功能。", "", "", ""));
        //左上按钮为第4个随心按钮，默认退出播放（用户更正）
        SettingSection left = new SettingSection("choose_dialog", "左上随心按钮功能", SharedPreferencesUtil.PLAYER_QOOKIE_PLUS_LEFT,
                "左上角按钮点击后执行的功能；默认退出播放",
                String.valueOf(QookieHudView.DEFAULT_PLUS_ACTION_LEFT), plusActions);
        left.choiceValues = plusValues;
        list.add(left);
        list.add(new SettingSection("switch", "显示左上随心按钮", SharedPreferencesUtil.PLAYER_QOOKIE_PLUS_LEFT_ENABLE,
                "关闭后左上角随心按钮不再显示", "true"));
        //测29：三个随心按钮功能改弹窗式选择（choose_dialog），点击弹出单选框，页面不再内联展开多选项
        SettingSection top = new SettingSection("choose_dialog", "右上随心按钮功能", SharedPreferencesUtil.PLAYER_QOOKIE_PLUS_TOP,
                "右上角加号点击后执行的功能；默认弹幕开关",
                String.valueOf(QookieHudView.DEFAULT_PLUS_ACTION), plusActions);
        top.choiceValues = plusValues;
        list.add(top);
        list.add(new SettingSection("switch", "显示右上随心按钮", SharedPreferencesUtil.PLAYER_QOOKIE_PLUS_TOP_ENABLE,
                "关闭后右上角加号不再显示", "true"));
        SettingSection bottom = new SettingSection("choose_dialog", "左下随心按钮功能", SharedPreferencesUtil.PLAYER_QOOKIE_PLUS_BOTTOM,
                "左下角加号点击后执行的功能；默认倍速",
                String.valueOf(QookieHudView.DEFAULT_PLUS_ACTION_BOTTOM), plusActions);
        bottom.choiceValues = plusValues;
        list.add(bottom);
        list.add(new SettingSection("switch", "显示左下随心按钮", SharedPreferencesUtil.PLAYER_QOOKIE_PLUS_BOTTOM_ENABLE,
                "关闭后左下角加号不再显示", "true"));
        SettingSection right = new SettingSection("choose_dialog", "右下随心按钮功能", SharedPreferencesUtil.PLAYER_QOOKIE_PLUS_RIGHT,
                "右下角按钮（默认展开更多菜单）点击后执行的功能",
                String.valueOf(QookieHudView.DEFAULT_PLUS_ACTION_RIGHT), plusActions);
        right.choiceValues = plusValues;
        list.add(right);
        list.add(new SettingSection("switch", "显示右下随心按钮", SharedPreferencesUtil.PLAYER_QOOKIE_PLUS_RIGHT_ENABLE,
                "关闭后右下角加号不再显示", "true"));
        list.add(new SettingSection("switch", "显示左侧锁定按钮", SharedPreferencesUtil.PLAYER_QOOKIE_LOCK_ENABLE,
                "关闭后圆盘左侧锁头按钮不再显示", "true"));
        //随心按钮绑定「进度快进/快退」后，左侧展开的两个按钮每次跳转的秒数。
        //与原版「双击快进快退」共用同一设置项，改这里两处同时生效。
        list.add(new SettingSection("input_int", "进度快进/快退秒数", "player_doubletap_seek_seconds",
                "随心按钮绑定「进度快进/快退」后，左侧展开的两个按钮每次跳转的秒数；与原版双击快进共用", "10"));

        list.add(new SettingSection("title", "布局与外观", "", "", ""));
        list.add(new SettingSection("open", "圆盘布局编辑器", QookieLayoutEditorActivity.class.getName(),
                "在圆盘上拖动换位，保留随心按钮的功能绑定", ""));
        list.add(new SettingSection("open", "更多菜单设置", SettingQookieMoreActivity.class.getName(),
                "控制展开「更多」时显示哪些按钮（旋转/弹幕/清晰度/分P 等）及其排列顺序", ""));
        list.add(new SettingSection("choose", "点击顶部标题操作", SharedPreferencesUtil.PLAYER_QOOKIE_CAP_ACTION,
                "点击顶部时间/电量胶囊时执行：无动作 / 退出播放页(返回) / 弹出视频详细信息；默认退出",
                String.valueOf(QookieHudView.CAP_EXIT), new String[]{"无", "退出", "视频详细信息"}));
        list.add(new SettingSection("input_int", "按钮背景透明度", SharedPreferencesUtil.PLAYER_QOOKIE_BG_ALPHA,
                "0~100，100=完全不透明，0=全透明；改后重进播放页生效", "100"));
        //本轮：按钮所在轨道半径可调（图纸单位，圆屏半径 175），下限保更多槽间距/进度条不挤，上限不越圆屏，夹取 140~150
        list.add(new SettingSection("input_float", "按钮轨道半径", SharedPreferencesUtil.PLAYER_QOOKIE_ORBIT_RADIUS,
                "圆盘按钮所在轨道半径（图纸单位，圆屏半径 175）；默认 148，允许 140~150，超出范围无法保存；改后重进播放页生效", "148"));
        list.add(new SettingSection("switch", "图标颜色随主题色", SharedPreferencesUtil.PLAYER_QOOKIE_ICON_FOLLOW_THEME,
                "开启=图标用主题色；关闭=白色。改后重进播放页生效", "true"));

        return list;
    }

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        setPageName("播放器设置");
        List<SettingSection> sections = groupSettings(buildSections(this));
        setAdapter(new SettingsAdapter(this, sections));
        scrollToSettingTitle(sections);
        setRefreshing(false);
    }
}
