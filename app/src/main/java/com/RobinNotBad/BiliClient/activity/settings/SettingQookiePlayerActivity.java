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
        //qookie 主题全局开关：开启需圆屏/圆屏适配，联动播放器样式
        list.add(new SettingSection("switch_qookie_global", "启用 qookie 主题（测试）",
                SharedPreferencesUtil.PLAYER_QOOKIE_GLOBAL_ENABLE,
                "开启后自动把播放器样式切换为 qookie；仅圆屏设备或已打开圆屏适配时可用", "false"));
        list.add(new SettingSection("divider", context.getString(R.string.desc_qookie_global_intro), "", "", ""));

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
        list.add(new SettingSection("input_string", "圆周按钮显示顺序", SharedPreferencesUtil.PLAYER_QOOKIE_BUTTON_ORDER,
                "英文 id 逗号分隔，决定圆周按钮的显示与顺序；留空=全部按钮按默认顺序显示。点下方「按钮名称对照表」查看全部 id",
                ""));
        list.add(new SettingSection("open", "按钮名称对照表", QookieButtonReferenceActivity.class.getName(),
                "列出全部圆周按钮 id / 名称 / 默认功能，填顺序串前先看这里", ""));
        list.add(new SettingSection("open", "更多菜单设置", SettingQookieMoreActivity.class.getName(),
                "控制展开「更多」时显示哪些按钮（旋转/弹幕/清晰度/分P 等）及其排列顺序", ""));
        list.add(new SettingSection("choose", "点击顶部标题操作", SharedPreferencesUtil.PLAYER_QOOKIE_CAP_ACTION,
                "点击顶部时间/电量胶囊时执行：无动作 / 退出播放页(返回) / 弹出视频详细信息；默认退出",
                String.valueOf(QookieHudView.CAP_EXIT), new String[]{"无", "退出", "视频详细信息"}));
        list.add(new SettingSection("input_int", "按钮背景透明度", SharedPreferencesUtil.PLAYER_QOOKIE_BG_ALPHA,
                "0~100，100=完全不透明，0=全透明；改后重进播放页生效", "100"));
        list.add(new SettingSection("switch", "图标颜色随主题色",
                SharedPreferencesUtil.PLAYER_QOOKIE_ICON_FOLLOW_THEME,
                "开启后普通图标随主题色；关闭后为白色。开关态仍保留高亮。", "true"));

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
